package store

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
)

// Message plane storage model:
//
//   - msg_topics: per-user named channels, auto-created on first publish;
//   - msg_messages: append-only rows with a per-topic monotonic seq, assigned
//     under a per-topic row lock so concurrent publishers never collide;
//   - msg_subs: per-subscriber pull cursors (at-least-once delivery: the
//     cursor only advances on an explicit ack).
//
// user_api_tokens are long-lived machine credentials for third-party
// publishers (UnifiedPush receivers, distributors); only the SHA-256 hash is
// stored here, the plaintext lives solely in the create response.

var ErrInvalidTopicName = errors.New("invalid topic name")
var ErrInvalidSubscriberName = errors.New("invalid subscriber name")
var ErrInvalidMessageSource = errors.New("invalid message source")
var ErrInvalidAPITokenName = errors.New("invalid api token name")
var ErrInvalidCursor = errors.New("invalid cursor")

const (
	maxTopicNameLength      = 128
	maxSubscriberNameLength = 128
	maxMessageSourceLength  = 64
	maxAPITokenNameLength   = 64
)

type MsgTopic struct {
	ID        int64     `json:"id"`
	UserID    int64     `json:"userId"`
	Name      string    `json:"name"`
	LatestSeq int64     `json:"latestSeq"`
	CreatedAt time.Time `json:"createdAt"`
}

type MsgMessage struct {
	ID        int64           `json:"id"`
	UserID    int64           `json:"userId"`
	TopicID   int64           `json:"topicId"`
	Topic     string          `json:"topic"`
	Seq       int64           `json:"seq"`
	Source    *string         `json:"source"`
	Payload   json.RawMessage `json:"payload"`
	CreatedAt time.Time       `json:"createdAt"`
}

type APIToken struct {
	ID         int64      `json:"id"`
	UserID     int64      `json:"userId"`
	Name       string     `json:"name"`
	CreatedAt  time.Time  `json:"createdAt"`
	LastUsedAt *time.Time `json:"lastUsedAt"`
}

// normalizeTopicName trims and validates a topic name. Names are user-chosen
// free text (dots/dashes/underscores/unicode all fine) but must be non-empty,
// bounded, and free of control characters, whitespace and URL-meaningful
// characters, since topic names travel in query strings.
func normalizeTopicName(name string) (string, error) {
	trimmed := strings.TrimSpace(name)
	if trimmed == "" || len(trimmed) > maxTopicNameLength {
		return "", ErrInvalidTopicName
	}
	for _, r := range trimmed {
		// Reject every character that is ambiguous inside a URL query
		// string: the topic name round-trips through
		// GET /api/v1/messages?topic=<name>, so besides control
		// characters, space, "/" and "#", the delimiters "?", "&",
		// "=", the percent escape lead "%" and the form-encoded space
		// "+" would let a stored name resolve to a different string on
		// pull and strand the topic behind a 404.
		if r < 0x21 || r == 0x7f || r == '/' || r == '#' ||
			r == '?' || r == '&' || r == '=' || r == '+' || r == '%' {
			return "", ErrInvalidTopicName
		}
	}
	return trimmed, nil
}

// legacyTopicLookupName validates a topic name for LOOKUPS only (pull/ack and
// publishing into an already-existing topic). Before the query-string
// hardening above, names were only checked against control characters, space,
// "/" and "#", so rows with those older shapes (containing "?", "&", "=",
// "+", "%") exist in deployed databases. Enforcing the modern set on lookups
// would strand those topics — unreadable, unackable and undeletable — so the
// lookup path accepts the historical invariant. Creation never uses this
// function: new topics must satisfy normalizeTopicName.
func legacyTopicLookupName(name string) (string, error) {
	trimmed := strings.TrimSpace(name)
	if trimmed == "" || len(trimmed) > maxTopicNameLength {
		return "", ErrInvalidTopicName
	}
	for _, r := range trimmed {
		if r < 0x21 || r == 0x7f || r == '/' || r == '#' {
			return "", ErrInvalidTopicName
		}
	}
	return trimmed, nil
}

// normalizeSubscriberName trims and validates a pull-cursor subscriber name.
// Whitespace inside a name is allowed (unlike topics) but bounded.
func normalizeSubscriberName(name string) (string, error) {
	trimmed := strings.TrimSpace(name)
	if trimmed == "" || len(trimmed) > maxSubscriberNameLength {
		return "", ErrInvalidSubscriberName
	}
	return trimmed, nil
}

// normalizeMessageSource validates the optional provenance tag ("up",
// "distributor", ...) carried alongside a published message.
func normalizeMessageSource(source string) (string, error) {
	trimmed := strings.TrimSpace(source)
	if len(trimmed) > maxMessageSourceLength {
		return "", ErrInvalidMessageSource
	}
	return trimmed, nil
}

// normalizeAPITokenName validates the human-readable label of an API token.
func normalizeAPITokenName(name string) (string, error) {
	trimmed := strings.TrimSpace(name)
	if trimmed == "" || len(trimmed) > maxAPITokenNameLength {
		return "", ErrInvalidAPITokenName
	}
	return trimmed, nil
}

// PublishMessage auto-creates the topic when missing, then appends the message
// with the next per-topic seq. The SELECT ... FOR UPDATE on the topic row
// serialises concurrent publishers, so UNIQUE (topic_id, seq) cannot race.
// A name that only the historical validation accepted (see
// legacyTopicLookupName) may still be published into, but only when the
// topic row already exists; auto-creation always requires the modern shape.
func (s *Store) PublishMessage(
	ctx context.Context,
	userID int64,
	topicName string,
	payload json.RawMessage,
	source string,
) (MsgMessage, error) {
	name, err := normalizeTopicName(topicName)
	existingOnly := false
	if err != nil {
		legacyName, legacyErr := legacyTopicLookupName(topicName)
		if legacyErr != nil {
			return MsgMessage{}, err
		}
		name = legacyName
		existingOnly = true
	}
	src, err := normalizeMessageSource(source)
	if err != nil {
		return MsgMessage{}, err
	}

	tx, err := s.db.Pool.Begin(ctx)
	if err != nil {
		return MsgMessage{}, err
	}
	defer tx.Rollback(ctx)

	var topicID int64
	if existingOnly {
		// Legacy-shaped names never auto-create: missing row stays the
		// validation error the modern rules already reported.
		lookupErr := tx.QueryRow(
			ctx,
			`SELECT id FROM msg_topics WHERE user_id = $1 AND name = $2`,
			userID,
			name,
		).Scan(&topicID)
		if lookupErr != nil {
			if errors.Is(lookupErr, pgx.ErrNoRows) {
				return MsgMessage{}, ErrInvalidTopicName
			}
			return MsgMessage{}, lookupErr
		}
	} else {
		err = tx.QueryRow(
			ctx,
			`INSERT INTO msg_topics (user_id, name, created_at)
			 VALUES ($1, $2, NOW())
			 ON CONFLICT (user_id, name) DO UPDATE SET name = EXCLUDED.name
			 RETURNING id`,
			userID,
			name,
		).Scan(&topicID)
		if err != nil {
			return MsgMessage{}, err
		}
	}

	var locked int64
	if err := tx.QueryRow(
		ctx,
		`SELECT id FROM msg_topics WHERE id = $1 FOR UPDATE`,
		topicID,
	).Scan(&locked); err != nil {
		return MsgMessage{}, err
	}

	var seq int64
	if err := tx.QueryRow(
		ctx,
		`SELECT COALESCE(MAX(seq), 0) + 1 FROM msg_messages WHERE topic_id = $1`,
		topicID,
	).Scan(&seq); err != nil {
		return MsgMessage{}, err
	}

	var sourceArg any
	if src != "" {
		sourceArg = src
	}

	item, err := scanMsgMessage(tx.QueryRow(
		ctx,
		`INSERT INTO msg_messages (user_id, topic_id, seq, source, payload, created_at)
		 VALUES ($1, $2, $3, $4, $5, NOW())
		 RETURNING id, user_id, topic_id, $6::text, seq, source, payload, created_at`,
		userID,
		topicID,
		seq,
		sourceArg,
		normalizeDeviceConfigJSON(payload),
		name,
	))
	if err != nil {
		return MsgMessage{}, err
	}

	if err := tx.Commit(ctx); err != nil {
		return MsgMessage{}, err
	}
	return item, nil
}

// resolveTopicByName looks a topic up within the user's namespace and also
// returns the normalized name for response echo. A missing topic surfaces as
// ErrNotFound (pull/ack never auto-create). Lookup uses the historical
// validation invariant so topics stored before the modern character set stay
// pullable and ackable.
func (s *Store) resolveTopicByName(ctx context.Context, userID int64, topicName string) (int64, string, error) {
	normalized, err := legacyTopicLookupName(topicName)
	if err != nil {
		return 0, "", err
	}
	var topicID int64
	err = s.db.Pool.QueryRow(
		ctx,
		`SELECT id FROM msg_topics WHERE user_id = $1 AND name = $2`,
		userID,
		normalized,
	).Scan(&topicID)
	if errors.Is(err, pgx.ErrNoRows) {
		return 0, "", ErrNotFound
	}
	if err != nil {
		return 0, "", err
	}
	return topicID, normalized, nil
}

// PullMessages returns up to limit messages of the named topic with seq
// strictly greater than afterSeq, oldest first (cursor pagination).
func (s *Store) PullMessages(
	ctx context.Context,
	userID int64,
	topicName string,
	afterSeq int64,
	limit int32,
) ([]MsgMessage, error) {
	if afterSeq < 0 {
		return nil, ErrInvalidCursor
	}
	topicID, normalized, err := s.resolveTopicByName(ctx, userID, topicName)
	if err != nil {
		return nil, err
	}

	rows, err := s.db.Pool.Query(
		ctx,
		`SELECT m.id, m.user_id, m.topic_id, $4::text, m.seq, m.source, m.payload, m.created_at
		   FROM msg_messages m
		  WHERE m.topic_id = $1 AND m.seq > $2
		  ORDER BY m.seq ASC
		  LIMIT $3`,
		topicID,
		afterSeq,
		limit,
		normalized,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var messages []MsgMessage
	for rows.Next() {
		item, scanErr := scanMsgMessage(rows)
		if scanErr != nil {
			return nil, scanErr
		}
		messages = append(messages, item)
	}
	return messages, rows.Err()
}

// ListTopics returns the user's topics newest-name-last with the current head
// seq of each so consumers can size a catch-up pull.
func (s *Store) ListTopics(ctx context.Context, userID int64) ([]MsgTopic, error) {
	rows, err := s.db.Pool.Query(
		ctx,
		`SELECT t.id, t.user_id, t.name, COALESCE(MAX(m.seq), 0), t.created_at
		   FROM msg_topics t
		   LEFT JOIN msg_messages m ON m.topic_id = t.id
		  WHERE t.user_id = $1
		  GROUP BY t.id, t.user_id, t.name, t.created_at
		  ORDER BY t.name ASC`,
		userID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var topics []MsgTopic
	for rows.Next() {
		var item MsgTopic
		if err := rows.Scan(&item.ID, &item.UserID, &item.Name, &item.LatestSeq, &item.CreatedAt); err != nil {
			return nil, err
		}
		topics = append(topics, item)
	}
	return topics, rows.Err()
}

// AdvanceSubscription upserts the subscriber's pull cursor and returns the
// effective (monotonic) cursor. A stale ack never rewinds the cursor:
// GREATEST keeps the highest seq already observed.
func (s *Store) AdvanceSubscription(
	ctx context.Context,
	userID int64,
	topicName string,
	subscriber string,
	cursorSeq int64,
) (int64, error) {
	if cursorSeq < 0 {
		return 0, ErrInvalidCursor
	}
	sub, err := normalizeSubscriberName(subscriber)
	if err != nil {
		return 0, err
	}
	topicID, _, err := s.resolveTopicByName(ctx, userID, topicName)
	if err != nil {
		return 0, err
	}

	var effective int64
	err = s.db.Pool.QueryRow(
		ctx,
		`INSERT INTO msg_subs (user_id, topic_id, subscriber, cursor_seq, created_at, updated_at)
		 VALUES ($1, $2, $3, $4, NOW(), NOW())
		 ON CONFLICT (topic_id, subscriber) DO UPDATE
		     SET cursor_seq = GREATEST(msg_subs.cursor_seq, EXCLUDED.cursor_seq),
		         updated_at = NOW()
		 RETURNING cursor_seq`,
		userID,
		topicID,
		sub,
		cursorSeq,
	).Scan(&effective)
	if err != nil {
		return 0, err
	}
	return effective, nil
}

// CreateAPIToken stores a hashed machine token under the user. The plaintext
// token is never persisted and never returned from this layer.
func (s *Store) CreateAPIToken(ctx context.Context, userID int64, name string, tokenHash string) (APIToken, error) {
	normalized, err := normalizeAPITokenName(name)
	if err != nil {
		return APIToken{}, err
	}
	token, err := scanAPIToken(
		s.db.Pool.QueryRow(
			ctx,
			`INSERT INTO user_api_tokens (user_id, name, token_hash, created_at)
			 VALUES ($1, $2, $3, NOW())
			 RETURNING id, user_id, name, created_at, last_used_at`,
			userID,
			normalized,
			tokenHash,
		),
	)
	if err != nil {
		return APIToken{}, err
	}
	return token, nil
}

// ListAPITokens returns the user's tokens (metadata only, never hashes).
func (s *Store) ListAPITokens(ctx context.Context, userID int64) ([]APIToken, error) {
	rows, err := s.db.Pool.Query(
		ctx,
		`SELECT id, user_id, name, created_at, last_used_at
		   FROM user_api_tokens
		  WHERE user_id = $1
		  ORDER BY created_at DESC, id DESC`,
		userID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var tokens []APIToken
	for rows.Next() {
		item, scanErr := scanAPIToken(rows)
		if scanErr != nil {
			return nil, scanErr
		}
		tokens = append(tokens, item)
	}
	return tokens, rows.Err()
}

// CountActiveAPITokens returns how many machine tokens the user currently
// owns. The handler pairs it with maxAPITokensPerUser to cap long-lived
// credentials; the check is best-effort under concurrency (see the rate
// limiter on the create endpoint for the burst half of the defense).
func (s *Store) CountActiveAPITokens(ctx context.Context, userID int64) (int64, error) {
	var count int64
	err := s.db.Pool.QueryRow(
		ctx,
		`SELECT COUNT(*) FROM user_api_tokens WHERE user_id = $1`,
		userID,
	).Scan(&count)
	if err != nil {
		return 0, err
	}
	return count, nil
}

// DeleteAPIToken revokes one of the user's tokens; a missing id is ErrNotFound.
func (s *Store) DeleteAPIToken(ctx context.Context, userID int64, tokenID int64) error {
	var id int64
	err := s.db.Pool.QueryRow(
		ctx,
		`DELETE FROM user_api_tokens WHERE user_id = $1 AND id = $2 RETURNING id`,
		userID,
		tokenID,
	).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	}
	return err
}

// GetAPITokenByHash resolves a presented token for authentication.
func (s *Store) GetAPITokenByHash(ctx context.Context, tokenHash string) (APIToken, error) {
	token, err := scanAPIToken(
		s.db.Pool.QueryRow(
			ctx,
			`SELECT id, user_id, name, created_at, last_used_at
			   FROM user_api_tokens
			  WHERE token_hash = $1`,
			tokenHash,
		),
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return APIToken{}, ErrNotFound
	}
	if err != nil {
		return APIToken{}, err
	}
	return token, nil
}

// TouchAPIToken best-effort records token usage for rotation hygiene.
func (s *Store) TouchAPIToken(ctx context.Context, tokenID int64) error {
	_, err := s.db.Pool.Exec(
		ctx,
		`UPDATE user_api_tokens SET last_used_at = NOW() WHERE id = $1`,
		tokenID,
	)
	return err
}

func scanMsgMessage(scanner rowScanner) (MsgMessage, error) {
	var item MsgMessage
	err := scanner.Scan(
		&item.ID,
		&item.UserID,
		&item.TopicID,
		&item.Topic,
		&item.Seq,
		&item.Source,
		&item.Payload,
		&item.CreatedAt,
	)
	item.Payload = normalizeDeviceConfigJSON(item.Payload)
	return item, err
}

func scanAPIToken(scanner rowScanner) (APIToken, error) {
	var item APIToken
	err := scanner.Scan(
		&item.ID,
		&item.UserID,
		&item.Name,
		&item.CreatedAt,
		&item.LastUsedAt,
	)
	return item, err
}

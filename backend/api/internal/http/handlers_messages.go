package http

import (
	"net/http"
	"strconv"
	"strings"

	"github.com/magisk317/xinyi-relay/backend/api/internal/security"
	"github.com/magisk317/xinyi-relay/backend/api/internal/store"
)

// The message plane is topic-addressed publish/deliver storage shared by the
// UnifiedPush receiver leg, third-party distributors and the phone's realtime
// subscription loop. Publish bodies reuse the 1 MiB config cap: message
// payloads are small JSON envelopes, not record batches.

// handleMessages serves /api/v1/messages: POST publishes into a topic
// (auto-creating it), GET pulls messages after a sequence cursor.
func (s *Server) handleMessages(w http.ResponseWriter, r *http.Request, auth authContext) {
	switch r.Method {
	case http.MethodPost:
		s.handlePublishMessage(w, r, auth)
	case http.MethodGet:
		s.handlePullMessages(w, r, auth)
	default:
		writeError(w, http.StatusMethodNotAllowed, "method not allowed")
	}
}

func (s *Server) handlePublishMessage(w http.ResponseWriter, r *http.Request, auth authContext) {
	if auth.Kind == authKindSession && !verifyCSRF(r, auth.Session) {
		writeError(w, http.StatusForbidden, "invalid csrf token")
		return
	}
	if !s.messageAllowed(r, auth) {
		writeError(w, http.StatusTooManyRequests, "message rate limit exceeded")
		return
	}

	var payload messagePublishRequest
	if err := decodeJSON(w, r, &payload, maxConfigBodyBytes); err != nil {
		writeDecodeError(w, err)
		return
	}

	item, err := s.store.PublishMessage(
		r.Context(),
		auth.User.ID,
		payload.Topic,
		payload.Payload,
		payload.Source,
	)
	if err != nil {
		switch err {
		case store.ErrInvalidTopicName:
			writeError(w, http.StatusBadRequest, "invalid topic name")
		case store.ErrInvalidMessageSource:
			writeError(w, http.StatusBadRequest, "invalid source")
		default:
			writeError(w, http.StatusInternalServerError, "publish message failed")
		}
		return
	}

	// Realtime hint only: every socket of this user sees the event and topic
	// filtering happens client-side (or in the pull cursor). Loss of the hint
	// is not message loss; the pull surface stays authoritative.
	s.hub.Broadcast(auth.User.ID, "message.delivered", map[string]any{
		"id":     item.ID,
		"topic":  item.Topic,
		"seq":    item.Seq,
		"source": item.Source,
	})
	writeJSON(w, http.StatusCreated, toMessageItem(item))
}

func (s *Server) handlePullMessages(w http.ResponseWriter, r *http.Request, auth authContext) {
	topic := strings.TrimSpace(r.URL.Query().Get("topic"))
	if topic == "" {
		writeError(w, http.StatusBadRequest, "topic is required")
		return
	}
	after, err := readOptionalInt64Query(r, "after")
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid after cursor")
		return
	}
	afterSeq := int64(0)
	if after != nil {
		if *after < 0 {
			writeError(w, http.StatusBadRequest, "invalid after cursor")
			return
		}
		afterSeq = *after
	}
	limit := readLimitQuery(r, 100)

	messages, err := s.store.PullMessages(r.Context(), auth.User.ID, topic, afterSeq, limit)
	if err != nil {
		switch err {
		case store.ErrNotFound:
			writeError(w, http.StatusNotFound, "topic not found")
		case store.ErrInvalidTopicName:
			writeError(w, http.StatusBadRequest, "invalid topic name")
		case store.ErrInvalidCursor:
			writeError(w, http.StatusBadRequest, "invalid after cursor")
		default:
			writeError(w, http.StatusInternalServerError, "pull messages failed")
		}
		return
	}

	items := make([]messageItem, 0, len(messages))
	nextSeq := afterSeq
	for _, item := range messages {
		items = append(items, toMessageItem(item))
		nextSeq = item.Seq
	}
	writeJSON(w, http.StatusOK, messagesResponse{
		Topic:    topic,
		Messages: items,
		NextSeq:  nextSeq,
	})
}

// handleMessageAck advances a subscriber's pull cursor on
// /api/v1/messages:ack. The cursor is monotonic; a stale ack is a no-op that
// still reports the effective cursor.
func (s *Server) handleMessageAck(w http.ResponseWriter, r *http.Request, auth authContext) {
	if r.Method != http.MethodPost {
		writeError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	if auth.Kind == authKindSession && !verifyCSRF(r, auth.Session) {
		writeError(w, http.StatusForbidden, "invalid csrf token")
		return
	}

	var payload subscriptionAckRequest
	if err := decodeJSON(w, r, &payload, maxConfigBodyBytes); err != nil {
		writeDecodeError(w, err)
		return
	}

	cursor, err := s.store.AdvanceSubscription(
		r.Context(),
		auth.User.ID,
		payload.Topic,
		payload.Subscriber,
		payload.CursorSeq,
	)
	if err != nil {
		switch err {
		case store.ErrNotFound:
			writeError(w, http.StatusNotFound, "topic not found")
		case store.ErrInvalidTopicName:
			writeError(w, http.StatusBadRequest, "invalid topic name")
		case store.ErrInvalidSubscriberName:
			writeError(w, http.StatusBadRequest, "invalid subscriber name")
		case store.ErrInvalidCursor:
			writeError(w, http.StatusBadRequest, "invalid cursor")
		default:
			writeError(w, http.StatusInternalServerError, "ack subscription failed")
		}
		return
	}

	writeJSON(w, http.StatusOK, subscriptionAckResponse{
		Topic:      strings.TrimSpace(payload.Topic),
		Subscriber: strings.TrimSpace(payload.Subscriber),
		CursorSeq:  cursor,
	})
}

// handleTopics lists the user's topics with head seq on /api/v1/topics.
func (s *Server) handleTopics(w http.ResponseWriter, r *http.Request, auth authContext) {
	if r.Method != http.MethodGet {
		writeError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	topics, err := s.store.ListTopics(r.Context(), auth.User.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "list topics failed")
		return
	}
	items := make([]topicItem, 0, len(topics))
	for _, item := range topics {
		items = append(items, topicItem{
			Name:      item.Name,
			LatestSeq: item.LatestSeq,
			CreatedAt: item.CreatedAt,
		})
	}
	writeJSON(w, http.StatusOK, topicsResponse{Topics: items})
}

// messageAllowed applies the message-plane write-path limiter. The user key
// uses the configured per-identity budget; the shared IP key uses the wider
// ipMessageLimiter budget, because behind a corporate NAT (or when
// TrustProxyHeaders is on but the front proxy omits X-Forwarded-For) one IP
// row is collectively owned by many users and must only cap burst abuse.
func (s *Server) messageAllowed(r *http.Request, auth authContext) bool {
	ipOK := s.ipMessageLimiter.Allow("ip:" + clientIP(r, s.cfg.TrustProxyHeaders))
	userOK := s.messageLimiter.Allow("user:" + strconv.FormatInt(auth.User.ID, 10))
	return ipOK && userOK
}

// maxAPITokensPerUser caps how many long-lived machine tokens an account can
// own. Tokens never expire and are revoked only by explicit DELETE, so an
// unbounded create endpoint lets a hijacked console session mint unnoticed
// credentials that outlive the hijack.
const maxAPITokensPerUser = 5

// tokenCreateAllowed rate-limits machine-token minting with the same
// user/IP key split as messageAllowed: the tight configured budget applies
// per user, the wider IP budget only caps one-source bursts, so a single
// user minting tokens cannot exhaust the quota of every co-located user
// behind the same exit IP. It is the burst half of the defense;
// maxAPITokensPerUser via CountActiveAPITokens is the steady-state half.
func (s *Server) tokenCreateAllowed(r *http.Request, auth authContext) bool {
	ipOK := s.ipTokenCreateLimiter.Allow("ip:" + clientIP(r, s.cfg.TrustProxyHeaders))
	userOK := s.tokenCreateLimiter.Allow("user:" + strconv.FormatInt(auth.User.ID, 10))
	return ipOK && userOK
}

// handleAPITokens serves /api/v1/account/api-tokens: GET lists token metadata,
// POST creates a token and returns its plaintext exactly once. Console-only:
// machine tokens mint machine tokens nowhere.
func (s *Server) handleAPITokens(w http.ResponseWriter, r *http.Request, auth authContext) {
	switch r.Method {
	case http.MethodGet:
		s.handleListAPITokens(w, r, auth)
	case http.MethodPost:
		s.handleCreateAPIToken(w, r, auth)
	default:
		writeError(w, http.StatusMethodNotAllowed, "method not allowed")
	}
}

func (s *Server) handleListAPITokens(w http.ResponseWriter, r *http.Request, auth authContext) {
	tokens, err := s.store.ListAPITokens(r.Context(), auth.User.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "list api tokens failed")
		return
	}
	items := make([]apiTokenItem, 0, len(tokens))
	for _, item := range tokens {
		items = append(items, toAPITokenItem(item))
	}
	writeJSON(w, http.StatusOK, apiTokensResponse{Tokens: items})
}

func (s *Server) handleCreateAPIToken(w http.ResponseWriter, r *http.Request, auth authContext) {
	if auth.Kind == authKindSession && !verifyCSRF(r, auth.Session) {
		writeError(w, http.StatusForbidden, "invalid csrf token")
		return
	}

	// Throttle minting first: these tokens are long-lived and only revoked by
	// explicit DELETE, so a hijacked session must not be able to spam them.
	if !s.tokenCreateAllowed(r, auth) {
		writeError(w, http.StatusTooManyRequests, "too many token creation attempts")
		return
	}

	// Steady-state cap: refuse once the account already holds the limit.
	active, err := s.store.CountActiveAPITokens(r.Context(), auth.User.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "count api tokens failed")
		return
	}
	if active >= maxAPITokensPerUser {
		writeError(w, http.StatusConflict, "api token limit reached")
		return
	}

	var payload apiTokenCreateRequest
	if err := decodeJSON(w, r, &payload, maxConfigBodyBytes); err != nil {
		writeDecodeError(w, err)
		return
	}

	plaintext, tokenHash, err := security.NewOpaqueToken()
	if err != nil {
		writeError(w, http.StatusInternalServerError, "api token generation failed")
		return
	}
	created, err := s.store.CreateAPIToken(r.Context(), auth.User.ID, payload.Name, tokenHash)
	if err != nil {
		if err == store.ErrInvalidAPITokenName {
			writeError(w, http.StatusBadRequest, "invalid token name")
			return
		}
		writeError(w, http.StatusInternalServerError, "create api token failed")
		return
	}

	writeJSON(w, http.StatusCreated, apiTokenCreatedResponse{
		ID:        created.ID,
		Name:      created.Name,
		Token:     plaintext,
		CreatedAt: created.CreatedAt,
	})
}

// handleAPITokenByID serves DELETE /api/v1/account/api-tokens/{id}.
func (s *Server) handleAPITokenByID(w http.ResponseWriter, r *http.Request, auth authContext) {
	id, err := pathID(r.URL.Path, "/api/v1/account/api-tokens/", "")
	if err != nil {
		http.NotFound(w, r)
		return
	}
	if r.Method != http.MethodDelete {
		writeError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	// Destructive console-only action: require the CSRF token for session
	// auth, matching every other write on this surface, so a cross-site
	// request riding an ambient cookie cannot silently revoke a machine token.
	if auth.Kind == authKindSession && !verifyCSRF(r, auth.Session) {
		writeError(w, http.StatusForbidden, "invalid csrf token")
		return
	}

	if err := s.store.DeleteAPIToken(r.Context(), auth.User.ID, id); err != nil {
		if err == store.ErrNotFound {
			writeError(w, http.StatusNotFound, "api token not found")
			return
		}
		writeError(w, http.StatusInternalServerError, "delete api token failed")
		return
	}
	writeJSON(w, http.StatusOK, simpleOKResponse{OK: true})
}

func toMessageItem(item store.MsgMessage) messageItem {
	return messageItem{
		ID:        item.ID,
		Topic:     item.Topic,
		Seq:       item.Seq,
		Source:    item.Source,
		Payload:   item.Payload,
		CreatedAt: item.CreatedAt,
	}
}

func toAPITokenItem(item store.APIToken) apiTokenItem {
	return apiTokenItem{
		ID:         item.ID,
		Name:       item.Name,
		CreatedAt:  item.CreatedAt,
		LastUsedAt: item.LastUsedAt,
	}
}

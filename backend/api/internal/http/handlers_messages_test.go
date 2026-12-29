package http

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/magisk317/xinyi-relay/backend/api/internal/realtime"
	"github.com/magisk317/xinyi-relay/backend/api/internal/store"
)

type messageFakeStore struct {
	panicStore
	message      store.MsgMessage
	publishErr   error
	messages     []store.MsgMessage
	pullErr      error
	topics       []store.MsgTopic
	listErr      error
	cursor       int64
	ackErr       error
	token        store.APIToken
	createTokErr error
	activeTokens int64
	tokens       []store.APIToken
	listTokErr   error
	deleteErr    error
}

func (f messageFakeStore) PublishMessage(context.Context, int64, string, json.RawMessage, string) (store.MsgMessage, error) {
	return f.message, f.publishErr
}

func (f messageFakeStore) PullMessages(context.Context, int64, string, int64, int32) ([]store.MsgMessage, error) {
	return f.messages, f.pullErr
}

func (f messageFakeStore) ListTopics(context.Context, int64) ([]store.MsgTopic, error) {
	return f.topics, f.listErr
}

func (f messageFakeStore) AdvanceSubscription(context.Context, int64, string, string, int64) (int64, error) {
	return f.cursor, f.ackErr
}

func (f messageFakeStore) CreateAPIToken(context.Context, int64, string, string) (store.APIToken, error) {
	return f.token, f.createTokErr
}

func (f messageFakeStore) ListAPITokens(context.Context, int64) ([]store.APIToken, error) {
	return f.tokens, f.listTokErr
}

func (f messageFakeStore) CountActiveAPITokens(context.Context, int64) (int64, error) {
	return f.activeTokens, nil
}

func (f messageFakeStore) DeleteAPIToken(context.Context, int64, int64) error {
	return f.deleteErr
}

func sampleMsgMessage() store.MsgMessage {
	return store.MsgMessage{
		ID:        31,
		UserID:    9,
		TopicID:   4,
		Topic:     "up.push",
		Seq:       7,
		Source:    strPtr("up"),
		Payload:   json.RawMessage(`{"title":"hi"}`),
		CreatedAt: time.Unix(1_700_000_300, 0).UTC(),
	}
}

func strPtr(v string) *string { return &v }

func messageAuth() authContext {
	return authContext{
		Kind:     authKindAPIToken,
		User:     store.User{ID: 9},
		APIToken: store.APIToken{ID: 3, UserID: 9, Name: "receiver"},
	}
}

func TestHandlePublishMessageCreated(t *testing.T) {
	s := &Server{
		store: messageFakeStore{message: sampleMsgMessage()},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/messages",
		bytes.NewBufferString(`{"topic":"up.push","source":"up","payload":{"title":"hi"}}`),
	)
	rec := httptest.NewRecorder()

	s.handlePublishMessage(rec, req, messageAuth())

	if rec.Code != http.StatusCreated {
		t.Fatalf("expected 201, got %d: %s", rec.Code, rec.Body.String())
	}
	var resp messageItem
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if resp.ID != 31 || resp.Topic != "up.push" || resp.Seq != 7 {
		t.Fatalf("unexpected response: %+v", resp)
	}
}

func TestHandlePublishMessageSessionRequiresCSRF(t *testing.T) {
	s := &Server{
		store: messageFakeStore{},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/messages",
		bytes.NewBufferString(`{"topic":"up.push","payload":{}}`),
	)
	rec := httptest.NewRecorder()

	s.handlePublishMessage(rec, req, authContext{
		Kind:    authKindSession,
		User:    store.User{ID: 9},
		Session: store.Session{CSRFToken: "expected"},
	})

	if rec.Code != http.StatusForbidden {
		t.Fatalf("expected 403, got %d", rec.Code)
	}
}

func TestHandlePublishMessageInvalidTopic(t *testing.T) {
	s := &Server{
		store: messageFakeStore{publishErr: store.ErrInvalidTopicName},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/messages",
		bytes.NewBufferString(`{"topic":"bad topic/","payload":{}}`),
	)
	rec := httptest.NewRecorder()

	s.handlePublishMessage(rec, req, messageAuth())

	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", rec.Code)
	}
	if !bytes.Contains(rec.Body.Bytes(), []byte("invalid topic name")) {
		t.Fatalf("expected invalid topic name error, got %s", rec.Body.String())
	}
}

func TestHandlePullMessagesCursorEcho(t *testing.T) {
	first := sampleMsgMessage()
	second := sampleMsgMessage()
	second.ID = 32
	second.Seq = 8
	s := &Server{
		store: messageFakeStore{messages: []store.MsgMessage{first, second}},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(http.MethodGet, "/api/v1/messages?topic=up.push&after=6", nil)
	rec := httptest.NewRecorder()

	s.handlePullMessages(rec, req, messageAuth())

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", rec.Code, rec.Body.String())
	}
	var resp messagesResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if resp.Topic != "up.push" || len(resp.Messages) != 2 || resp.NextSeq != 8 {
		t.Fatalf("unexpected response: %+v", resp)
	}
}

func TestHandlePullMessagesRequiresTopic(t *testing.T) {
	s := &Server{
		store: messageFakeStore{},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(http.MethodGet, "/api/v1/messages", nil)
	rec := httptest.NewRecorder()

	s.handlePullMessages(rec, req, messageAuth())

	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", rec.Code)
	}
}

func TestHandlePullMessagesUnknownTopic(t *testing.T) {
	s := &Server{
		store: messageFakeStore{pullErr: store.ErrNotFound},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(http.MethodGet, "/api/v1/messages?topic=nope", nil)
	rec := httptest.NewRecorder()

	s.handlePullMessages(rec, req, messageAuth())

	if rec.Code != http.StatusNotFound {
		t.Fatalf("expected 404, got %d", rec.Code)
	}
}

func TestHandlePullMessagesRejectsNegativeCursor(t *testing.T) {
	s := &Server{
		store: messageFakeStore{},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(http.MethodGet, "/api/v1/messages?topic=up.push&after=-5", nil)
	rec := httptest.NewRecorder()

	s.handlePullMessages(rec, req, messageAuth())

	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", rec.Code)
	}
}

func TestHandleMessageAckReportsEffectiveCursor(t *testing.T) {
	s := &Server{
		store: messageFakeStore{cursor: 12},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/messages:ack",
		bytes.NewBufferString(`{"topic":"up.push","subscriber":"phone","cursorSeq":12}`),
	)
	rec := httptest.NewRecorder()

	s.handleMessageAck(rec, req, messageAuth())

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", rec.Code, rec.Body.String())
	}
	var resp subscriptionAckResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if resp.Subscriber != "phone" || resp.CursorSeq != 12 {
		t.Fatalf("unexpected response: %+v", resp)
	}
}

func TestHandleMessageAckInvalidSubscriber(t *testing.T) {
	s := &Server{
		store: messageFakeStore{ackErr: store.ErrInvalidSubscriberName},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/messages:ack",
		bytes.NewBufferString(`{"topic":"up.push","subscriber":"","cursorSeq":1}`),
	)
	rec := httptest.NewRecorder()

	s.handleMessageAck(rec, req, messageAuth())

	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", rec.Code)
	}
}

func TestHandleTopicsListsHeadSeq(t *testing.T) {
	s := &Server{
		store: messageFakeStore{topics: []store.MsgTopic{
			{ID: 4, UserID: 9, Name: "up.push", LatestSeq: 7, CreatedAt: time.Unix(1_700_000_300, 0).UTC()},
		}},
		hub: realtime.NewHub(),
	}

	req := httptest.NewRequest(http.MethodGet, "/api/v1/topics", nil)
	rec := httptest.NewRecorder()

	s.handleTopics(rec, req, messageAuth())

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", rec.Code, rec.Body.String())
	}
	var resp topicsResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if len(resp.Topics) != 1 || resp.Topics[0].Name != "up.push" || resp.Topics[0].LatestSeq != 7 {
		t.Fatalf("unexpected response: %+v", resp)
	}
}

func TestHandleCreateAPITokenReturnsPlaintextOnce(t *testing.T) {
	s := &Server{
		store: messageFakeStore{token: store.APIToken{
			ID:        3,
			UserID:    9,
			Name:      "receiver",
			CreatedAt: time.Unix(1_700_000_400, 0).UTC(),
		}},
		hub: realtime.NewHub(),
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/account/api-tokens",
		bytes.NewBufferString(`{"name":"receiver"}`),
	)
	rec := httptest.NewRecorder()

	s.handleCreateAPIToken(rec, req, authContext{
		Kind:    authKindSession,
		User:    store.User{ID: 9},
		Session: store.Session{CSRFToken: "expected"},
	})

	// No CSRF header on purpose: session create must be gated first.
	if rec.Code != http.StatusForbidden {
		t.Fatalf("expected 403 without CSRF, got %d", rec.Code)
	}

	req2 := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/account/api-tokens",
		bytes.NewBufferString(`{"name":"receiver"}`),
	)
	req2.Header.Set("X-CSRF-Token", "expected")
	rec2 := httptest.NewRecorder()

	s.handleCreateAPIToken(rec2, req2, authContext{
		Kind:    authKindSession,
		User:    store.User{ID: 9},
		Session: store.Session{CSRFToken: "expected"},
	})

	if rec2.Code != http.StatusCreated {
		t.Fatalf("expected 201, got %d: %s", rec2.Code, rec2.Body.String())
	}
	var resp apiTokenCreatedResponse
	if err := json.Unmarshal(rec2.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if resp.ID != 3 || resp.Name != "receiver" || resp.Token == "" {
		t.Fatalf("expected plaintext token in create response, got %+v", resp)
	}
}

func TestHandleListAPITokens(t *testing.T) {
	s := &Server{
		store: messageFakeStore{tokens: []store.APIToken{
			{ID: 3, UserID: 9, Name: "receiver", CreatedAt: time.Unix(1_700_000_400, 0).UTC()},
		}},
		hub: realtime.NewHub(),
	}

	req := httptest.NewRequest(http.MethodGet, "/api/v1/account/api-tokens", nil)
	rec := httptest.NewRecorder()

	s.handleListAPITokens(rec, req, authContext{Kind: authKindDesktop, User: store.User{ID: 9}})

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", rec.Code)
	}
	var resp apiTokensResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if len(resp.Tokens) != 1 || resp.Tokens[0].ID != 3 {
		t.Fatalf("unexpected response: %+v", resp)
	}
}

func TestHandleDeleteAPIToken(t *testing.T) {
	s := &Server{
		store: messageFakeStore{},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(http.MethodDelete, "/api/v1/account/api-tokens/3", nil)
	rec := httptest.NewRecorder()

	s.handleAPITokenByID(rec, req, authContext{Kind: authKindDesktop, User: store.User{ID: 9}})

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", rec.Code)
	}
}

func TestHandleDeleteAPITokenNotFound(t *testing.T) {
	s := &Server{
		store: messageFakeStore{deleteErr: store.ErrNotFound},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(http.MethodDelete, "/api/v1/account/api-tokens/99", nil)
	rec := httptest.NewRecorder()

	s.handleAPITokenByID(rec, req, authContext{Kind: authKindDesktop, User: store.User{ID: 9}})

	if rec.Code != http.StatusNotFound {
		t.Fatalf("expected 404, got %d", rec.Code)
	}
}

func TestHandleDeleteAPITokenSessionRequiresCSRF(t *testing.T) {
	s := &Server{
		store: messageFakeStore{},
		hub:   realtime.NewHub(),
	}
	session := authContext{
		Kind:    authKindSession,
		User:    store.User{ID: 9},
		Session: store.Session{CSRFToken: "expected"},
	}

	// Ambient cookie without the CSRF header must not revoke the token.
	req := httptest.NewRequest(http.MethodDelete, "/api/v1/account/api-tokens/3", nil)
	rec := httptest.NewRecorder()
	s.handleAPITokenByID(rec, req, session)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("expected 403 without CSRF, got %d", rec.Code)
	}

	// Positive control: the same delete with the header goes through.
	req2 := httptest.NewRequest(http.MethodDelete, "/api/v1/account/api-tokens/3", nil)
	req2.Header.Set("X-CSRF-Token", "expected")
	rec2 := httptest.NewRecorder()
	s.handleAPITokenByID(rec2, req2, session)
	if rec2.Code != http.StatusOK {
		t.Fatalf("expected 200 with CSRF, got %d: %s", rec2.Code, rec2.Body.String())
	}
}

func TestHandleCreateAPITokenRateLimited(t *testing.T) {
	s := &Server{
		store: messageFakeStore{token: store.APIToken{ID: 3, UserID: 9, Name: "receiver"}},
		hub:   realtime.NewHub(),
		// Two mints per window: the third attempt in the same window is denied.
		tokenCreateLimiter: newRateLimiter(2, time.Minute),
	}

	for i := 1; i <= 2; i++ {
		req := httptest.NewRequest(
			http.MethodPost,
			"/api/v1/account/api-tokens",
			bytes.NewBufferString(`{"name":"receiver"}`),
		)
		rec := httptest.NewRecorder()
		s.handleCreateAPIToken(rec, req, messageAuth())
		if rec.Code != http.StatusCreated {
			t.Fatalf("attempt %d: expected 201, got %d: %s", i, rec.Code, rec.Body.String())
		}
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/account/api-tokens",
		bytes.NewBufferString(`{"name":"receiver"}`),
	)
	rec := httptest.NewRecorder()
	s.handleCreateAPIToken(rec, req, messageAuth())
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("expected 429 after the burst, got %d: %s", rec.Code, rec.Body.String())
	}
}

// NAT shape: httptest gives every request the same client IP. The tight
// per-user budget must 429 only the bursting account; a co-located account
// sharing the exit IP keeps its own budget and must still get a token.
func TestHandleCreateAPITokenSharedIPBudgetIsPerUser(t *testing.T) {
	s := &Server{
		store:                messageFakeStore{token: store.APIToken{ID: 3, UserID: 9, Name: "receiver"}},
		hub:                  realtime.NewHub(),
		tokenCreateLimiter:   newRateLimiter(2, time.Minute),
		ipTokenCreateLimiter: newRateLimiter(30, time.Minute),
	}
	coLocated := authContext{
		Kind:     authKindAPIToken,
		User:     store.User{ID: 10},
		APIToken: store.APIToken{ID: 3, UserID: 10, Name: "receiver"},
	}

	post := func(auth authContext) *httptest.ResponseRecorder {
		req := httptest.NewRequest(
			http.MethodPost,
			"/api/v1/account/api-tokens",
			bytes.NewBufferString(`{"name":"receiver"}`),
		)
		rec := httptest.NewRecorder()
		s.handleCreateAPIToken(rec, req, auth)
		return rec
	}

	for i := 1; i <= 2; i++ {
		if rec := post(messageAuth()); rec.Code != http.StatusCreated {
			t.Fatalf("user9 attempt %d: expected 201, got %d: %s", i, rec.Code, rec.Body.String())
		}
	}
	if rec := post(messageAuth()); rec.Code != http.StatusTooManyRequests {
		t.Fatalf("expected user9 429 after its own burst, got %d", rec.Code)
	}
	if rec := post(coLocated); rec.Code != http.StatusCreated {
		t.Fatalf(
			"co-located user must not inherit the burst 429, got %d: %s",
			rec.Code, rec.Body.String(),
		)
	}
}

func TestHandleCreateAPITokenCapEnforced(t *testing.T) {
	s := &Server{
		store: messageFakeStore{activeTokens: maxAPITokensPerUser},
		hub:   realtime.NewHub(),
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/account/api-tokens",
		bytes.NewBufferString(`{"name":"receiver"}`),
	)
	rec := httptest.NewRecorder()
	s.handleCreateAPIToken(rec, req, messageAuth())

	if rec.Code != http.StatusConflict {
		t.Fatalf("expected 409 at the per-user cap, got %d: %s", rec.Code, rec.Body.String())
	}
}

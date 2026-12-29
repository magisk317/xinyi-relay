-- 0007_message_plane: unified message plane.
--
-- msg_topics: per-user named channels (auto-created on first publish).
-- msg_messages: append-only messages with a per-topic monotonic seq.
-- msg_subs: per-subscriber pull cursors; delivery is at-least-once and the
--           cursor only advances on explicit ack.
-- user_api_tokens: long-lived machine credentials for third-party publishers
--           (UnifiedPush receivers, distributors). Only the SHA-256 hash is
--           stored; the plaintext is returned exactly once at creation.

CREATE TABLE user_api_tokens (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_used_at TIMESTAMPTZ
);

CREATE INDEX user_api_tokens_user_idx
    ON user_api_tokens(user_id);

CREATE TABLE msg_topics (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, name)
);

CREATE TABLE msg_messages (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    topic_id BIGINT NOT NULL REFERENCES msg_topics(id) ON DELETE CASCADE,
    seq BIGINT NOT NULL,
    source TEXT,
    payload JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (topic_id, seq)
);

CREATE INDEX msg_messages_topic_seq_idx
    ON msg_messages(topic_id, seq);

CREATE INDEX msg_messages_user_created_idx
    ON msg_messages(user_id, created_at DESC, id DESC);

CREATE TABLE msg_subs (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    topic_id BIGINT NOT NULL REFERENCES msg_topics(id) ON DELETE CASCADE,
    subscriber TEXT NOT NULL,
    cursor_seq BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (topic_id, subscriber)
);

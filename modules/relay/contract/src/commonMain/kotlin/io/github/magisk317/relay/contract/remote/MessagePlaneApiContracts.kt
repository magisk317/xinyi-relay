package io.github.magisk317.relay.contract.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Message-plane wire contracts: topic-addressed publish/pull with cursor
 * subscription, plus console-managed machine API tokens. Published payloads
 * are arbitrary JSON envelopes; ordering is the per-topic monotonic [seq].
 */

@Serializable
data class MessagePublishRequest(
    val topic: String,
    val payload: JsonObject,
    val source: String = "",
)

@Serializable
data class MessageItem(
    val id: Long = 0L,
    val topic: String = "",
    val seq: Long = 0L,
    val source: String? = null,
    val payload: JsonObject? = null,
    val createdAt: String = "",
)

@Serializable
data class MessagesResponse(
    val topic: String = "",
    val messages: List<MessageItem> = emptyList(),
    val nextSeq: Long = 0L,
)

@Serializable
data class TopicItem(
    val name: String = "",
    val latestSeq: Long = 0L,
    val createdAt: String = "",
)

@Serializable
data class TopicsResponse(
    val topics: List<TopicItem> = emptyList(),
)

/**
 * Advances a subscriber's pull cursor for one topic. Delivery is
 * at-least-once: pull returns everything after the cursor, and only this ack
 * moves it forward. The server keeps the highest cursor ever observed.
 */
@Serializable
data class SubscriptionAckRequest(
    val topic: String,
    val subscriber: String,
    val cursorSeq: Long,
)

@Serializable
data class SubscriptionAckResponse(
    val topic: String = "",
    val subscriber: String = "",
    val cursorSeq: Long = 0L,
)

@Serializable
data class ApiTokenCreateRequest(
    val name: String,
)

@Serializable
data class ApiTokenItem(
    val id: Long = 0L,
    val name: String = "",
    val createdAt: String = "",
    val lastUsedAt: String? = null,
)

/**
 * Create response carrying the plaintext token. The plaintext is returned
 * exactly once here and can never be recovered afterwards.
 */
@Serializable
data class ApiTokenCreatedResponse(
    val id: Long = 0L,
    val name: String = "",
    val token: String = "",
    val createdAt: String = "",
)

@Serializable
data class ApiTokensResponse(
    val tokens: List<ApiTokenItem> = emptyList(),
)

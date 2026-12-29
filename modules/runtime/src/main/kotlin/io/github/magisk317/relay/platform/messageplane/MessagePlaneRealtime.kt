package io.github.magisk317.relay.platform.messageplane

import android.app.Application
import android.content.Context
import io.github.magisk317.forward.contract.json.RelayJson
import io.github.magisk317.forward.net.RelayHttpClients
import io.github.magisk317.relay.android.data.secret.InternalSecretStore
import io.github.magisk317.relay.bootstrap.RuntimeDependencies
import io.github.magisk317.relay.contract.constant.RelayPrefConst
import io.github.magisk317.relay.contract.messageplane.MessagePlaneBridge
import io.github.magisk317.relay.contract.messageplane.MessagePlaneEvent
import io.github.magisk317.relay.contract.remote.MessageItem
import io.github.magisk317.relay.contract.remote.MessagesResponse
import io.github.magisk317.relay.contract.remote.SubscriptionAckRequest
import io.github.magisk317.relay.contract.remote.SubscriptionAckResponse
import io.github.magisk317.relay.contract.remote.TopicsResponse
import io.github.magisk317.xposed.logging.MagiskOtel
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.coroutines.cancellation.CancellationException

/**
 * A leg of the message plane: the realtime hint channel plus the authoritative
 * cursor pull. The backend pushes a lightweight `message.delivered` frame on
 * every publish (id/topic/seq only); the phone reacts by pulling the topic
 * after its local cursor and ingesting through the same host policy the UP
 * receiver applies in [MessagePlaneFallback]: one record row first, the raw
 * notification only while no plugin owns visibility, then the plugin event.
 *
 * The WS frame is a hint, never the message body, so a missed frame costs at
 * most one round trip: every successful connect re-catches-up on all topics
 * and the cursor only advances after ingestion. Local cursors are the
 * authority; the server-side `messages:ack` cursor is best-effort bookkeeping
 * for the backend's own retention views.
 */
object MessagePlaneRealtimeBootstrap {

    @Volatile
    private var started = false

    /** Idempotent: the app coordinator runs per process start; one loop per process. */
    fun start(application: Application) {
        if (started) return
        started = true
        MessagePlaneScope.scope.launch { MessagePlaneRealtimeClient(application).runLoop() }
    }
}

private const val REALTIME_WS_PATH = "/api/v1/realtime/ws"
private const val REALTIME_MESSAGES_PATH = "/api/v1/messages"
private const val REALTIME_TOPICS_PATH = "/api/v1/topics"
private const val REALTIME_ACK_PATH = "/api/v1/messages:ack"
private const val FRAME_MESSAGE_DELIVERED = "message.delivered"
private const val SUBSCRIBER_NAME = "relay-android"
private const val REALTIME_SOURCE_LABEL = "realtime"
private const val PULL_PAGE_LIMIT = 100
private const val RECONNECT_MIN_MS = 5_000L
private const val RECONNECT_MAX_MS = 300_000L
private const val POLL_UNCONFIGURED_MS = 120_000L
private const val CONNECT_TIMEOUT_MS = 20_000L
private const val SESSION_MAX_MS = 1_800_000L
private const val WS_PING_INTERVAL_SECONDS = 20L
private const val NORMAL_CLOSE_CODE = 1000

internal class MessagePlaneRealtimeClient(
    context: Context,
    client: OkHttpClient = RelayHttpClients.default,
) {
    private val appContext = context.applicationContext
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    // Own ping so dead peers surface as onFailure within ~a minute even when
    // the server stays silent between hints.
    private val wsClient = client.newBuilder()
        .pingInterval(WS_PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
        .build()
    private val cursors = PullCursorStore(appContext)

    /** Runs for the process lifetime; returns only through cancellation. */
    suspend fun runLoop() {
        var backoffMs = RECONNECT_MIN_MS
        while (true) {
            val config = currentConfig()
            if (config == null) {
                delay(POLL_UNCONFIGURED_MS)
                backoffMs = RECONNECT_MIN_MS
                continue
            }
            val connected = runCatching { runSession(config) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    report("session_failed", error)
                }
                .getOrDefault(false)
            if (connected) {
                backoffMs = RECONNECT_MIN_MS
                // Session cap reached: reconnect (the catch-up pull closes any
                // gap) instead of trusting a 30-minute-old socket.
            } else {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(RECONNECT_MAX_MS)
            }
        }
    }

    /** True when the session ran until its cap or a clean close; false to retry. */
    @OptIn(ExperimentalCoroutinesApi::class) // CompletableDeferred.getCompleted value read
    private suspend fun runSession(config: AgentConfig): Boolean {
        val events = Channel<String>(Channel.UNLIMITED)
        val opened = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Throwable?>()
        val request = Request.Builder()
            .url(webSocketUrl(config.baseUrl))
            .header("Authorization", "Bearer ${config.token}")
            .build()
        val socket = wsClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.complete(Unit)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    events.trySend(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    closed.complete(t)
                    events.close()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    closed.complete(null)
                    events.close()
                }
            },
        )
        try {
            val established = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { opened.await() } != null
            if (!established) {
                socket.cancel()
                report("connect_timeout", null)
                return false
            }
            runCatching { catchUpAllTopics(config) }
                .onFailure { report("catchup_failed", it) }
            withTimeoutOrNull(SESSION_MAX_MS) {
                while (true) {
                    val text = events.receiveCatching().getOrNull() ?: break
                    handleFrame(config, text)
                }
            }
            val failure = closed.takeIf { it.isCompleted }?.getCompleted()
            return failure == null
        } finally {
            val _ = runCatching { socket.close(NORMAL_CLOSE_CODE, "session-end") }
        }
    }

    private suspend fun handleFrame(config: AgentConfig, text: String) {
        val frame = runCatching { RelayJson.decode(RealtimeFrame.serializer(), text) }
            .onFailure { report("frame_decode_failed", it) }
            .getOrNull() ?: return
        if (frame.type != FRAME_MESSAGE_DELIVERED) return
        val topic = frame.data?.get("topic")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (topic.isBlank()) return
        runCatching { pullTopic(config, topic) }
            .onFailure { report("pull_failed", it) }
    }

    /** Pull [topic] page by page after the local cursor, ingest in seq order. */
    private suspend fun pullTopic(config: AgentConfig, topic: String) {
        var cursor = cursors.cursorFor(topic)
        var advanced = false
        while (true) {
            val response = requestMessages(config, topic, cursor) ?: return
            if (response.messages.isEmpty()) return
            response.messages.forEach { ingest(it) }
            val newest = response.messages.maxOfOrNull { it.seq } ?: cursor
            if (newest > cursor) {
                cursor = newest
                cursors.setCursor(topic, cursor)
                advanced = true
            }
            if (response.messages.size < PULL_PAGE_LIMIT) break
        }
        if (advanced) acknowledge(config, topic, cursor)
    }

    private suspend fun catchUpAllTopics(config: AgentConfig) {
        val topics = call(
            url = config.baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegments(REALTIME_TOPICS_PATH.trimStart('/'))
                .build(),
            token = config.token,
            body = null,
            serializer = TopicsResponse.serializer(),
            label = "topics",
        ) ?: return
        topics.topics.forEach { topic ->
            if (topic.name.isNotBlank()) pullTopic(config, topic.name)
        }
    }

    /**
     * Host ingest policy, mirroring the UP path exactly: record first so a
     * plugin can never lose the row, raw notification only while no plugin
     * owns visibility, then the plugin event.
     */
    private suspend fun ingest(message: MessageItem) {
        val instance = message.topic
        val bodyText = message.payload?.toString().orEmpty()
        MessagePlaneRecordWriter.record(
            context = appContext,
            instance = instance,
            bodyText = bodyText,
            sender = message.source,
        )
        val services = MessagePlaneBridge.requireServices()
        val callback = MessagePlaneBridge.callback
        if (callback == null) {
            services.notifier.showMessage(
                instance = instance,
                bodyText = bodyText,
                sender = message.source,
            )
        }
        services.agentSync.scheduleMessageTriggeredSync("realtime_message")
        callback?.onEvent(
            MessagePlaneEvent.Message(
                instance = instance,
                body = bodyText.toByteArray(StandardCharsets.UTF_8),
                sender = message.source,
                headers = emptyMap(),
                distributor = REALTIME_SOURCE_LABEL,
            ),
        )
    }

    private fun requestMessages(config: AgentConfig, topic: String, after: Long): MessagesResponse? =
        call(
            url = config.baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegments(REALTIME_MESSAGES_PATH.trimStart('/'))
                .addQueryParameter("topic", topic)
                .addQueryParameter("after", after.toString())
                .addQueryParameter("limit", PULL_PAGE_LIMIT.toString())
                .build(),
            token = config.token,
            body = null,
            serializer = MessagesResponse.serializer(),
            label = "pull",
        )

    private fun acknowledge(config: AgentConfig, topic: String, cursorSeq: Long) {
        val body = RelayJson
            .encode(SubscriptionAckRequest.serializer(), SubscriptionAckRequest(topic, SUBSCRIBER_NAME, cursorSeq))
            .toRequestBody(jsonMediaType)
        call(
            url = config.baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegments(REALTIME_ACK_PATH.trimStart('/'))
                .build(),
            token = config.token,
            body = body,
            serializer = SubscriptionAckResponse.serializer(),
            label = "ack",
        )
    }

    private fun <T> call(
        url: HttpUrl,
        token: String,
        body: RequestBody?,
        serializer: KSerializer<T>,
        label: String,
    ): T? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .let { builder -> if (body == null) builder.get() else builder.post(body) }
            .build()
        wsClient.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) {
                report("${label}_http_${response.code}", null)
                null
            } else {
                RelayJson.decode(serializer, text)
            }
        }
    }.onFailure { report("${label}_transport", it) }
        .getOrNull()

    private suspend fun currentConfig(): AgentConfig? {
        val baseUrl = RuntimeDependencies.get().preferenceDataSource
            .getString(RelayPrefConst.KEY_REMOTE_AGENT_BASE_URL, "")
            .trim()
        val token = InternalSecretStore.getString(
            appContext,
            RelayPrefConst.KEY_REMOTE_AGENT_DEVICE_TOKEN,
            "",
        ).trim()
        if (baseUrl.isBlank() || token.isBlank()) return null
        return AgentConfig(baseUrl = baseUrl, token = token)
    }

    private fun webSocketUrl(baseUrl: String): String {
        val trimmed = baseUrl.trimEnd('/')
        val wsBase = when {
            trimmed.startsWith("https://") -> "wss://" + trimmed.removePrefix("https://")
            else -> "ws://" + trimmed.removePrefix("http://")
        }
        return wsBase + REALTIME_WS_PATH
    }

    private data class AgentConfig(val baseUrl: String, val token: String)
}

/** Server frame envelope: `data` carries hints only, never message bodies. */
@Serializable
private data class RealtimeFrame(
    val type: String = "",
    val time: String = "",
    val data: JsonObject? = null,
)

/**
 * Local per-topic pull cursors as a JSON object. Kept in secret prefs (like
 * the registrations) so no UI surface or backup path exposes activity
 * patterns, and readable synchronously from the pull loop.
 */
internal class PullCursorStore(private val appContext: Context) {
    private val serializer = MapSerializer(String.serializer(), Long.serializer())

    fun cursorFor(topic: String): Long = read()[topic] ?: 0L

    fun setCursor(topic: String, seq: Long) {
        val current = read().toMutableMap()
        if (seq > (current[topic] ?: 0L)) {
            current[topic] = seq
            InternalSecretStore.putString(
                appContext,
                RelayPrefConst.KEY_REMOTE_AGENT_MP_PULL_CURSORS,
                RelayJson.encode(serializer, current),
            )
        }
    }

    private fun read(): Map<String, Long> {
        val raw = InternalSecretStore.getString(
            appContext,
            RelayPrefConst.KEY_REMOTE_AGENT_MP_PULL_CURSORS,
            "",
        )
        if (raw.isBlank()) return emptyMap()
        return runCatching { RelayJson.decode(serializer, raw) }
            .onFailure { report("cursor_store_decode_failed", it) }
            .getOrDefault(emptyMap())
    }
}

private fun report(reason: String, error: Throwable?) {
    MagiskOtel.event(
        name = "app.monitor",
        attributes = buildMap {
            put("result", "error")
            put("reason", reason)
            put("stage", "message_plane_realtime")
            put("process", "app")
            error?.let { put("error_class", it.javaClass.simpleName.ifBlank { "unknown" }) }
        },
        statusOk = false,
    )
}

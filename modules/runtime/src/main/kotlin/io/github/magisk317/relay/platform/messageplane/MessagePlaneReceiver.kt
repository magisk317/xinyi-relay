package io.github.magisk317.relay.platform.messageplane

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import io.github.magisk317.relay.contract.messageplane.MessagePlaneBridge
import io.github.magisk317.relay.contract.messageplane.MessagePlaneEvent
import io.github.magisk317.relay.contract.messageplane.MessagePlaneRegistration
import io.github.magisk317.relay.contract.messageplane.UnifiedPushSpec
import io.github.magisk317.xposed.logging.MagiskOtel
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Manifest-registered UnifiedPush callback shell for the whole app.
 *
 * UnifiedPush distributors discover callback receivers through installed
 * package intent resolution, so this component must live in the installed
 * host APK even when all message-plane logic lives in the (never-installed)
 * plugin APK. The shell therefore stays thin: decode the spec extras, map the
 * callback onto a [MessagePlaneEvent], then hand it to the plugin callback or,
 * with no plugin loaded, to the host fallback policy in
 * [MessagePlaneFallback].
 *
 * Security: exported=true is unavoidable (the distributor runs under another
 * UID) and the spec leaves the intent surface unauthenticated, so the shell
 * (a) accepts only the three distributor -> app actions, and (b) drives state
 * exclusively from callbacks whose self-client-token matches a stored
 * registration — the raw instance extra is attacker-chosen (the mapper
 * backfills a default) and is never used for routing or persistence.
 */
class MessagePlaneReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!MessagePlaneBridge.isInstalled) {
            emit("bridge_not_installed", intent.action)
            return
        }
        val callback = MessagePlaneIntentMapper.map(intent)
        if (callback == null) {
            emit("unmappable", intent.action)
            return
        }
        val pending = goAsync()
        MessagePlaneScope.scope.launch(Dispatchers.IO) {
            try {
                MessagePlaneFallback.dispatch(context.applicationContext, callback)
            } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
                emit(error.javaClass.simpleName.ifBlank { "unknown" }, intent.action)
            } finally {
                pending.finish()
            }
        }
    }

    /** Only abnormal outcomes are telemetered; happy path stays silent. */
    private fun emit(reason: String, action: String?) {
        UpCallbackTelemetry.dropped(reason, action)
    }
}

/**
 * Throttled emitter for the abnormal-callback telemetry above.
 *
 * The receiver is exported and its intent surface is unauthenticated, so any
 * local app can hammer it with forged callbacks and would otherwise drive
 * unbounded [MagiskOtel] event generation and export (log/network amplification).
 * Each (reason, action) pair gets a small fixed budget per window; excess
 * events are dropped silently — the first few already carry the diagnosis.
 */
internal object UpCallbackTelemetry {

    private const val WINDOW_MS = 5 * 60 * 1000L
    private const val MAX_PER_WINDOW = 8
    private const val MAX_KEYS = 64

    private class Budget(var count: Int, var windowStartMs: Long)

    private val lock = Any()
    private val budgets = HashMap<String, Budget>()

    fun dropped(reason: String, action: String?) {
        if (!acquire(reason + '|' + (action ?: "unknown"))) return
        MagiskOtel.event(
            name = "app.monitor",
            attributes = mapOf(
                "result" to "error",
                "reason" to reason,
                "stage" to "message_plane_up",
                "source" to (action ?: "unknown"),
                "process" to "app",
            ),
            statusOk = false,
        )
    }

    private fun acquire(key: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        return synchronized(lock) {
            val budget = budgets[key]
            when {
                budget == null || now - budget.windowStartMs >= WINDOW_MS -> {
                    if (budget == null && budgets.size >= MAX_KEYS) {
                        // Reason keys come from exception class names; clear
                        // rather than grow so a hostile/odd stream of distinct
                        // keys cannot inflate the table.
                        budgets.clear()
                    }
                    budgets[key] = Budget(1, now)
                    true
                }

                budget.count < MAX_PER_WINDOW -> {
                    budget.count += 1
                    true
                }

                else -> false
            }
        }
    }
}

/** Coroutine home for receiver-dispatched work; kept alive process-wide. */
internal object MessagePlaneScope {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

/** A distributor -> app callback with the raw spec extras resolved. */
internal data class RawUpCallback(
    val action: String,
    val selfClientToken: String,
    val instanceExtra: String,
    val endpoint: String,
    val distributor: String,
    val error: String?,
    val body: ByteArray?,
    val sender: String?,
    val headers: Map<String, String>,
)

internal object MessagePlaneIntentMapper {

    /** Returns null for foreign actions or spec-required extras missing. */
    fun map(intent: Intent): RawUpCallback? {
        val action = intent.action ?: return null
        return when (action) {
            UnifiedPushSpec.ACTION_MESSAGE -> {
                val body = intent.getByteArrayExtra(UnifiedPushSpec.EXTRA_MESSAGE)
                    ?: intent.getStringExtra(UnifiedPushSpec.EXTRA_MESSAGE_STRING)
                        ?.toByteArray(StandardCharsets.UTF_8)
                    ?: return null
                RawUpCallback(
                    action = action,
                    selfClientToken = intent.getStringExtra(UnifiedPushSpec.EXTRA_SELF_CLIENT_TOKEN).orEmpty(),
                    instanceExtra = intent.getStringExtra(UnifiedPushSpec.EXTRA_INSTANCE)
                        ?: UnifiedPushSpec.DEFAULT_INSTANCE,
                    endpoint = "",
                    distributor = intent.getStringExtra(UnifiedPushSpec.EXTRA_DISTRIBUTOR).orEmpty(),
                    error = null,
                    body = body,
                    sender = intent.getStringExtra(UnifiedPushSpec.EXTRA_SENDER),
                    headers = readHeaders(intent.getStringArrayExtra(UnifiedPushSpec.EXTRA_HEADERS)),
                )
            }

            UnifiedPushSpec.ACTION_REGISTRATION_ID -> {
                val endpoint = intent.getStringExtra(UnifiedPushSpec.EXTRA_ENDPOINT) ?: return null
                RawUpCallback(
                    action = action,
                    selfClientToken = intent.getStringExtra(UnifiedPushSpec.EXTRA_SELF_CLIENT_TOKEN).orEmpty(),
                    instanceExtra = intent.getStringExtra(UnifiedPushSpec.EXTRA_INSTANCE)
                        ?: UnifiedPushSpec.DEFAULT_INSTANCE,
                    endpoint = endpoint,
                    distributor = intent.getStringExtra(UnifiedPushSpec.EXTRA_DISTRIBUTOR).orEmpty(),
                    error = null,
                    body = null,
                    sender = null,
                    headers = emptyMap(),
                )
            }

            UnifiedPushSpec.ACTION_UNREGISTERED -> RawUpCallback(
                action = action,
                selfClientToken = intent.getStringExtra(UnifiedPushSpec.EXTRA_SELF_CLIENT_TOKEN).orEmpty(),
                instanceExtra = intent.getStringExtra(UnifiedPushSpec.EXTRA_INSTANCE)
                    ?: UnifiedPushSpec.DEFAULT_INSTANCE,
                endpoint = "",
                distributor = intent.getStringExtra(UnifiedPushSpec.EXTRA_DISTRIBUTOR).orEmpty(),
                error = intent.getStringExtra(UnifiedPushSpec.EXTRA_ERROR),
                body = null,
                sender = null,
                headers = emptyMap(),
            )

            else -> null
        }
    }

    /** Spec shape: flat String array of alternating key/value pairs. */
    private fun readHeaders(raw: Array<String>?): Map<String, String> {
        if (raw == null || raw.size < 2) return emptyMap()
        val pairs = LinkedHashMap<String, String>(raw.size / 2)
        var index = 0
        while (index + 1 < raw.size) {
            val key = raw[index]
            if (key.isNotBlank()) pairs[key] = raw[index + 1]
            index += 2
        }
        return pairs
    }
}

/**
 * Host dispatch policy: registration bookkeeping, the record-plane projection
 * and the remote-agent wake-up are host-owned on every callback (a plugin
 * must never be able to lose a registration or a record); only message
 * VISIBILITY transfers to the plugin callback, and with no plugin loaded the
 * host shows the raw payload as a notification.
 */
internal object MessagePlaneFallback {

    suspend fun dispatch(context: Context, callback: RawUpCallback) {
        val store = MessagePlaneBridge.requireRegistrationStore()
        val services = MessagePlaneBridge.requireServices()
        // Attribution gate. The exported receiver lets any local app forge
        // these broadcasts, and the mapper backfills DEFAULT_INSTANCE for a
        // missing extra, so a non-blank instance is NOT attribution: without
        // this gate a forged REGISTRATION_ID could overwrite a stored
        // registration's endpoint or UNREGISTERED could delete it. Only a
        // self-client-token resolving to a stored registration may drive
        // state, and the instance is then taken from that record. Legitimate
        // flows are attributable from the start because the registry persists
        // the registration when it sends REGISTER (see DefaultDistributorRegistry).
        val stored = callback.selfClientToken
            .takeIf { it.isNotBlank() }
            ?.let { store.findByToken(it) }
        if (stored == null) {
            UpCallbackTelemetry.dropped("unattributed_callback", callback.action)
            return
        }
        val instance = stored.instance
        val distributor = callback.distributor.ifBlank { stored.distributor }
        val callbackSink = MessagePlaneBridge.callback

        when (callback.action) {
            UnifiedPushSpec.ACTION_MESSAGE -> {
                val bodyText = String(callback.body ?: ByteArray(0), StandardCharsets.UTF_8)
                if (callbackSink == null) {
                    services.notifier.showMessage(
                        instance = instance,
                        bodyText = bodyText,
                        sender = callback.sender,
                    )
                }
                // Exactly one forward_event row per delivered push, written
                // before any plugin code runs so visibility choices in the
                // plugin can never drop the record.
                MessagePlaneRecordWriter.record(
                    context = context,
                    instance = instance,
                    bodyText = bodyText,
                    sender = callback.sender,
                )
                // Every inbound push doubles as a wake-up for the remote-agent
                // sync loop, host-side and exactly once.
                services.agentSync.scheduleMessageTriggeredSync("unifiedpush_message")
                callbackSink?.onEvent(
                    MessagePlaneEvent.Message(
                        instance = instance,
                        body = callback.body ?: ByteArray(0),
                        sender = callback.sender,
                        headers = callback.headers,
                        distributor = distributor,
                    ),
                )
            }

            UnifiedPushSpec.ACTION_REGISTRATION_ID -> {
                store.save(
                    MessagePlaneRegistration(
                        instance = instance,
                        endpoint = callback.endpoint,
                        distributor = distributor,
                        selfClientToken = callback.selfClientToken,
                    ),
                )
                callbackSink?.onEvent(
                    MessagePlaneEvent.Registered(
                        instance = instance,
                        endpoint = callback.endpoint,
                        distributor = distributor,
                    ),
                )
            }

            UnifiedPushSpec.ACTION_UNREGISTERED -> {
                store.remove(instance)
                callbackSink?.onEvent(
                    MessagePlaneEvent.Unregistered(
                        instance = instance,
                        distributor = distributor,
                        error = callback.error,
                    ),
                )
            }
        }
    }
}

package io.github.magisk317.relay.platform.messageplane

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.magisk317.forward.contract.json.RelayJson
import io.github.magisk317.forward.net.RelayHttpClients
import io.github.magisk317.relay.android.data.datasource.PreferenceDataSource
import io.github.magisk317.relay.android.data.secret.InternalSecretStore
import io.github.magisk317.relay.android.platform.notification.AndroidNotificationPlatformBridge
import io.github.magisk317.relay.bootstrap.RuntimeDependencies
import io.github.magisk317.relay.contract.constant.RelayPrefConst
import io.github.magisk317.relay.contract.messageplane.MessagePlaneBridge
import io.github.magisk317.relay.contract.messageplane.MessagePlaneDistributorRegistry
import io.github.magisk317.relay.contract.messageplane.MessagePlaneNotifier
import io.github.magisk317.relay.contract.messageplane.MessagePlanePublisher
import io.github.magisk317.relay.contract.messageplane.MessagePlaneRegistration
import io.github.magisk317.relay.contract.messageplane.MessagePlaneRegistrationStore
import io.github.magisk317.relay.contract.messageplane.MessagePlaneServices
import io.github.magisk317.relay.contract.messageplane.UnifiedPushSpec
import io.github.magisk317.relay.contract.remote.MessageItem
import io.github.magisk317.relay.contract.remote.MessagePublishRequest
import io.github.magisk317.relay.contract.repository.ConfigSyncCoordinator
import io.github.magisk317.xposed.logging.MagiskOtel
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Host-owned default message-plane capabilities, installed once from
 * `AppInfrastructureCoordinator`. These back the receiver fallback while no
 * plugin is loaded and are the capability bundle the plugin receives through
 * [MessagePlaneBridge]; none of them interpret message semantics.
 */
object MessagePlaneRuntimeBootstrap {

    fun install(application: Application) {
        MessagePlaneBridge.install(
            services = DefaultMessagePlaneServices(application),
            registry = DefaultDistributorRegistry(application),
            registrationStore = SecretPrefsRegistrationStore(application),
        )
    }
}

private const val NOTIFICATION_CHANNEL_ID = "xinyi_message_plane"
private const val NOTIFICATION_CHANNEL_NAME = "消息中继"
private const val NOTIFICATION_BODY_PREVIEW_LIMIT = 500
private const val REGISTRATION_STORE_EMPTY = ""

internal class DefaultMessagePlaneServices(context: Context) : MessagePlaneServices {
    private val appContext = context.applicationContext

    override val publisher: MessagePlanePublisher = DefaultPublisher(appContext)
    override val notifier: MessagePlaneNotifier = DefaultNotifier(appContext)

    // Resolved lazily: the coordinator is a Koin singleton behind
    // RuntimeDependencies, registered before any receiver callback can fire.
    override val agentSync: ConfigSyncCoordinator
        get() = RuntimeDependencies.get().configSyncCoordinator
}

// Registration persistence.

@Serializable
private data class StoredRegistration(
    @SerialName("instance") val instance: String,
    @SerialName("endpoint") val endpoint: String,
    @SerialName("distributor") val distributor: String,
    @SerialName("selfClientToken") val selfClientToken: String,
)

/**
 * Registrations live in the secret prefs (not DataStore): the endpoint URL
 * embeds the push token, the receiver needs synchronous reads before any
 * Koin graph exists, and the payload is a tiny JSON array.
 */
internal class SecretPrefsRegistrationStore(context: Context) : MessagePlaneRegistrationStore {
    private val appContext = context.applicationContext
    private val serializer = ListSerializer(StoredRegistration.serializer())

    override suspend fun save(registration: MessagePlaneRegistration) = mutate { entries ->
        val stored = registration.toStored()
        val replaced = entries.map { if (it.instance == stored.instance) stored else it }
        if (replaced.any { it.instance == stored.instance }) replaced else replaced + stored
    }

    override suspend fun findByToken(selfClientToken: String): MessagePlaneRegistration? =
        read().firstOrNull { it.selfClientToken == selfClientToken }?.toRegistration()

    override suspend fun findByInstance(instance: String): MessagePlaneRegistration? =
        read().firstOrNull { it.instance == instance }?.toRegistration()

    // Endpoint-less rows are in-flight "register sent, answer pending"
    // markers, never usable registrations: distributors that go silent (or
    // get uninstalled) can leave one behind indefinitely. Consumers read
    // registrations through this method (lists, per-registration publishing),
    // so the default store filters the incomplete rows out instead of
    // presenting them as live endpoints.
    override suspend fun all(): List<MessagePlaneRegistration> =
        read().filterNot { it.endpoint.isBlank() }.map { it.toRegistration() }

    override suspend fun remove(instance: String) = mutate { entries ->
        entries.filterNot { it.instance == instance }
    }

    private fun read(): List<StoredRegistration> = synchronized(this) { decodeCurrent() ?: emptyList() }

    /**
     * Decode the current store contents; null signals undecodable content.
     * Callers must treat null as "unknown, do not replace": blindly writing
     * back an empty list over a corrupt payload would silently destroy every
     * registration (endpoint + token) on the next save/remove.
     */
    private fun decodeCurrent(): List<StoredRegistration>? {
        val raw = InternalSecretStore.getString(
            appContext,
            RelayPrefConst.KEY_REMOTE_AGENT_UP_REGISTRATIONS,
            REGISTRATION_STORE_EMPTY,
        )
        if (raw.isBlank()) return emptyList()
        return runCatching { RelayJson.decode(serializer, raw) }
            .onFailure { report("store_decode_failed", it) }
            .getOrNull()
    }

    /**
     * Serialized read-modify-write. Registration and unregistration arrive
     * from different receiver coroutines, and an unsynchronized read-write
     * pair lets one update silently clobber the other.
     */
    private fun mutate(block: (List<StoredRegistration>) -> List<StoredRegistration>) = synchronized(this) {
        val current = decodeCurrent() ?: return@synchronized
        InternalSecretStore.putString(
            appContext,
            RelayPrefConst.KEY_REMOTE_AGENT_UP_REGISTRATIONS,
            RelayJson.encode(serializer, block(current)),
        )
    }

    private fun StoredRegistration.toRegistration() = MessagePlaneRegistration(
        instance = instance,
        endpoint = endpoint,
        distributor = distributor,
        selfClientToken = selfClientToken,
    )

    private fun MessagePlaneRegistration.toStored() = StoredRegistration(
        instance = instance,
        endpoint = endpoint,
        distributor = distributor,
        selfClientToken = selfClientToken,
    )
}

// Distributor registry: discovery + the two app -> distributor broadcasts.

internal class DefaultDistributorRegistry(context: Context) : MessagePlaneDistributorRegistry {
    private val appContext = context.applicationContext

    override suspend fun knownDistributors(): List<String> {
        val query = Intent(UnifiedPushSpec.ACTION_REGISTER)
        return appContext.packageManager.queryBroadcastReceivers(query, 0)
            .asSequence()
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { declaresDistributorFeature(it) }
            .toList()
    }

    override suspend fun sendRegister(
        distributor: String,
        instance: String,
        selfClientToken: String,
    ): Boolean {
        val intent = Intent(UnifiedPushSpec.ACTION_REGISTER).apply {
            setPackage(distributor)
            putExtra(UnifiedPushSpec.EXTRA_INSTANCE, instance)
            putExtra(UnifiedPushSpec.EXTRA_SELF_CLIENT_TOKEN, selfClientToken)
        }
        // Persist BEFORE broadcasting: the receiver shell only accepts
        // callbacks attributed to a stored registration, and the distributor's
        // REGISTRATION_ID answer can arrive while this call is still in
        // flight. A failed send restores whatever the instance held before
        // this attempt (and only deletes when there was nothing to restore),
        // so re-registering an already-registered instance against a dead
        // distributor cannot destroy the working endpoint and token.
        val store = MessagePlaneBridge.requireRegistrationStore()
        val previous = store.findByInstance(instance)
        store.save(
            MessagePlaneRegistration(
                instance = instance,
                endpoint = "",
                distributor = distributor,
                selfClientToken = selfClientToken,
            ),
        )
        if (!send(intent, distributor, "register")) {
            if (previous != null) {
                store.save(previous)
            } else {
                store.remove(instance)
            }
            return false
        }
        return true
    }

    override suspend fun sendUnregister(
        distributor: String,
        instance: String,
        selfClientToken: String,
        endpoint: String,
    ): Boolean {
        val intent = Intent(UnifiedPushSpec.ACTION_UNREGISTER).apply {
            setPackage(distributor)
            putExtra(UnifiedPushSpec.EXTRA_INSTANCE, instance)
            putExtra(UnifiedPushSpec.EXTRA_SELF_CLIENT_TOKEN, selfClientToken)
            if (endpoint.isNotBlank()) putExtra(UnifiedPushSpec.EXTRA_ENDPOINT, endpoint)
        }
        return send(intent, distributor, "unregister")
    }

    private fun send(intent: Intent, distributor: String, label: String): Boolean {
        val pm = appContext.packageManager
        val resolvable = pm.queryBroadcastReceivers(intent, 0)
            .any { it.activityInfo.packageName == distributor }
        if (!resolvable) return false
        return runCatching { appContext.sendBroadcast(intent) }
            .onFailure { report("broadcast_$label", it) }
            .isSuccess
    }

    private fun declaresDistributorFeature(packageName: String): Boolean = try {
        val meta = appContext.packageManager
            .getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            .metaData
        meta?.getBoolean(UnifiedPushSpec.META_DISTRIBUTOR, false) == true
    } catch (@Suppress("SwallowedException") error: PackageManager.NameNotFoundException) {
        false
    }
}

// Backend publish leg, authenticated with the device token the agent already
// holds (the backend message surface accepts it via withMessageAuth).

internal class DefaultPublisher(
    private val appContext: Context,
    private val client: OkHttpClient = RelayHttpClients.default,
) : MessagePlanePublisher {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun isConfigured(): Boolean {
        val baseUrl = preferences().getString(RelayPrefConst.KEY_REMOTE_AGENT_BASE_URL, "")
        val token = InternalSecretStore.getString(
            appContext,
            RelayPrefConst.KEY_REMOTE_AGENT_DEVICE_TOKEN,
            "",
        )
        return baseUrl.isNotBlank() && token.isNotBlank()
    }

    override suspend fun publish(topic: String, payload: JsonObject, source: String): MessageItem {
        val baseUrl = preferences().getString(RelayPrefConst.KEY_REMOTE_AGENT_BASE_URL, "")
        val token = InternalSecretStore.getString(
            appContext,
            RelayPrefConst.KEY_REMOTE_AGENT_DEVICE_TOKEN,
            "",
        )
        check(baseUrl.isNotBlank() && token.isNotBlank()) { "message plane backend not configured" }
        val body = RelayJson
            .encode(MessagePublishRequest.serializer(), MessagePublishRequest(topic, payload, source))
            .toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/v1/messages")
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()
        return client.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) {
                report("publish_http_${response.code}", null)
                throw IllegalStateException(text.ifBlank { "publish failed: ${response.code}" })
            }
            RelayJson.decode(MessageItem.serializer(), text)
        }
    }

    private fun preferences(): PreferenceDataSource = RuntimeDependencies.get().preferenceDataSource
}

// User-visible fallback: raw endpoint messages become plain notifications.

internal class DefaultNotifier(context: Context) : MessagePlaneNotifier {
    private val appContext = context.applicationContext

    /**
     * Plain-message notifications get a fresh id per post. Ids keyed only by
     * the instance made consecutive messages overwrite each other, so the
     * shade showed just the last one and earlier pushes were silently lost.
     * The instance stays on the tag, keeping per-registration cancellation
     * possible; status notifications deliberately keep one fixed slot and
     * still replace each other.
     */
    private val messageSeq = AtomicInteger()

    override fun showMessage(instance: String, bodyText: String, sender: String?) {
        val title = sender?.takeIf { it.isNotBlank() }
            ?: if (instance.isBlank()) NOTIFICATION_CHANNEL_NAME else "$NOTIFICATION_CHANNEL_NAME · $instance"
        post(tag = "msg:$instance", id = messageSeq.incrementAndGet(), title = title, body = bodyText)
    }

    override fun showMessagePlaneStatus(title: String, body: String) {
        post(tag = "status", id = "status".hashCode(), title = title, body = body)
    }

    private fun post(tag: String?, id: Int, title: String, body: String) {
        if (!AndroidNotificationPlatformBridge.hasPostNotificationsPermission(appContext)) return
        AndroidNotificationPlatformBridge.createNotificationChannel(
            appContext,
            NOTIFICATION_CHANNEL_ID,
            NOTIFICATION_CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        val notification = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(appIcon())
            .setContentTitle(title)
            .setContentText(body.preview())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body.preview()))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(appContext).notify(tag, id, notification) }
            .onFailure { report("notify_post_failed", it) }
    }

    private fun String.preview(): String =
        if (length <= NOTIFICATION_BODY_PREVIEW_LIMIT) this else take(NOTIFICATION_BODY_PREVIEW_LIMIT)

    private fun appIcon(): Int {
        val icon = runCatching {
            appContext.packageManager.getApplicationInfo(appContext.packageName, 0).icon
        }.getOrDefault(0)
        return if (icon != 0) icon else android.R.drawable.ic_dialog_info
    }
}

private fun report(reason: String, error: Throwable?) {
    MagiskOtel.event(
        name = "app.monitor",
        attributes = buildMap {
            put("result", "error")
            put("reason", reason)
            put("stage", "message_plane_up")
            put("process", "app")
            error?.let { put("error_class", it.javaClass.simpleName.ifBlank { "unknown" }) }
        },
        statusOk = false,
    )
}

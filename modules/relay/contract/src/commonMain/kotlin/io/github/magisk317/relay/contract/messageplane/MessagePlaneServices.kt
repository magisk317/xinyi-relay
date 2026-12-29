package io.github.magisk317.relay.contract.messageplane

import io.github.magisk317.relay.contract.remote.MessageItem
import io.github.magisk317.relay.contract.repository.ConfigSyncCoordinator
import kotlinx.serialization.json.JsonObject

/**
 * Host capabilities the message-plane plugin (and the host fallback policy)
 * may use, declared here so the plugin APK compiles strictly against
 * `:relay:contract` and never against host implementation modules.
 *
 * Everything crossing this boundary is context-free at the type level: the
 * host binds the [android.content.Context] inside its own implementations.
 */

/** One UnifiedPush registration as handed to us by a distributor. */
data class MessagePlaneRegistration(
    val instance: String,
    val endpoint: String,
    /** Distributor package name, empty when the callback did not carry it. */
    val distributor: String,
    /** The connector-side self-client-token identifying the registration. */
    val selfClientToken: String,
)

/**
 * Per-instance registration persistence. The host default stores JSON in the
 * app secret prefs; a plugin may replace the whole store with its own shape.
 */
interface MessagePlaneRegistrationStore {
    suspend fun save(registration: MessagePlaneRegistration)

    suspend fun findByToken(selfClientToken: String): MessagePlaneRegistration?

    suspend fun findByInstance(instance: String): MessagePlaneRegistration?

    /**
     * Every stored registration. Implementations must exclude endpoint-less
     * "register pending" markers (see [MessagePlaneDistributorRegistry.sendRegister]):
     * those exist only to attribute an in-flight REGISTRATION_ID callback and
     * are not usable registrations.
     */
    suspend fun all(): List<MessagePlaneRegistration>

    suspend fun remove(instance: String)
}

/**
 * The distributor side of the protocol: discovery plus the two app ->
 * distributor broadcasts. Implementations send explicit-package broadcasts
 * only; they never assume an implicit broadcast reaches anyone.
 */
interface MessagePlaneDistributorRegistry {
    /** Installed apps whose application meta-data declares distributor feature. */
    suspend fun knownDistributors(): List<String>

    /**
     * Ask [distributor] to register the caller's receiver for [instance].
     * [selfClientToken] is connector-generated and must be unguessable.
     * Returns false when the distributor is not installed or rejected the
     * intent outright; a failed call must leave any registration the instance
     * already held intact (a transiently dead distributor never destroys a
     * working endpoint). While the call is in flight the store may hold an
     * endpoint-less pending record for [instance].
     */
    suspend fun sendRegister(
        distributor: String,
        instance: String,
        selfClientToken: String,
    ): Boolean

    /** Drop a registration; [endpoint] is included when still known. */
    suspend fun sendUnregister(
        distributor: String,
        instance: String,
        selfClientToken: String,
        endpoint: String,
    ): Boolean
}

/**
 * Backend-facing publish leg. Auth is resolved by the implementation (the
 * host default uses the device token; a plugin supplies none), keeping
 * credentials out of plugin code.
 */
interface MessagePlanePublisher {
    /** True when a backend URL and a usable credential are configured. */
    suspend fun isConfigured(): Boolean

    suspend fun publish(topic: String, payload: JsonObject, source: String = ""): MessageItem
}

/** User-visible side: the raw-message fallback and plugin status lines. */
interface MessagePlaneNotifier {
    fun showMessage(instance: String, bodyText: String, sender: String?)

    fun showMessagePlaneStatus(title: String, body: String)
}

/** The capability bundle the host installs for message-plane code. */
interface MessagePlaneServices {
    val publisher: MessagePlanePublisher
    val notifier: MessagePlaneNotifier

    /**
     * The remote-agent sync loop, exposed through its contract face so a push
     * wake-up from inside the plugin can trigger `scheduleMessageTriggeredSync`
     * without importing any host implementation module.
     */
    val agentSync: ConfigSyncCoordinator
}

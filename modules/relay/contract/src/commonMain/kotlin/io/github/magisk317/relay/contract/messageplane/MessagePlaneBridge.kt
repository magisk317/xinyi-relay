package io.github.magisk317.relay.contract.messageplane

/**
 * Event sink the message-plane plugin installs once its APK is loaded. The
 * host receiver shell hands every decoded [MessagePlaneEvent] here when a
 * callback is present; otherwise the host fallback policy applies.
 *
 * Implementations run on a host background scope and must return quickly;
 * long work belongs in their own dispatchers.
 */
fun interface MessagePlaneCallback {
    suspend fun onEvent(event: MessagePlaneEvent)
}

/**
 * Process-wide wiring point for the message plane, mirroring the
 * `SenderRuntimeBridge` mold: the host bootstrap installs its capability
 * implementations once during app startup, and code in `:runtime` (the
 * receiver shell) and inside the plugin APK resolves everything from here
 * instead of importing host implementation modules.
 *
 * The plugin loader may replace [callback] and [registrationStore] with the
 * plugin's own shapes; the host services and registry stay host-owned.
 */
object MessagePlaneBridge {

    /**
     * The host capability trio as ONE immutable snapshot: publishing three
     * separate @Volatile fields let a cold-start receiver read a half-built
     * bridge (services visible, registry still null) between the three
     * assignments of install(). A single reference write is the publish
     * barrier; readers never observe a partial install.
     */
    private class Installed(
        val services: MessagePlaneServices,
        val registry: MessagePlaneDistributorRegistry,
        val hostRegistrationStore: MessagePlaneRegistrationStore,
    )

    @Volatile
    private var installed: Installed? = null

    /** Plugin-installed store override; takes precedence while non-null. */
    @Volatile
    private var pluginRegistrationStore: MessagePlaneRegistrationStore? = null

    /** Plugin-installed event sink; null while no plugin is loaded. */
    @Volatile
    var callback: MessagePlaneCallback? = null

    /**
     * The `:runtime` plugin loader publishes itself here during app startup;
     * feature UI resolves install/uninstall through this endpoint instead of
     * importing the runtime module. Null only before bootstrap finished.
     */
    @Volatile
    var pluginControl: MessagePlanePluginControl? = null

    /**
     * Install the host capability bundle. Idempotent by design: the app
     * coordinator runs on every process start and re-installing the same
     * stateless objects must stay harmless.
     */
    fun install(
        services: MessagePlaneServices,
        registry: MessagePlaneDistributorRegistry,
        registrationStore: MessagePlaneRegistrationStore,
    ) {
        installed = Installed(services, registry, registrationStore)
    }

    /** Replace the registration store (plugin override); null restores host. */
    fun replaceRegistrationStore(store: MessagePlaneRegistrationStore?) {
        pluginRegistrationStore = store
    }

    /**
     * True once the host bundle is published. Every member of the snapshot is
     * non-null by construction ([Installed] is only reachable through
     * [install]), so this one check already implies all three require*() calls
     * below succeed. The plugin store override is deliberately NOT part of
     * install state: [requireRegistrationStore] always falls back to the host
     * store inside the snapshot, so a null override cannot make this lie.
     */
    val isInstalled: Boolean
        get() = installed != null

    fun requireServices(): MessagePlaneServices =
        installed?.services ?: error("MessagePlaneBridge not installed; call install() from app bootstrap")

    fun requireRegistry(): MessagePlaneDistributorRegistry =
        installed?.registry ?: error("MessagePlaneBridge not installed; call install() from app bootstrap")

    fun requireRegistrationStore(): MessagePlaneRegistrationStore =
        installed?.let { pluginRegistrationStore ?: it.hostRegistrationStore }
            ?: error("message-plane registration store not installed")
}

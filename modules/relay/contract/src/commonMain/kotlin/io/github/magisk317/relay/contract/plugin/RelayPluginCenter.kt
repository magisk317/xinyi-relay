package io.github.magisk317.relay.contract.plugin

/** Stable catalog ids of the plugins every surface of the app agrees on. */
object RelayPluginIds {
    const val MESSAGE_PLANE = "message_plane"
    const val MATRIX_E2EE = "matrix_e2ee"
}

/** Provenance badge rendered next to a plugin name on the plugin-center page. */
enum class RelayPluginBadge {
    /** Shipped and signed by the app project; carries the official badge. */
    OFFICIAL,

    /** Shipped by the project but without stability promises yet. */
    EXPERIMENTAL,
}

/** Normalized lifecycle shared by every plugin loader face. */
enum class RelayPluginState {
    /** The current build flavor cannot host this plugin at all. */
    NOT_APPLICABLE,

    /** No plugin payload installed; the host fallback policy applies. */
    NOT_INSTALLED,

    /** A download/install is in flight ([RelayPluginStatus.progress]). */
    DOWNLOADING,

    /** A removal is in flight (Play deferred uninstalls report this). */
    UNINSTALLING,

    /** Plugin installed and active. */
    AVAILABLE,

    /** Download or verification failed; see [RelayPluginStatus.error]. */
    INSTALL_FAILED,

    /** Payload verified but its entry class could not be loaded or run. */
    LOAD_FAILED,
}

/** Live snapshot of one plugin: lifecycle, effective version, progress, error. */
data class RelayPluginStatus(
    val state: RelayPluginState,
    val version: String = "",
    val progress: Int = 0,
    val error: String? = null,
)

/**
 * Uniform catalog entry and control surface for one installable plugin,
 * adapted from whichever loader face owns it ([io.github.magisk317.relay.contract.messageplane.MessagePlanePluginControl],
 * [io.github.magisk317.forward.sender.MatrixE2eeAvailability], future ones).
 * [status] must be cheap and safe to poll; install/uninstall callbacks follow
 * the underlying loader face.
 */
interface RelayPluginEntry {
    /** Stable catalog id (see [RelayPluginIds] for the built-in plugins). */
    val id: String

    val badge: RelayPluginBadge

    /** Whether install/uninstall can reach a loader at all right now. */
    val actionable: Boolean get() = true

    fun status(): RelayPluginStatus

    fun install(
        onProgress: ((Int) -> Unit)? = null,
        onSuccess: (() -> Unit)? = null,
        onFailure: ((String) -> Unit)? = null,
    )

    fun uninstall(
        onSuccess: (() -> Unit)? = null,
        onFailure: ((String) -> Unit)? = null,
    )
}

/**
 * Static bridge the runtime populates with the adapters of every plugin this
 * host build knows, and that the plugin-center page renders. Feature UI
 * modules may not import `:runtime`, so they read the catalog through this
 * bridge, same pattern as
 * [io.github.magisk317.relay.contract.messageplane.MessagePlaneBridge.pluginControl].
 */
object RelayPluginCenterBridge {

    @Volatile
    var entries: List<RelayPluginEntry> = emptyList()
}

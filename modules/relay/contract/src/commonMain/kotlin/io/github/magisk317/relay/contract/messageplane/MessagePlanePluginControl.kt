package io.github.magisk317.relay.contract.messageplane

/** Lifecycle of the message-plane plugin APK inside the host process. */
enum class MessagePlanePluginState {
    /** No plugin APK present; the host fallback policy handles events. */
    NOT_INSTALLED,

    /** An install/download is in flight ([MessagePlanePluginControl.progress]). */
    DOWNLOADING,

    /** Plugin loaded and its callback active on [MessagePlaneBridge]. */
    AVAILABLE,

    /** Download or verification failed; see the control's error message. */
    INSTALL_FAILED,

    /** APK verified but its entry class could not be loaded/run. */
    LOAD_FAILED,
}

/**
 * User-facing control over the message-plane plugin APK, implemented by the
 * `:runtime` loader and published through
 * [MessagePlaneBridge.pluginControl] so feature UI modules (which may not
 * import `:runtime`) can offer install/uninstall.
 *
 * All callbacks fire on the main thread; [MessagePlanePluginControl.progress]
 * and [MessagePlanePluginControl.state] are safe to poll.
 */
interface MessagePlanePluginControl {
    val state: MessagePlanePluginState

    /** Download percent of the in-flight install, 0 outside DOWNLOADING. */
    val progress: Int

    /** Failure description of the last failed install, if any. */
    val errorMessage: String?

    /** Catalog plugin version the host expects and would install. */
    val pluginVersion: String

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

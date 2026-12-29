package io.github.magisk317.relay.platform.plugin

import io.github.magisk317.forward.sender.E2eeModuleStatus
import io.github.magisk317.forward.sender.MatrixE2eeAvailability
import io.github.magisk317.forward.sender.MatrixE2eeAvailabilityProvider
import io.github.magisk317.relay.contract.messageplane.MessagePlaneBridge
import io.github.magisk317.relay.contract.messageplane.MessagePlanePluginControl
import io.github.magisk317.relay.contract.messageplane.MessagePlanePluginState
import io.github.magisk317.relay.contract.plugin.RelayPluginBadge
import io.github.magisk317.relay.contract.plugin.RelayPluginCenterBridge
import io.github.magisk317.relay.contract.plugin.RelayPluginEntry
import io.github.magisk317.relay.contract.plugin.RelayPluginIds
import io.github.magisk317.relay.contract.plugin.RelayPluginState
import io.github.magisk317.relay.contract.plugin.RelayPluginStatus

/**
 * Adapters that expose the host's plugin loader faces through the neutral
 * [RelayPluginEntry] surface and publish the catalog on
 * [RelayPluginCenterBridge] for the plugin-center page. Adapters resolve their
 * underlying face per snapshot (never cached), because some flavors register
 * their loader only later than app-infrastructure init.
 */
object RelayPluginAdapters {

    /** Publish the built-in plugin catalog. Called once from app init. */
    fun install() {
        RelayPluginCenterBridge.entries = listOf(
            MessagePlaneRelayEntry(),
            MatrixE2eeRelayEntry(),
        )
    }
}

/** Message-plane view over [MessagePlaneBridge.pluginControl]. */
class MessagePlaneRelayEntry(
    private val controlProvider: () -> MessagePlanePluginControl? = { MessagePlaneBridge.pluginControl },
) : RelayPluginEntry {

    override val id: String = RelayPluginIds.MESSAGE_PLANE
    override val badge: RelayPluginBadge = RelayPluginBadge.OFFICIAL
    override val actionable: Boolean get() = controlProvider() != null

    override fun status(): RelayPluginStatus {
        val control = controlProvider()
            ?: return RelayPluginStatus(state = RelayPluginState.NOT_INSTALLED)
        return RelayPluginStatus(
            state = when (control.state) {
                MessagePlanePluginState.NOT_INSTALLED -> RelayPluginState.NOT_INSTALLED
                MessagePlanePluginState.DOWNLOADING -> RelayPluginState.DOWNLOADING
                MessagePlanePluginState.AVAILABLE -> RelayPluginState.AVAILABLE
                MessagePlanePluginState.INSTALL_FAILED -> RelayPluginState.INSTALL_FAILED
                MessagePlanePluginState.LOAD_FAILED -> RelayPluginState.LOAD_FAILED
            },
            version = control.pluginVersion,
            progress = control.progress,
            error = control.errorMessage,
        )
    }

    override fun install(
        onProgress: ((Int) -> Unit)?,
        onSuccess: (() -> Unit)?,
        onFailure: ((String) -> Unit)?,
    ) {
        controlProvider()?.install(onProgress, onSuccess, onFailure)
    }

    override fun uninstall(
        onSuccess: (() -> Unit)?,
        onFailure: ((String) -> Unit)?,
    ) {
        controlProvider()?.uninstall(onSuccess, onFailure)
    }
}

/** Matrix-E2EE view over [MatrixE2eeAvailabilityProvider]. */
class MatrixE2eeRelayEntry(
    private val availabilityProvider: () -> MatrixE2eeAvailability = { MatrixE2eeAvailabilityProvider.get() },
) : RelayPluginEntry {

    override val id: String = RelayPluginIds.MATRIX_E2EE
    override val badge: RelayPluginBadge = RelayPluginBadge.OFFICIAL

    override fun status(): RelayPluginStatus {
        val availability = availabilityProvider()
        return RelayPluginStatus(
            state = when (availability.status) {
                E2eeModuleStatus.AVAILABLE -> RelayPluginState.AVAILABLE
                E2eeModuleStatus.NOT_INSTALLED -> RelayPluginState.NOT_INSTALLED
                E2eeModuleStatus.DOWNLOADING -> RelayPluginState.DOWNLOADING
                E2eeModuleStatus.INSTALL_FAILED -> RelayPluginState.INSTALL_FAILED
                E2eeModuleStatus.LOAD_FAILED -> RelayPluginState.LOAD_FAILED
                E2eeModuleStatus.UNINSTALLING -> RelayPluginState.UNINSTALLING
                E2eeModuleStatus.NOT_APPLICABLE -> RelayPluginState.NOT_APPLICABLE
            },
            progress = availability.progress,
            error = availability.errorMessage,
        )
    }

    override fun install(
        onProgress: ((Int) -> Unit)?,
        onSuccess: (() -> Unit)?,
        onFailure: ((String) -> Unit)?,
    ) {
        availabilityProvider().requestInstall(
            onProgress = onProgress,
            onSuccess = onSuccess,
            onFailure = onFailure,
        )
    }

    override fun uninstall(
        onSuccess: (() -> Unit)?,
        onFailure: ((String) -> Unit)?,
    ) {
        availabilityProvider().requestUninstall(
            onSuccess = onSuccess,
            onFailure = onFailure,
        )
    }
}

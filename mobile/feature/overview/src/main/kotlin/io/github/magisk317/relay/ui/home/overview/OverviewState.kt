package io.github.magisk317.relay.ui.home.overview

import io.github.magisk317.relay.feature.mode.RuntimeDiagnosticsRead
import io.github.magisk317.relay.feature.mode.StatusCardState

internal data class OverviewUiState(
    val runtimeSnapshot: OverviewRuntimeUiState = OverviewRuntimeUiState(),
)

internal data class OverviewRuntimeUiState(
    val statusCard: StatusCardState = StatusCardState.Inactive,
    val statusDiagnostics: RuntimeDiagnosticsRead = RuntimeDiagnosticsRead(),
    val hasRootAccess: Boolean = false,
    val appVersionName: String = "",
    val commitInfo: String = "",
)

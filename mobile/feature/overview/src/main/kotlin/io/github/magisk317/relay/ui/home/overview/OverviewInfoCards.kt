package io.github.magisk317.relay.ui.home.overview

import io.github.magisk317.relay.feature.mode.RuntimeDiagnosticsRead
import io.github.magisk317.relay.feature.mode.StatusCardState
import io.github.magisk317.uikit.surface.MiuixStatusCheckCard
import io.github.magisk317.uikit.surface.StatusHeroCard
import io.github.magisk317.uikit.surface.rememberStatusCardClickHandler
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import io.github.magisk317.relay.contract.constant.RelayAppConst as Const
import io.github.magisk317.relay.mobile.core.R

@Composable
fun StatusCard(
    statusCard: StatusCardState,
    diagnostics: RuntimeDiagnosticsRead,
) {
    val isWorking = statusCard !is StatusCardState.Inactive
    val moduleStatusText = stringResource(
        if (isWorking) R.string.status_module_activated else R.string.status_module_not_activated,
    )
    val summaryText = stringResource(
        if (isWorking) R.string.status_service_connected else R.string.status_activate_hint,
    )
    var showDiagnostics by remember { mutableStateOf(false) }
    val diagnosticsRows = buildStatusDiagnostics(diagnostics)
    val resolvedOnClick = rememberStatusCardClickHandler(
        onDiagnosticsToggle = { showDiagnostics = !showDiagnostics },
    )

    // Fleet-parity status card: module verdict as title, service state as summary,
    // XSC-style three diagnostics rows revealed by the shared 5-tap gesture.
    if (currentUiKitStyle() == UiKitStyle.Miuix) {
        MiuixStatusCheckCard(
            passed = isWorking,
            title = moduleStatusText,
            badge = "",
            summary = summaryText,
            diagnostics = if (showDiagnostics) diagnosticsRows else emptyList(),
            onClick = resolvedOnClick,
        )
        return
    }

    StatusHeroCard(
        title = moduleStatusText,
        summary = summaryText,
        icon = if (isWorking) Icons.Default.CheckCircle else Icons.Default.Warning,
        highlighted = isWorking,
        diagnostics = if (showDiagnostics) diagnosticsRows else emptyList(),
        onClick = resolvedOnClick,
    )
}

@Composable
private fun buildStatusDiagnostics(read: RuntimeDiagnosticsRead): List<Pair<String, String>> {
    val none = stringResource(R.string.status_diag_none)
    val serviceValue = buildString {
        append(
            stringResource(
                if (read.serviceConnected) R.string.status_diag_connected else R.string.status_diag_disconnected,
            ),
        )
        if (read.lastServiceBindAtMs > 0L) {
            append(" · ")
            append(stringResource(R.string.status_diag_last_service_prefix))
            append(" ")
            append(formatStatusDiagnosticTime(read.lastServiceBindAtMs, none))
        }
        if (read.frameworkName.isNotBlank() || read.frameworkVersion.isNotBlank()) {
            append(" · ")
            append(read.frameworkName.ifBlank { none })
            append(" ")
            append(read.frameworkVersion.ifBlank { none })
        }
    }
    val hookProcess = listOf(
        read.lastHookPackage.ifBlank { none },
        read.lastHookProcess.ifBlank { none },
    ).joinToString(" / ")
    val hookTime = buildString {
        append(formatStatusDiagnosticTime(read.lastHookAtMs, none))
        if (read.lastHookSource.isNotBlank()) {
            append(" · ")
            append(read.lastHookSource)
        }
    }
    return listOf(
        stringResource(R.string.status_diag_service_title) to serviceValue,
        stringResource(R.string.status_diag_hook_process_title) to hookProcess,
        stringResource(R.string.status_diag_hook_time_title) to hookTime,
    )
}

private fun formatStatusDiagnosticTime(timestampMs: Long, none: String): String =
    if (timestampMs <= 0L) {
        none
    } else {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestampMs))
    }

/** App-info card framework rows; 未知 placeholders when no runtime is in use. */
@Composable
internal fun frameworkInfoRows(statusCard: StatusCardState): Pair<String, String> = when (statusCard) {
    is StatusCardState.Framework -> {
        val unknown = stringResource(R.string.overview_framework_unknown)
        (statusCard.identity.name ?: unknown) to (statusCard.identity.version ?: unknown)
    }
    is StatusCardState.Shizuku -> stringResource(R.string.overview_shizuku) to
        (statusCard.version ?: stringResource(R.string.overview_framework_unknown))
    StatusCardState.Inactive -> stringResource(R.string.overview_framework_unknown) to
        stringResource(R.string.overview_framework_unknown)
}

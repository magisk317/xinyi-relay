package io.github.magisk317.relay.ui.home.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.contract.repository.SettingsPreferencesRepository
import io.github.magisk317.relay.contract.settings.DiagnosticsSettingsSnapshot
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.showLatestSnackbar
import io.github.magisk317.uikit.preference.RuntimeLogDiagnosticsCallbacks
import io.github.magisk317.uikit.preference.RuntimeLogDiagnosticsItem
import io.github.magisk317.uikit.preference.RuntimeLogDiagnosticsItems
import io.github.magisk317.uikit.preference.RuntimeLogDiagnosticsLabels
import io.github.magisk317.uikit.preference.RuntimeLogDiagnosticsLayout
import io.github.magisk317.uikit.preference.RuntimeLogDiagnosticsState
import io.github.magisk317.uikit.preference.RuntimeLogShareEntryMode
import io.github.magisk317.uikit.preference.SectionCard
import io.github.magisk317.uikit.surface.SectionColumn
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle
import io.github.magisk317.uikit.R as UiKitR
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Diagnostics log page: log save, retention days and clear only. */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val snackbarHostState = remember { AppSnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val repository: SettingsPreferencesRepository = koinInject()
    var diagnostics by remember { mutableStateOf<DiagnosticsSettingsSnapshot?>(null) }
    val savedSnackbarText = stringResource(id = R.string.pref_sync_snackbar)
    val runtimeLogActions = rememberSettingsRuntimeLogActions(
        diagnostics = diagnostics,
        repository = repository,
        snackbarHostState = snackbarHostState,
        onDiagnosticsChanged = { diagnostics = it },
        notifySaved = {
            coroutineScope.launch { snackbarHostState.showLatestSnackbar(savedSnackbarText) }
        },
    )

    LaunchedEffect(Unit) {
        diagnostics = repository.getDiagnosticsSettings()
    }

    val body: @Composable (PaddingValues) -> Unit = { padding ->
        SectionColumn(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = 24.dp,
            ),
        ) {
            val current = diagnostics
            if (current == null) {
                AppText(text = stringResource(id = R.string.diagnostics_loading), role = AppTextRole.Body)
            } else {
                RuntimeLogDiagnosticsCard(current, runtimeLogActions)
            }
        }
    }

    when (currentUiKitStyle()) {
        UiKitStyle.Miuix -> SettingsSubpageMiuix(
            title = stringResource(id = R.string.diagnostics_title),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = body,
        )

        UiKitStyle.Expressive -> SettingsSubpageMaterial(
            title = stringResource(id = R.string.diagnostics_title),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = body,
        )
    }
}

@Composable
private fun RuntimeLogDiagnosticsCard(
    snapshot: DiagnosticsSettingsSnapshot,
    actions: SettingsRuntimeLogActions,
) {
    SectionCard {
        RuntimeLogDiagnosticsItems(
            labels = RuntimeLogDiagnosticsLabels(
                shareLogTitle = stringResource(id = UiKitR.string.pref_share_log_title),
                shareLogSummary = stringResource(id = UiKitR.string.pref_share_log_summary),
                retentionTitle = stringResource(id = UiKitR.string.pref_runtime_log_retention_days_title),
                retentionSummary = stringResource(
                    id = R.string.pref_runtime_log_retention_days_summary,
                    snapshot.runtimeLogRetentionDays,
                ),
                clearLogTitle = stringResource(id = R.string.runtime_log_clear_confirm_title),
                clearLogSummary = stringResource(id = R.string.runtime_log_clear_summary),
            ),
            state = RuntimeLogDiagnosticsState(analyticsEnabled = false),
            callbacks = RuntimeLogDiagnosticsCallbacks(
                onShareLog = actions.onRuntimeLogTitleClick,
                onRetentionClick = actions.onRuntimeLogRetentionClick,
                onClearLogClick = actions.onClearLog,
                onAnalyticsEnabledChange = null,
            ),
            layout = RuntimeLogDiagnosticsLayout(
                shareEntryMode = RuntimeLogShareEntryMode.SEPARATE_ITEM,
                itemOrder = listOf(
                    RuntimeLogDiagnosticsItem.SHARE_LOG,
                    RuntimeLogDiagnosticsItem.RETENTION,
                    RuntimeLogDiagnosticsItem.CLEAR_LOG,
                ),
            ),
            enabled = true,
            showDetailIcons = false,
        )
    }
}

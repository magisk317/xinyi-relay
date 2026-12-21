package io.github.magisk317.relay.ui.home.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.preference.AppArrowItem
import io.github.magisk317.uikit.preference.SectionCard
import io.github.magisk317.uikit.surface.SectionColumn
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle

/**
 * Aggregation page behind the features card's background-tasks row: everything about how
 * the process behaves off-screen (quick controls, keep-alive, reminders, scheduled sends).
 * Rows are entries only; each destination owns its own master switch.
 */
@Composable
fun BackgroundTasksScreen(
    onBack: () -> Unit,
    onOpenDeviceControl: () -> Unit,
    onOpenForwardKeepAlive: () -> Unit,
    onOpenScheduledReminder: () -> Unit,
    onOpenScheduledTasks: (() -> Unit)?,
) {
    val snackbarHostState = remember { AppSnackbarHostState() }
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                AppArrowItem(
                    title = stringResource(id = R.string.device_control_entry_title),
                    summary = stringResource(id = R.string.device_control_entry_summary),
                    onClick = onOpenDeviceControl,
                )
                AppArrowItem(
                    title = stringResource(id = R.string.settings_group_background_keepalive),
                    summary = stringResource(id = R.string.advanced_keepalive_summary),
                    onClick = onOpenForwardKeepAlive,
                )
                AppArrowItem(
                    title = stringResource(id = R.string.scheduled_reminder_entry_title),
                    summary = stringResource(id = R.string.scheduled_reminder_entry_summary),
                    onClick = onOpenScheduledReminder,
                )
                onOpenScheduledTasks?.let { navigate ->
                    AppArrowItem(
                        title = stringResource(id = R.string.scheduled_task_entry_title),
                        summary = stringResource(id = R.string.scheduled_task_entry_summary),
                        onClick = navigate,
                    )
                }
            }
        }
    }
    when (currentUiKitStyle()) {
        UiKitStyle.Miuix -> SettingsSubpageMiuix(
            title = stringResource(id = R.string.settings_group_background_tasks),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = body,
        )

        UiKitStyle.Expressive -> SettingsSubpageMaterial(
            title = stringResource(id = R.string.settings_group_background_tasks),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = body,
        )
    }
}

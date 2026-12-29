package io.github.magisk317.relay.ui.home.relayconfig

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.contract.messageplane.MessagePlaneBridge
import io.github.magisk317.relay.contract.messageplane.MessagePlanePluginState
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.showLatestSnackbar
import io.github.magisk317.uikit.surface.AppCard
import io.github.magisk317.uikit.surface.AppPrimaryButton
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.theme.AppColorRole
import io.github.magisk317.uikit.theme.appColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Management card for the optional message-plane plugin APK on the
 * remote-agent page (the page whose pushes the plugin interprets).
 *
 * Everything renders through the contract-side
 * [io.github.magisk317.relay.contract.messageplane.MessagePlanePluginControl]
 * published on [MessagePlaneBridge.pluginControl] by the runtime loader, so
 * this feature module never imports `:runtime`. Loader state is polled while
 * this page is composed (fast during download, idle-tick otherwise) because
 * the loader exposes no flow. The control endpoint itself is re-read on every
 * poll tick and kept in STATE: entering this page before the runtime ran
 * [io.github.magisk317.relay.contract.messageplane.MessagePlanePluginControl]
 * publication must self-heal on the next tick instead of freezing the card at
 * "not installed" until some unrelated recomposition.
 */
@Composable
fun MessagePlanePluginCard(snackbarHostState: AppSnackbarHostState) {
    var control by remember { mutableStateOf(MessagePlaneBridge.pluginControl) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(control?.state ?: MessagePlanePluginState.NOT_INSTALLED) }
    var progress by remember { mutableStateOf(control?.progress ?: 0) }
    var errorText by remember { mutableStateOf(control?.errorMessage) }
    LaunchedEffect(Unit) {
        while (true) {
            val latest = MessagePlaneBridge.pluginControl
            if (latest != null) {
                control = latest
                state = latest.state
                progress = latest.progress
                errorText = latest.errorMessage
            } else {
                // The control endpoint went away (unload flow, runtime
                // reset): fall back to the real state instead of freezing
                // the card at the last control's status and progress.
                control = null
                state = MessagePlanePluginState.NOT_INSTALLED
                progress = 0
                errorText = null
            }
            delay(if (state == MessagePlanePluginState.DOWNLOADING) DOWNLOAD_POLL_MS else IDLE_POLL_MS)
        }
    }

    val statusText = when (state) {
        MessagePlanePluginState.NOT_INSTALLED -> stringResource(R.string.message_plane_plugin_state_not_installed)
        MessagePlanePluginState.DOWNLOADING ->
            stringResource(R.string.message_plane_plugin_state_downloading, progress)

        MessagePlanePluginState.AVAILABLE ->
            stringResource(R.string.message_plane_plugin_state_available, control?.pluginVersion.orEmpty())

        MessagePlanePluginState.INSTALL_FAILED,
        MessagePlanePluginState.LOAD_FAILED,
        -> stringResource(
            R.string.message_plane_plugin_state_failed,
            errorText ?: stringResource(R.string.pref_remote_agent_state_unknown),
        )
    }

    AppCard(
        modifier = Modifier.fillMaxWidth(),
        color = appColor(AppColorRole.SurfaceContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppText(text = stringResource(R.string.message_plane_plugin_title), role = AppTextRole.Subtitle)
            AppText(text = stringResource(R.string.message_plane_plugin_summary), role = AppTextRole.Body)
            AppText(text = statusText, role = AppTextRole.Body)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppPrimaryButton(
                    onClick = {
                        control?.install(
                            onFailure = { message ->
                                scope.launch {
                                    snackbarHostState.showLatestSnackbar(
                                        context.getString(R.string.message_plane_plugin_install_failed, message),
                                    )
                                }
                            },
                        )
                    },
                    enabled = control != null &&
                        state != MessagePlanePluginState.AVAILABLE &&
                        state != MessagePlanePluginState.DOWNLOADING,
                ) {
                    AppText(stringResource(R.string.message_plane_plugin_install))
                }
                AppPrimaryButton(
                    onClick = {
                        control?.uninstall(
                            onSuccess = {
                                scope.launch {
                                    snackbarHostState.showLatestSnackbar(
                                        context.getString(R.string.message_plane_plugin_uninstalled_toast),
                                    )
                                }
                            },
                            onFailure = { message ->
                                scope.launch {
                                    snackbarHostState.showLatestSnackbar(message)
                                }
                            },
                        )
                    },
                    enabled = control != null &&
                        state != MessagePlanePluginState.NOT_INSTALLED &&
                        state != MessagePlanePluginState.DOWNLOADING,
                ) {
                    AppText(stringResource(R.string.message_plane_plugin_uninstall))
                }
            }
        }
    }
}

private const val DOWNLOAD_POLL_MS = 200L
private const val IDLE_POLL_MS = 1000L

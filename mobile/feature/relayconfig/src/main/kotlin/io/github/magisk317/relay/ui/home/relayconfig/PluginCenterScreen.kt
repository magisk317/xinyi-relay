package io.github.magisk317.relay.ui.home.relayconfig

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.contract.constant.RelayAppConst as Const
import io.github.magisk317.relay.contract.plugin.RelayMarketBridge
import io.github.magisk317.relay.contract.plugin.RelayPluginBadge
import io.github.magisk317.relay.contract.plugin.RelayPluginCenterBridge
import io.github.magisk317.relay.contract.plugin.RelayPluginEntry
import io.github.magisk317.relay.contract.plugin.RelayPluginIds
import io.github.magisk317.relay.contract.plugin.RelayPluginState
import io.github.magisk317.relay.contract.plugin.RelayPluginStatus
import io.github.magisk317.relay.contract.plugin.compareMarketVersions
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.showLatestSnackbar
import io.github.magisk317.uikit.surface.AppAlertDialog
import io.github.magisk317.uikit.surface.AppCard
import io.github.magisk317.uikit.surface.AppLinearProgressIndicator
import io.github.magisk317.uikit.surface.AppPrimaryButton
import io.github.magisk317.uikit.surface.AppTextButton
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.theme.AppColorRole
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.appColor
import io.github.magisk317.uikit.theme.currentUiKitStyle
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Plugin-center page: lists every plugin this host build knows, each with its
 * provenance badge, live loader state and install/uninstall controls. The
 * catalog is published at app-infrastructure init by the runtime through
 * [RelayPluginCenterBridge], so this feature module stays contract-only; a
 * future plugin only has to add a runtime adapter to appear here. Loader
 * state is polled while the page is composed (fast while a transfer is in
 * flight, idle-tick otherwise) because the loader faces expose no flow.
 */
@Composable
fun PluginCenterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { AppSnackbarHostState() }
    val entries = RelayPluginCenterBridge.entries
    LaunchedEffect(Unit) { RelayMarketBridge.refresh?.invoke() }
    var snapshots by remember(entries) {
        mutableStateOf(entries.associate { entry -> entry.id to entry.status() })
    }
    var pendingUninstall by remember { mutableStateOf<RelayPluginEntry?>(null) }

    LaunchedEffect(entries) {
        while (true) {
            snapshots = entries.associate { entry -> entry.id to entry.status() }
            val busy = snapshots.values.any {
                it.state == RelayPluginState.DOWNLOADING || it.state == RelayPluginState.UNINSTALLING
            }
            delay(if (busy) BUSY_POLL_MS else IDLE_POLL_MS)
        }
    }

    val pluginCenterBody: @Composable (PaddingValues) -> Unit = { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Const.SPACING_SMALL.dp),
        ) {
            Spacer(modifier = Modifier.height(Const.PADDING_SMALL.dp))
            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Const.PADDING_SMALL.dp),
                ) {
                    AppText(
                        text = stringResource(R.string.plugin_center_empty),
                        role = AppTextRole.Body,
                    )
                }
            }
            entries.forEach { entry ->
                val status = snapshots[entry.id]
                    ?: RelayPluginStatus(state = RelayPluginState.NOT_INSTALLED)
                PluginEntryCard(
                    entry = entry,
                    status = status,
                    updateVersion = RelayMarketBridge.listingFor(entry.id)?.version.orEmpty()
                        .takeIf {
                            status.state == RelayPluginState.AVAILABLE &&
                                compareMarketVersions(it, status.version) > 0
                        },
                    onRequestUninstall = { pendingUninstall = entry },
                    onOperationFailure = { message ->
                        scope.launch {
                            snackbarHostState.showLatestSnackbar(
                                context.getString(R.string.plugin_operation_failed_toast, message),
                            )
                        }
                    },
                )
            }
            MarketplaceFooter()
            Spacer(modifier = Modifier.height(Const.PADDING_SMALL.dp))
        }
    }

    when (currentUiKitStyle()) {
        UiKitStyle.Miuix -> PluginCenterScreenMiuix(
            title = stringResource(R.string.plugin_center_title),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = pluginCenterBody,
        )

        UiKitStyle.Expressive -> PluginCenterScreenMaterial(
            title = stringResource(R.string.plugin_center_title),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = pluginCenterBody,
        )
    }

    val pending = pendingUninstall
    if (pending != null) {
        AppAlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { AppText(text = stringResource(R.string.plugin_uninstall_confirm_title)) },
            text = {
                AppText(
                    text = stringResource(R.string.plugin_uninstall_confirm_message),
                    role = AppTextRole.BodySmall,
                )
            },
            confirmButton = {
                AppTextButton(
                    text = stringResource(R.string.plugin_uninstall),
                    onClick = {
                        pendingUninstall = null
                        pending.uninstall(
                            onSuccess = {
                                scope.launch {
                                    snackbarHostState.showLatestSnackbar(
                                        context.getString(R.string.plugin_uninstalled_toast),
                                    )
                                }
                            },
                            onFailure = { message ->
                                scope.launch {
                                    snackbarHostState.showLatestSnackbar(
                                        context.getString(R.string.plugin_operation_failed_toast, message),
                                    )
                                }
                            },
                        )
                    },
                    color = appColor(AppColorRole.Error),
                )
            },
            dismissButton = {
                AppTextButton(
                    text = stringResource(R.string.cancel),
                    onClick = { pendingUninstall = null },
                )
            },
        )
    }
}

@Composable
private fun PluginEntryCard(
    entry: RelayPluginEntry,
    status: RelayPluginStatus,
    updateVersion: String?,
    onRequestUninstall: () -> Unit,
    onOperationFailure: (String) -> Unit,
) {
    val failed = status.state == RelayPluginState.INSTALL_FAILED ||
        status.state == RelayPluginState.LOAD_FAILED
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        color = appColor(if (failed) AppColorRole.ErrorContainer else AppColorRole.SurfaceContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppText(text = pluginTitleText(entry.id), role = AppTextRole.Subtitle)
                Spacer(modifier = Modifier.width(8.dp))
                BadgePill(entry.badge)
            }
            AppText(text = pluginSummaryText(entry.id), role = AppTextRole.BodySmall)
            AppText(text = pluginStatusText(status), role = AppTextRole.Body)
            if (updateVersion != null) {
                AppText(
                    text = stringResource(R.string.plugin_update_available, updateVersion),
                    role = AppTextRole.BodySmall,
                    color = appColor(AppColorRole.Primary),
                )
            }
            if (status.state == RelayPluginState.DOWNLOADING) {
                AppLinearProgressIndicator(
                    progress = status.progress / 100f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (status.state == RelayPluginState.UNINSTALLING) {
                AppLinearProgressIndicator(
                    progress = null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppPrimaryButton(
                    onClick = {
                        entry.install(
                            onSuccess = null,
                            onFailure = onOperationFailure,
                        )
                    },
                    enabled = entry.actionable &&
                        (status.state in INSTALLABLE_STATES || updateVersion != null),
                ) {
                    AppText(
                        stringResource(
                            if (updateVersion != null) R.string.plugin_update else R.string.plugin_install,
                        ),
                    )
                }
                AppPrimaryButton(
                    onClick = onRequestUninstall,
                    enabled = entry.actionable && status.state in UNINSTALLABLE_STATES,
                ) {
                    AppText(stringResource(R.string.plugin_uninstall))
                }
            }
        }
    }
}

@Composable
private fun MarketplaceFooter() {
    val lastSyncAt = RelayMarketBridge.lastSyncAt
    val syncLabel = if (lastSyncAt <= 0L) {
        stringResource(R.string.plugin_market_never)
    } else {
        remember(lastSyncAt) {
            SimpleDateFormat.getDateTimeInstance(SimpleDateFormat.SHORT, SimpleDateFormat.SHORT)
                .format(Date(lastSyncAt))
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Const.PADDING_SMALL.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppText(
            text = stringResource(R.string.plugin_market_last_sync, syncLabel),
            role = AppTextRole.BodySmall,
        )
        AppTextButton(
            text = stringResource(R.string.plugin_market_refresh),
            onClick = { RelayMarketBridge.refresh?.invoke() },
        )
    }
}

@Composable
private fun BadgePill(badge: RelayPluginBadge) {
    val labelRes = if (badge == RelayPluginBadge.OFFICIAL) {
        R.string.plugin_badge_official
    } else {
        R.string.plugin_badge_experimental
    }
    Box(
        modifier = Modifier
            .background(appColor(AppColorRole.TertiaryContainer), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        AppText(
            text = stringResource(labelRes),
            role = AppTextRole.BodySmall,
            color = appColor(AppColorRole.OnTertiaryContainer),
        )
    }
}

@Composable
private fun pluginTitleText(id: String): String = when (id) {
    RelayPluginIds.MESSAGE_PLANE -> stringResource(R.string.message_plane_plugin_title)
    RelayPluginIds.MATRIX_E2EE -> stringResource(R.string.matrix_e2ee_feature_title)
    else -> id
}

@Composable
private fun pluginSummaryText(id: String): String = when (id) {
    RelayPluginIds.MESSAGE_PLANE -> stringResource(R.string.message_plane_plugin_summary)
    RelayPluginIds.MATRIX_E2EE -> stringResource(R.string.plugin_matrix_e2ee_summary)
    else -> ""
}

@Composable
private fun pluginStatusText(status: RelayPluginStatus): String = when (status.state) {
    RelayPluginState.NOT_APPLICABLE -> stringResource(R.string.plugin_state_not_applicable)
    RelayPluginState.NOT_INSTALLED -> stringResource(R.string.plugin_state_not_installed)
    RelayPluginState.DOWNLOADING -> stringResource(R.string.plugin_state_downloading, status.progress)
    RelayPluginState.UNINSTALLING -> stringResource(R.string.plugin_state_uninstalling)
    RelayPluginState.AVAILABLE -> if (status.version.isBlank()) {
        stringResource(R.string.plugin_state_available)
    } else {
        stringResource(R.string.plugin_state_available_version, status.version)
    }

    RelayPluginState.INSTALL_FAILED,
    RelayPluginState.LOAD_FAILED,
    -> stringResource(
        R.string.plugin_state_failed,
        status.error ?: stringResource(R.string.plugin_state_unknown_error),
    )
}

private val INSTALLABLE_STATES = setOf(
    RelayPluginState.NOT_INSTALLED,
    RelayPluginState.INSTALL_FAILED,
    RelayPluginState.LOAD_FAILED,
)

private val UNINSTALLABLE_STATES = setOf(
    RelayPluginState.AVAILABLE,
    RelayPluginState.INSTALL_FAILED,
    RelayPluginState.LOAD_FAILED,
)

private const val BUSY_POLL_MS = 200L
private const val IDLE_POLL_MS = 1000L

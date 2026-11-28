package io.github.magisk317.relay.desktop.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.desktop.i18n.DesktopLocale
import io.github.magisk317.relay.desktop.i18n.DesktopMessages
import io.github.magisk317.relay.desktop.remote.DesktopRealtimeFeed
import io.github.magisk317.relay.desktop.session.DesktopAppearance
import io.github.magisk317.relay.desktop.session.DesktopConsoleState
import io.github.magisk317.relay.desktop.session.DesktopRunMode
import io.github.magisk317.relay.desktop.session.DesktopSessionState
import io.github.magisk317.relay.desktop.ui.ActionButton
import io.github.magisk317.relay.desktop.ui.ActionTone
import io.github.magisk317.relay.desktop.ui.ConsoleMuted
import io.github.magisk317.relay.desktop.ui.ErrorBanner
import io.github.magisk317.relay.desktop.ui.LiveBadge
import io.github.magisk317.relay.desktop.ui.LoadingCard
import io.github.magisk317.relay.desktop.ui.NoticeCard
import io.github.magisk317.relay.desktop.ui.PageShell
import io.github.magisk317.relay.desktop.ui.RelayOption
import io.github.magisk317.relay.desktop.ui.RelayBadge
import io.github.magisk317.relay.desktop.ui.RelaySelect
import io.github.magisk317.relay.desktop.ui.RelayTone
import io.github.magisk317.relay.desktop.ui.SurfaceCard
import io.github.magisk317.relay.desktop.ui.ToggleRow
import io.github.magisk317.relay.desktop.ui.formatTimestamp
import kotlinx.coroutines.launch
import io.github.magisk317.relay.desktop.platform.DesktopLog
import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.SenderSubscription
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigMigrator
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.HandlingMode
import io.github.magisk317.relay.desktop.config.buildReplaceControlPlaneMutation
import io.github.magisk317.relay.desktop.config.supportsDeviceConfigV2

/**
 * Desktop port of the webUI settings page: the config state of the selected
 * device, the desktop run mode selector and the admin password form. The
 * webUI keeps structured editing on the apps and senders pages, so this page
 * only reports status; the run mode is a KMP-track addition (the webUI has no
 * such setting) that gates the local mirror assembly.
 */
@Composable
fun SettingsPage(
    session: DesktopSessionState,
    console: DesktopConsoleState,
    feed: DesktopRealtimeFeed,
    locale: DesktopLocale,
) {
    val scope = rememberCoroutineScope()
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    val selectedDevice = console.devices.firstOrNull { it.id == console.selectedDeviceId }
    val deviceConfigV2 = supportsDeviceConfigV2(selectedDevice?.capabilities)
    val controlPlane = console.root.controlPlane
    val effectiveModes = controlPlane?.let(ControlPlaneConfigMigrator::effectiveModes)
    val sourceApps = console.selectedDeviceId
        ?.let { console.root.deviceAppInfos[it.toString()] }
        .orEmpty()
    val sourceCounts = AppSourceMode.entries.associateWith { mode -> sourceApps.count { it.sourceMode == mode } }
    val subscriptionCounts = SenderSubscription.entries.associateWith { subscription ->
        console.root.senders.count { it.status == 1 && subscription in it.subscriptions }
    }

    fun persistControlPlane(next: ControlPlaneConfigSnapshot) {
        scope.launch {
            runCatching {
                console.queueMutation(buildReplaceControlPlaneMutation(next), "control_plane:update")
            }.onFailure { failure ->
                DesktopLog.warn(
                    key = "settings.controlPlaneMutation",
                    message = "control-plane replacement could not be queued",
                    fields = mapOf("error" to (failure::class.simpleName ?: "Throwable")),
                )
            }
        }
    }

    val actions: @Composable () -> Unit = {
        LiveBadge(connected = feed.connected, locale = locale)
        ActionButton(
            text = DesktopMessages.t(locale, "settings.refresh"),
            onClick = {
                scope.launch {
                    runCatching { console.refreshConfig() }
                    .onFailure { error ->
                        DesktopLog.warn(
                            key = "settings.refreshConfig",
                            message = "config refresh from the settings page failed",
                            fields = mapOf("error" to (error::class.simpleName ?: "Throwable")),
                        )
                        }
                }
            },
            tone = ActionTone.NEUTRAL,
        )
    }

    if (console.loading && console.config == null && console.error.isBlank()) {
        PageShell(
            title = DesktopMessages.t(locale, "settings.title"),
            description = DesktopMessages.t(locale, "settings.description"),
            badge = DesktopMessages.t(locale, "settings.title"),
            locale = locale,
            actions = actions,
        ) {
            LoadingCard(
                title = DesktopMessages.t(locale, "settings.loadingTitle"),
                message = DesktopMessages.t(locale, "settings.loadingMessage"),
                locale = locale,
            )
        }
        return
    }

    PageShell(
        title = DesktopMessages.t(locale, "settings.title"),
        description = DesktopMessages.t(locale, "settings.remoteDescription"),
        badge = DesktopMessages.t(locale, "settings.title"),
        locale = locale,
        actions = actions,
    ) {
        ErrorBanner(message = console.error, locale = locale)
        if (!deviceConfigV2) {
            NoticeCard(text = DesktopMessages.t(locale, "settings.deviceConfigUpgradeRequired"))
        }
        SurfaceCard(
            title = DesktopMessages.t(locale, "settings.controlPlaneTitle"),
            subtitle = DesktopMessages.t(locale, "settings.controlPlaneSubtitle"),
        ) {
            val snapshot = controlPlane
            if (snapshot == null) {
                Text(
                    text = DesktopMessages.t(locale, "settings.controlPlaneUnavailableMessage"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConsoleMuted,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToggleRow(
                        label = DesktopMessages.t(locale, "settings.moduleEnabled"),
                        checked = snapshot.moduleEnabled,
                        enabled = !console.saving && deviceConfigV2,
                        onCheckedChange = { value -> persistControlPlane(snapshot.copy(moduleEnabled = value)) },
                    )
                    ToggleRow(
                        label = DesktopMessages.t(locale, "settings.verificationEnabled"),
                        checked = snapshot.verificationFeaturesEnabled,
                        enabled = !console.saving && deviceConfigV2,
                        onCheckedChange = { value -> persistControlPlane(snapshot.copy(verificationFeaturesEnabled = value)) },
                    )
                    ToggleRow(
                        label = DesktopMessages.t(locale, "settings.externalDeliveryEnabled"),
                        checked = snapshot.externalDeliveryEnabled,
                        enabled = !console.saving && deviceConfigV2,
                        onCheckedChange = { value -> persistControlPlane(snapshot.copy(externalDeliveryEnabled = value)) },
                    )
                }
            }
        }
        if (controlPlane != null && effectiveModes != null) {
            SurfaceCard(
                title = DesktopMessages.t(locale, "settings.categoriesTitle"),
                subtitle = DesktopMessages.t(locale, "settings.categoriesSubtitle"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ControlPlaneModeRow(
                        label = DesktopMessages.t(locale, "settings.category.smsCode"),
                        configured = controlPlane.categories.smsCode,
                        effective = effectiveModes.smsCode,
                        locale = locale,
                        enabled = !console.saving && deviceConfigV2,
                        onChange = { mode ->
                            persistControlPlane(controlPlane.copy(categories = controlPlane.categories.copy(smsCode = mode)))
                        },
                    )
                    ControlPlaneModeRow(
                        label = DesktopMessages.t(locale, "settings.category.smsPlain"),
                        configured = controlPlane.categories.smsPlain,
                        effective = effectiveModes.smsPlain,
                        locale = locale,
                        enabled = !console.saving && deviceConfigV2,
                        onChange = { mode ->
                            persistControlPlane(controlPlane.copy(categories = controlPlane.categories.copy(smsPlain = mode)))
                        },
                    )
                    ControlPlaneModeRow(
                        label = DesktopMessages.t(locale, "settings.category.appNotify"),
                        configured = controlPlane.categories.appNotify,
                        effective = effectiveModes.appNotify,
                        locale = locale,
                        enabled = !console.saving && deviceConfigV2,
                        onChange = { mode ->
                            persistControlPlane(controlPlane.copy(categories = controlPlane.categories.copy(appNotify = mode)))
                        },
                    )
                    ControlPlaneModeRow(
                        label = DesktopMessages.t(locale, "settings.category.callStart"),
                        configured = controlPlane.categories.callStart,
                        effective = effectiveModes.callStart,
                        locale = locale,
                        enabled = !console.saving && deviceConfigV2,
                        onChange = { mode ->
                            persistControlPlane(controlPlane.copy(categories = controlPlane.categories.copy(callStart = mode)))
                        },
                    )
                    ControlPlaneModeRow(
                        label = DesktopMessages.t(locale, "settings.category.callFinal"),
                        configured = controlPlane.categories.callFinal,
                        effective = effectiveModes.callFinal,
                        locale = locale,
                        enabled = !console.saving && deviceConfigV2,
                        onChange = { mode ->
                            persistControlPlane(controlPlane.copy(categories = controlPlane.categories.copy(callFinal = mode)))
                        },
                    )
                }
            }
        }
        SurfaceCard(
            title = DesktopMessages.t(locale, "settings.summaryTitle"),
            subtitle = DesktopMessages.t(locale, "settings.summarySubtitle"),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = DesktopMessages.t(locale, "settings.sourceSummary"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    AppSourceMode.entries.forEach { mode ->
                        SettingsSummaryLine(
                            label = DesktopMessages.t(locale, "apps.sourceMode.${mode.name}"),
                            value = sourceCounts[mode] ?: 0,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = DesktopMessages.t(locale, "settings.senderSummary"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    SenderSubscription.entries.forEach { subscription ->
                        val subscriptionKey = when (subscription) {
                            SenderSubscription.SMS_CODE -> "smsCode"
                            SenderSubscription.SMS_PLAIN -> "smsPlain"
                            SenderSubscription.APP_NOTIFY -> "appNotify"
                            SenderSubscription.CALL_NOTIFY -> "callNotify"
                        }
                        SettingsSummaryLine(
                            label = DesktopMessages.t(locale, "senders.subscription.$subscriptionKey"),
                            value = subscriptionCounts[subscription] ?: 0,
                        )
                    }
                }
            }
        }
        if (notice.isNotBlank()) {
            NoticeCard(text = notice)
        }
        SurfaceCard(
            title = DesktopMessages.t(locale, "appearance.title"),
            subtitle = DesktopMessages.t(locale, "appearance.description"),
        ) {
            RelaySelect(
                value = session.appearance.name,
                options = DesktopAppearance.entries.map { value ->
                    RelayOption(
                        value = value.name,
                        label = DesktopMessages.t(locale, "appearance.${value.name.lowercase()}"),
                    )
                },
                onValueChange = { value ->
                    DesktopAppearance.entries.firstOrNull { it.name == value }?.let(session::updateAppearance)
                },
            )
        }
        SurfaceCard(
            title = DesktopMessages.t(locale, "settings.cloudTitle"),
            subtitle = DesktopMessages.t(
                locale,
                "settings.cloudSubtitle",
                mapOf("revision" to (console.config?.revision ?: 0L)),
            ),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val selectedDeviceId = console.selectedDeviceId
                val selectedName = console.devices
                    .firstOrNull { it.id == selectedDeviceId }
                    ?.deviceName
                    ?: DesktopMessages.t(locale, "common.unknown")
                Text(
                    text = if (selectedDeviceId != null) {
                        DesktopMessages.t(
                            locale,
                            "records.deviceBadge",
                            mapOf("deviceId" to selectedDeviceId),
                        ) + " · " + selectedName
                    } else {
                        DesktopMessages.t(locale, "common.none")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConsoleMuted,
                )
                val config = console.config
                Text(
                    text = if (config != null) {
                        "pending commands: ${config.pendingCommands.size}"
                    } else {
                        DesktopMessages.t(locale, "common.none")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConsoleMuted,
                )
                Text(
                    text = if (config != null) {
                        "updated: ${formatTimestamp(config.updatedAt)}"
                    } else {
                        DesktopMessages.t(locale, "common.none")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConsoleMuted,
                )
                Text(
                    text = DesktopMessages.t(locale, "settings.remoteDescription"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConsoleMuted,
                )
            }
        }
        // Run mode: the desktop `RunMode` surface, exposed as a
        // selector. Switching re-assembles the local mirror in the shell
        // (Remote closes it, Local/Hybrid open and re-sync) and persists
        // immediately; the footer's mirror read-out follows the status on its
        // own. Read routing stays on the remote client for now - the subtitle
        // says so, and the remaining Local switch-over lives in the parity gap
        // list.
        SurfaceCard(
            title = DesktopMessages.t(locale, "settings.runModeTitle"),
            subtitle = DesktopMessages.t(locale, "settings.runModeSubtitle"),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RelaySelect(
                    value = session.runMode.name,
                    options = DesktopRunMode.entries.map { mode ->
                        RelayOption(
                            value = mode.name,
                            label = DesktopMessages.t(locale, mode.labelKey),
                            description = DesktopMessages.t(locale, mode.descriptionKey),
                        )
                    },
                    onValueChange = { value ->
                        DesktopRunMode.entries.firstOrNull { it.name == value }
                            ?.let(session::switchRunMode)
                    },
                )
                Text(
                    text = DesktopMessages.t(
                        locale,
                        "settings.runMode.active",
                        mapOf(
                            "mode" to DesktopMessages.t(locale, session.runMode.labelKey),
                            "effect" to DesktopMessages.t(locale, session.runMode.descriptionKey),
                        ),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConsoleMuted,
                )
            }
        }
        SurfaceCard(
            title = DesktopMessages.t(locale, "settings.accountTitle"),
            subtitle = "${DesktopMessages.t(locale, "settings.accountSubtitle")} (${session.username})",
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PasswordField(
                    value = currentPassword,
                    onValueChange = { value -> currentPassword = value },
                    label = DesktopMessages.t(locale, "settings.accountCurrentPassword"),
                    modifier = Modifier.weight(1f),
                )
                PasswordField(
                    value = newPassword,
                    onValueChange = { value -> newPassword = value },
                    label = DesktopMessages.t(locale, "settings.accountNewPassword"),
                    modifier = Modifier.weight(1f),
                )
            }
            ActionButton(
                text = DesktopMessages.t(locale, "settings.accountSavePassword"),
                onClick = {
                    notice = ""
                    val client = session.currentClient()
                    if (client == null) {
                        console.showError(DesktopMessages.t(locale, "common.saveFailed"))
                        return@ActionButton
                    }
                    scope.launch {
                        runCatching { client.changePassword(currentPassword, newPassword) }
                            .onSuccess {
                                currentPassword = ""
                                newPassword = ""
                                notice = DesktopMessages.t(locale, "settings.accountPasswordUpdated")
                            }
                            .onFailure { failure ->
                                console.showError(
                                    failure.message ?: DesktopMessages.t(locale, "common.saveFailed"),
                                )
                            }
                    }
                },
                modifier = Modifier.padding(top = 16.dp),
                tone = ActionTone.PRIMARY,
                enabled = !console.saving && currentPassword.isNotEmpty() && newPassword.isNotEmpty(),
            )
        }
    }
}

/**
 * The string-based OutlinedTextField overload stays until desktop compose ships
 * InputTransformation.password for the state-based API; the deprecation is pinned
 * to this one helper instead of the whole file.
 */
@Suppress("DEPRECATION")
@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = modifier,
    )
}

@Composable
private fun ControlPlaneModeRow(
    label: String,
    configured: HandlingMode,
    effective: HandlingMode,
    locale: DesktopLocale,
    enabled: Boolean,
    onChange: (HandlingMode) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(
                    text = DesktopMessages.t(locale, "settings.effectiveMode"),
                    style = MaterialTheme.typography.bodySmall,
                    color = ConsoleMuted,
                )
                RelayBadge(
                    text = DesktopMessages.t(locale, "settings.mode.${effective.name}"),
                    tone = when (effective) {
                        HandlingMode.OFF -> RelayTone.MUTED
                        HandlingMode.LOCAL_ONLY -> RelayTone.ACCENT
                        HandlingMode.FORWARD -> RelayTone.SUCCESS
                    },
                )
            }
        }
        RelaySelect(
            value = configured.name,
            options = HandlingMode.entries.map { mode ->
                RelayOption(mode.name, DesktopMessages.t(locale, "settings.mode.${mode.name}"))
            },
            onValueChange = { value ->
                HandlingMode.entries.firstOrNull { it.name == value }?.let(onChange)
            },
            modifier = Modifier.widthIn(min = 190.dp, max = 260.dp),
            enabled = enabled,
        )
    }
}

@Composable
private fun SettingsSummaryLine(label: String, value: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = ConsoleMuted)
        Text(value.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

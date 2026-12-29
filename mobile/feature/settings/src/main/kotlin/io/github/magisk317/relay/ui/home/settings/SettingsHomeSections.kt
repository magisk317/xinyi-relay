package io.github.magisk317.relay.ui.home.settings

import io.github.magisk317.relay.ui.common.StateSwitchItem
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.magisk317.uikit.preference.SectionCard
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.R as UiKitR
import io.github.magisk317.uikit.preference.AppArrowItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.BackupData
import top.yukonga.miuix.kmp.icon.symbol.ControlCenter
import top.yukonga.miuix.kmp.icon.symbol.Desktop
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Messages
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.icon.symbol.Theme


private const val BENCHMARK_SETTINGS_FEATURES_CARD = "xinyi_benchmark_settings_features_card"
private const val BENCHMARK_RELAY_CONFIG_ROW = "xinyi_benchmark_advanced_relay_config"

@Composable
internal fun SettingsGeneralSection(
    launcherIconVisible: Boolean,
    onLauncherIconVisibleChange: (Boolean) -> Unit,
    onOpenThemeSettings: () -> Unit,
) {
    // Two rows and no chrome games: the theme page owns theme and language, the module
    // switch lives on the relay-config page next to the switch it actually gates.
    SectionCard {
        AppArrowItem(
            title = stringResource(id = R.string.pref_theme_settings_title),
            miuixIcon = MiuixIcons.Symbol.Theme,
            summary = stringResource(id = R.string.pref_theme_settings_summary),
            onClick = onOpenThemeSettings,
        )
        StateSwitchItem(
            title = stringResource(id = UiKitR.string.pref_show_launcher_icon_title),
            miuixIcon = MiuixIcons.Symbol.Desktop,
            summary = stringResource(id = UiKitR.string.pref_show_launcher_icon_summary),
            checked = launcherIconVisible,
            onCheckedChange = onLauncherIconVisibleChange,
        )
    }
}

@Composable
internal fun SettingsFeatureSection(
    onOpenVerification: () -> Unit,
    onOpenRelayConfig: () -> Unit,
    onOpenBackgroundTasks: () -> Unit,
) {
    // Three entries and nothing else: the message pipeline pages plus the background-tasks
    // aggregation page behind one row. Every master switch lives inside its own subpage.
    // The benchmark card tag follows the relay row so the macrobenchmark path stays unchanged.
    Box(
        modifier = Modifier.testTag(BENCHMARK_SETTINGS_FEATURES_CARD),
    ) {
        SectionCard {
            AppArrowItem(
                title = stringResource(id = R.string.pref_verification_config_title),
                miuixIcon = MiuixIcons.Symbol.Messages,
                summary = stringResource(id = R.string.pref_verification_config_summary),
                onClick = onOpenVerification,
            )
            AppArrowItem(
                title = stringResource(id = R.string.pref_relay_config_title),
                miuixIcon = MiuixIcons.Symbol.Send,
                summary = stringResource(id = R.string.pref_relay_config_summary),
                modifier = Modifier.testTag(BENCHMARK_RELAY_CONFIG_ROW),
                onClick = onOpenRelayConfig,
            )
            AppArrowItem(
                title = stringResource(id = R.string.settings_group_background_tasks),
                summary = stringResource(id = R.string.settings_group_background_tasks_summary),
                miuixIcon = MiuixIcons.Symbol.ControlCenter,
                onClick = onOpenBackgroundTasks,
            )
        }
    }
}

@Composable
internal fun SettingsAboutUpdatesSection(
    onOpenBackupRestore: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    SectionCard {
        // Backup, restore and the cloud entries live behind one row on their own page; the
        // source chooser and dialogs belong to that page, not to this tab.
        AppArrowItem(
            title = stringResource(id = R.string.settings_backup_restore_entry_title),
            summary = stringResource(id = R.string.settings_backup_restore_entry_summary),
            miuixIcon = MiuixIcons.Symbol.BackupData,
            onClick = onOpenBackupRestore,
        )
        // The diagnostics page now also hosts the update row, the release-only update switches
        // and the runtime log tooling (releases gate the exportable logs away); the row is the
        // single entry (one page, one entry).
        AppArrowItem(
            title = stringResource(id = R.string.diagnostics_title),
            miuixIcon = MiuixIcons.Symbol.Info,
            summary = stringResource(id = R.string.diagnostics_summary),
            onClick = onOpenDiagnostics,
        )
    }
}

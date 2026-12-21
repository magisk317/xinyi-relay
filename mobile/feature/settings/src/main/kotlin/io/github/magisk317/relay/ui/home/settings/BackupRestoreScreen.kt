package io.github.magisk317.relay.ui.home.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.relay.ui.backup.CloudBackupEvents
import io.github.magisk317.relay.ui.backup.CloudBackupGoogleDriveConfig
import io.github.magisk317.relay.ui.backup.CloudBackupRestorePicker
import io.github.magisk317.relay.ui.backup.CloudBackupViewModel
import io.github.magisk317.relay.ui.backup.CloudBackupViewModelFactory
import io.github.magisk317.relay.ui.backup.CloudBackupWebDavDialog
import io.github.magisk317.uikit.R as UiKitR
import io.github.magisk317.uikit.backup.R as BackupUiKitR
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.preference.AppArrowItem
import io.github.magisk317.uikit.preference.SectionCard
import io.github.magisk317.uikit.preference.StateSwitchItem
import io.github.magisk317.uikit.surface.SectionColumn
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle
import io.github.magisk317.xposed.backup.BackupSource

/**
 * Aggregation page behind the settings home's one backup row. Six-directives
 * shape: the page itself is only the backup/restore card - both rows open a
 * source chooser dialog (local vs cloud), so the inline provider panel and the
 * cloud backup list are gone and the cloud surfaces live entirely in dialogs
 * (WebDAV configuration, restore picker, Drive folder config). The automatic
 * backup switch stays, but only once the selected cloud source is usable.
 * Detail-page rows carry no icons; only the home row does.
 */
@Composable
fun BackupRestoreScreen(
    onBack: () -> Unit,
    isActive: Boolean = true,
) {
    val snackbarHostState = remember { AppSnackbarHostState() }
    val activity = LocalActivity.current
    val settingsViewModel = rememberSharedSettingsViewModel()
    val cloudViewModel: CloudBackupViewModel = viewModel(factory = CloudBackupViewModelFactory)
    val selectedSource by cloudViewModel.selectedSource.collectAsStateWithLifecycle()
    val webDavConfigured by cloudViewModel.webDavConfig.collectAsStateWithLifecycle()
    var showWebDavDialog by remember { mutableStateOf(false) }
    var showCloudRestorePicker by remember { mutableStateOf(false) }
    // Same rule as canUseCloudBackup(), derived from collected flows so the
    // page recomposes as soon as a configuration or sign-in lands.
    val cloudReady = when (selectedSource) {
        BackupSource.GOOGLE_DRIVE -> cloudViewModel.hasGoogleDriveBackup()
        BackupSource.WEBDAV -> webDavConfigured != null
    }
    val cloudBusy by cloudViewModel.isLoading.collectAsStateWithLifecycle()
    val autoBackupEnabled by cloudViewModel.autoBackupEnabled.collectAsStateWithLifecycle()
    val backupRestoreActions = rememberSettingsBackupRestoreActions(
        settingsViewModel = settingsViewModel,
        snackbarHostState = snackbarHostState,
        isActive = isActive,
        onRequestCloudBackupRestore = { sourceType, startBackup ->
            val source = when (sourceType) {
                BackupSourceType.GOOGLE_DRIVE -> BackupSource.GOOGLE_DRIVE
                BackupSourceType.WEBDAV -> BackupSource.WEBDAV
                BackupSourceType.LOCAL -> null
            }
            if (source != null && source != cloudViewModel.selectedSource.value) {
                cloudViewModel.switchBackupSource(source)
            }
            if (source != null) {
                when {
                    // Ready sources run the chosen action straight away.
                    cloudViewModel.canUseCloudBackup() && startBackup -> cloudViewModel.backupNow()
                    cloudViewModel.canUseCloudBackup() -> {
                        cloudViewModel.loadBackups()
                        showCloudRestorePicker = true
                    }
                    // Drive not signed in yet: its authorization flow resumes
                    // the same action afterwards, like the old panel did.
                    source == BackupSource.GOOGLE_DRIVE -> {
                        activity?.let {
                            cloudViewModel.signInWithGoogle(
                                it,
                                if (startBackup) CloudBackupViewModel.AfterLoginAction.BackupNow else null,
                            )
                        }
                        if (!startBackup) showCloudRestorePicker = true
                    }
                    // WebDAV without a configuration opens the config dialog.
                    else -> showWebDavDialog = true
                }
            }
        },
    )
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
                    title = stringResource(id = UiKitR.string.pref_backup_title),
                    summary = stringResource(id = R.string.settings_backup_entry_summary),
                    onClick = backupRestoreActions.onBackupClick,
                )
                AppArrowItem(
                    title = stringResource(id = UiKitR.string.pref_restore_title),
                    summary = stringResource(id = R.string.settings_restore_entry_summary),
                    onClick = backupRestoreActions.onRestoreClick,
                )
                if (cloudReady) {
                    StateSwitchItem(
                        title = stringResource(id = BackupUiKitR.string.uikit_backup_auto_enable),
                        summary = stringResource(id = BackupUiKitR.string.uikit_backup_auto_summary),
                        checked = autoBackupEnabled,
                        enabled = !cloudBusy,
                        onCheckedChange = cloudViewModel::setAutoBackup,
                    )
                }
            }
            CloudBackupEvents(viewModel = cloudViewModel)
            if (selectedSource == BackupSource.GOOGLE_DRIVE && cloudViewModel.hasGoogleDriveBackup()) {
                CloudBackupGoogleDriveConfig(viewModel = cloudViewModel)
            }
            if (showWebDavDialog) {
                CloudBackupWebDavDialog(
                    viewModel = cloudViewModel,
                    onDismiss = { showWebDavDialog = false },
                )
            }
            if (showCloudRestorePicker) {
                CloudBackupRestorePicker(
                    viewModel = cloudViewModel,
                    onDismiss = { showCloudRestorePicker = false },
                )
            }
        }
    }
    when (currentUiKitStyle()) {
        UiKitStyle.Miuix -> SettingsSubpageMiuix(
            title = stringResource(id = R.string.settings_backup_restore_entry_title),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = body,
        )

        UiKitStyle.Expressive -> SettingsSubpageMaterial(
            title = stringResource(id = R.string.settings_backup_restore_entry_title),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = body,
        )
    }
}

package io.github.magisk317.relay.ui.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import io.github.magisk317.relay.backup.drive.GoogleDriveBackupConfig
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.backup.BackupEntry
import io.github.magisk317.uikit.backup.BackupProviderKind
import io.github.magisk317.uikit.backup.BackupWebDavConfig
import io.github.magisk317.uikit.backup.CloudBackupRestorePickerDialog
import io.github.magisk317.uikit.backup.R as BackupUiKitR
import io.github.magisk317.uikit.backup.WebDavConfigDialog
import io.github.magisk317.uikit.common.showLatestSnackbar
import io.github.magisk317.uikit.foundation.LocalSnackbarHostState
import io.github.magisk317.uikit.surface.AppPrimaryButton
import io.github.magisk317.uikit.surface.AppSecondaryButton
import io.github.magisk317.uikit.surface.AppTextField
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.theme.AppColorRole
import io.github.magisk317.uikit.theme.appColor
import io.github.magisk317.xposed.backup.BackupSource
import io.github.magisk317.xposed.backup.CloudBackupMeta
import io.github.magisk317.xposed.backup.webdav.WebDavConfig
import kotlinx.coroutines.launch

/**
 * Cloud-backup dialog surfaces and headless effects for the backup & restore
 * page. Six-directives shape: the inline provider panel is gone, so this file
 * owns the pieces the page mounts as dialogs (WebDAV configuration, cloud
 * restore picker, Google Drive folder configuration) plus the headless event
 * routing (one-shot snackbars and the Drive authorization launcher). The
 * standalone cloud page used to build its [CloudBackupViewModel] with the
 * default factory, which has no matching constructor and crashed the process;
 * every caller keeps using [CloudBackupViewModelFactory].
 */

/**
 * Routes [CloudBackupViewModel.CloudBackupEvent] one-shots through the ambient
 * snackbar host and drives the Google Drive authorization launcher. Mount once
 * while the backup page is composed.
 */
@Composable
fun CloudBackupEvents(viewModel: CloudBackupViewModel) {
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current

    val backupSuccessMessage = stringResource(id = R.string.cloud_backup_backup_success)
    val restoreSuccessMessage = stringResource(id = R.string.cloud_backup_restore_success)
    val webDavConnectionSuccessMessage = stringResource(id = R.string.cloud_backup_webdav_connection_success)

    val googleDriveAuthorizationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        viewModel.handleGoogleDriveAuthorizationResult(result.data)
    }

    fun showMessage(message: String) {
        coroutineScope.launch { snackbarHostState.showLatestSnackbar(message) }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is CloudBackupViewModel.CloudBackupEvent.BackupSuccess -> showMessage(backupSuccessMessage)
                is CloudBackupViewModel.CloudBackupEvent.RestoreSuccess -> showMessage(restoreSuccessMessage)
                is CloudBackupViewModel.CloudBackupEvent.WebDavConnectionSuccess ->
                    showMessage(webDavConnectionSuccessMessage)
                is CloudBackupViewModel.CloudBackupEvent.LoginSuccess -> Unit // view model reloads backups
                is CloudBackupViewModel.CloudBackupEvent.GoogleDriveAuthorizationRequired -> {
                    googleDriveAuthorizationLauncher.launch(
                        IntentSenderRequest.Builder(event.pendingIntent).build(),
                    )
                }
                is CloudBackupViewModel.CloudBackupEvent.Error -> showMessage(event.message)
            }
        }
    }
}

/** WebDAV configuration dialog wired to the view model's persisted settings. */
@Composable
fun CloudBackupWebDavDialog(
    viewModel: CloudBackupViewModel,
    onDismiss: () -> Unit,
) {
    val webDavConfig by viewModel.webDavConfig.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()

    WebDavConfigDialog(
        initial = webDavConfig?.toBackupWebDavConfig(),
        busy = isLoading,
        onSave = { draft ->
            if (viewModel.updateWebDavConfig(draft.toWebDavConfig()) != null) {
                onDismiss()
            }
        },
        onTestConnection = { draft -> viewModel.testWebDavConfig(draft.toWebDavConfig()) },
        onDismiss = onDismiss,
    )
}

/**
 * Cloud restore picker: tapping an entry restores immediately and closes the
 * dialog, matching what the panel's list button used to do.
 */
@Composable
fun CloudBackupRestorePicker(
    viewModel: CloudBackupViewModel,
    onDismiss: () -> Unit,
) {
    val backups by viewModel.backups.collectAsStateWithLifecycle()
    val backupListMessage by viewModel.backupListMessage.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()

    CloudBackupRestorePickerDialog(
        backups = backups.map { it.toBackupEntry() },
        busy = isLoading,
        message = backupListMessage,
        onRestore = { backupId ->
            viewModel.restoreBackup(backupId)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** Google Drive folder configuration block, shown only while Drive is the source. */
@Composable
fun CloudBackupGoogleDriveConfig(viewModel: CloudBackupViewModel) {
    val googleDriveConfig by viewModel.googleDriveConfig.collectAsStateWithLifecycle()

    var showGoogleDriveConfig by remember { mutableStateOf(false) }
    var googleDrivePath by remember { mutableStateOf(GoogleDriveBackupConfig.DEFAULT_FOLDER_PATH) }

    LaunchedEffect(googleDriveConfig) {
        googleDrivePath = googleDriveConfig.folderPath
    }

    GoogleDriveConfigSection(
        showConfig = showGoogleDriveConfig,
        folderPath = googleDrivePath,
        savedFolderPath = googleDriveConfig.folderPath,
        onFolderPathChange = { googleDrivePath = it },
        onEdit = { showGoogleDriveConfig = true },
        onSave = {
            viewModel.updateGoogleDriveConfig(GoogleDriveBackupConfig(folderPath = googleDrivePath))
            showGoogleDriveConfig = false
            viewModel.loadBackups()
        },
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
    )
}

/**
 * Builds the screen model with the app context: the default factory has no
 * matching constructor for this screen model (the mismatch crashed the old
 * standalone cloud page), so every caller creates it through this factory.
 */
object CloudBackupViewModelFactory : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val application = checkNotNull(extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]) {
            "CloudBackupViewModel requires the APPLICATION_KEY creation extra"
        }
        @Suppress("UNCHECKED_CAST")
        return CloudBackupViewModel(application) as T
    }
}

@Composable
private fun GoogleDriveConfigSection(
    showConfig: Boolean,
    folderPath: String,
    savedFolderPath: String,
    onFolderPathChange: (String) -> Unit,
    onEdit: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (showConfig) {
            AppText(
                text = stringResource(id = R.string.cloud_backup_google_drive_config_title),
                role = AppTextRole.Subtitle,
            )
            Spacer(modifier = Modifier.height(8.dp))
            AppTextField(
                value = folderPath,
                onValueChange = onFolderPathChange,
                label = stringResource(id = R.string.cloud_backup_google_drive_folder_path),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            AppPrimaryButton(onClick = onSave, modifier = Modifier.fillMaxWidth()) {
                AppText(stringResource(id = BackupUiKitR.string.uikit_backup_save))
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    AppText(
                        text = stringResource(id = R.string.cloud_backup_google_drive_location, savedFolderPath),
                        role = AppTextRole.Body,
                    )
                    AppText(
                        text = stringResource(id = R.string.cloud_backup_google_drive_visible_hint),
                        role = AppTextRole.BodySmall,
                        color = appColor(AppColorRole.OnSurfaceVariant),
                    )
                }
                AppSecondaryButton(onClick = onEdit) {
                    AppText(stringResource(id = BackupUiKitR.string.uikit_backup_edit_config))
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

private fun BackupProviderKind.toBackupSource() = when (this) {
    BackupProviderKind.GoogleDrive -> io.github.magisk317.xposed.backup.BackupSource.GOOGLE_DRIVE
    BackupProviderKind.WebDav -> io.github.magisk317.xposed.backup.BackupSource.WEBDAV
}

private fun CloudBackupMeta.toBackupEntry(): BackupEntry = BackupEntry(
    id = id,
    name = name,
    sizeBytes = size,
    provider = source.toProviderKind(),
)

private fun io.github.magisk317.xposed.backup.BackupSource.toProviderKind(): BackupProviderKind = when (this) {
    io.github.magisk317.xposed.backup.BackupSource.GOOGLE_DRIVE -> BackupProviderKind.GoogleDrive
    io.github.magisk317.xposed.backup.BackupSource.WEBDAV -> BackupProviderKind.WebDav
}

private fun WebDavConfig.toBackupWebDavConfig(): BackupWebDavConfig = BackupWebDavConfig(
    serverUrl = serverUrl,
    username = username,
    password = password,
    remotePath = remotePath,
)

private fun BackupWebDavConfig.toWebDavConfig(): WebDavConfig = WebDavConfig(
    serverUrl = serverUrl,
    username = username,
    password = password,
    remotePath = remotePath.ifBlank { WebDavConfig.DEFAULT_REMOTE_PATH },
)

package io.github.magisk317.relay.ui.home.settings

import android.content.Intent
import android.content.pm.PackageManager
import io.github.magisk317.relay.android.diagnostics.RuntimeDiagnosticsBridge
import io.github.magisk317.uikit.common.AppSnackbarHost
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.showLatestSnackbar

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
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
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.relay.android.data.datasource.PreferenceDataSource
import io.github.magisk317.relay.android.prefs.HookPreferenceMirror
import io.github.magisk317.relay.contract.constant.RelayPrefConst as PrefConst
import io.github.magisk317.relay.contract.constant.RelayAppConst as Const
import io.github.magisk317.relay.android.common.utils.SensitiveLogPolicy
import io.github.magisk317.smscode.runtime.common.diagnostics.RuntimeLogStore
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.R as UiKitR
import io.github.magisk317.relay.contract.settings.DiagnosticsSettingsSnapshot
import io.github.magisk317.relay.contract.settings.DiagnosticsSettingsUpdate
import io.github.magisk317.uikit.preference.StatusSettingsSection
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun SettingsHomeScreen(
    onOpenVerification: () -> Unit,
    onOpenThemeSettings: () -> Unit,
    onOpenRelayConfig: () -> Unit,
    onOpenBackgroundTasks: () -> Unit = {},
    onOpenBackupRestore: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    isActive: Boolean = true,
    bottomContentPadding: Dp = 0.dp,
) {
    val workPolicy = settingsPageWorkPolicy(isActive)
    val preferenceDataSource: PreferenceDataSource = koinInject()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedSnackbarText = stringResource(id = R.string.pref_sync_snackbar)
    val launcherIconFailedText = stringResource(id = UiKitR.string.pref_show_launcher_icon_failed)
    val snackbarHostState = remember { AppSnackbarHostState() }
    val settingsViewModel = rememberSharedSettingsViewModel()
    val notifySaved: () -> Unit = {
        scope.launch {
            snackbarHostState.showLatestSnackbar(savedSnackbarText)
        }
    }
    var launcherIconVisible by remember { mutableStateOf(true) }
    val navigationBarPadding = WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val effectiveBottomPadding = maxOf(bottomContentPadding, navigationBarPadding)

    LaunchedEffect(context, workPolicy) {
        if (!workPolicy.inspectLauncherIcon) return@LaunchedEffect
        val visible = settingsViewModel.isLauncherIconVisible()
        launcherIconVisible = visible
        if (preferenceDataSource.getBoolean(PrefConst.KEY_SHOW_LAUNCHER_ICON, true) != visible) {
            preferenceDataSource.setBoolean(PrefConst.KEY_SHOW_LAUNCHER_ICON, visible)
            if (workPolicy.publishLauncherMirror) {
                HookPreferenceMirror.publish(context)
            }
        }
    }

    val settingsHomeBody: @Composable (PaddingValues) -> Unit = { listPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(listPadding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Const.SPACING_SMALL.dp),
        ) {
            Spacer(modifier = Modifier.height(Const.SPACING_SMALL.dp))

            SettingsGeneralSection(
                launcherIconVisible = launcherIconVisible,
                onLauncherIconVisibleChange = { visible ->
                    launcherIconVisible = visible
                    scope.launch {
                        if (settingsViewModel.setLauncherIconVisible(visible)) {
                            preferenceDataSource.setBoolean(PrefConst.KEY_SHOW_LAUNCHER_ICON, visible)
                            HookPreferenceMirror.publish(context)
                            notifySaved()
                        } else {
                            launcherIconVisible = !visible
                            preferenceDataSource.setBoolean(PrefConst.KEY_SHOW_LAUNCHER_ICON, !visible)
                            HookPreferenceMirror.publish(context)
                            snackbarHostState.showLatestSnackbar(launcherIconFailedText)
                        }
                    }
                },
                onOpenThemeSettings = onOpenThemeSettings,
            )
            SettingsFeatureSection(
                onOpenVerification = onOpenVerification,
                onOpenRelayConfig = onOpenRelayConfig,
                onOpenBackgroundTasks = onOpenBackgroundTasks,
            )
            SettingsAboutUpdatesSection(
                onOpenBackupRestore = onOpenBackupRestore,
                onOpenDiagnostics = onOpenDiagnostics,
            )
            Spacer(modifier = Modifier.height(Const.PADDING_SMALL.dp + effectiveBottomPadding))
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (currentUiKitStyle()) {
            UiKitStyle.Miuix -> SettingsHomeScreenMiuix(
                title = stringResource(id = R.string.tab_settings),
                onBack = onBack,
                body = settingsHomeBody,
            )

            UiKitStyle.Expressive -> SettingsHomeScreenMaterial(
                title = stringResource(id = R.string.tab_settings),
                onBack = onBack,
                body = settingsHomeBody,
            )
        }

        AppSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.padding(bottom = effectiveBottomPadding),
        )
    }
}

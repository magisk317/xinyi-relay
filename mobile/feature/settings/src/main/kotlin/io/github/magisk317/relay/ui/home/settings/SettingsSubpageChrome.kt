package io.github.magisk317.relay.ui.home.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.navigationBarsPadding
import io.github.magisk317.uikit.common.AppSnackbarHost
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.surface.PageScaffoldExpressive
import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode

/**
 * Chrome shared by secondary settings pages (DeviceControl, Diagnostics). Both
 * variants go through the kit page contract (static title, glass top bar over
 * the recording page surface, horizontal-only content insets); the Miuix shell
 * uses `PageScaffoldMiuix`, the Expressive shell `PageScaffoldExpressive`.
 */
@Composable
internal fun SettingsSubpageMiuix(
    title: String,
    onBack: () -> Unit,
    snackbarHostState: AppSnackbarHostState,
    body: @Composable (PaddingValues) -> Unit,
) {
    PageScaffoldMiuix(
        title = title,
        onBack = onBack,
        snackbarHost = {
            AppSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding(),
            )
        },
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}

@Composable
internal fun SettingsSubpageMaterial(
    title: String,
    onBack: () -> Unit,
    snackbarHostState: AppSnackbarHostState,
    body: @Composable (PaddingValues) -> Unit,
) {
    PageScaffoldExpressive(
        title = title,
        onBack = onBack,
        snackbarHost = {
            AppSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding(),
            )
        },
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}

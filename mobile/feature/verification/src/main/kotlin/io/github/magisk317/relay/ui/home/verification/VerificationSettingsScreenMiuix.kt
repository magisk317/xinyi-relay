package io.github.magisk317.relay.ui.home.verification

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.navigationBarsPadding
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.AppSnackbarHost
import io.github.magisk317.uikit.preview.MagiskMultiPreview
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Miuix chrome for the verification-settings screen of the same: the kit PageScaffoldMiuix
 * page contract (static title, glass top bar over the recording page surface, horizontal-only
 * content insets).
 * The five settings dialogs stay at entry level.
 */
@Composable
internal fun VerificationSettingsScreenMiuix(
    title: String,
    onBack: () -> Unit,
    snackbarHostState: AppSnackbarHostState,
    body: @Composable (PaddingValues) -> Unit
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


@MagiskMultiPreview
@Composable
private fun VerificationSettingsScreenMiuixPreview() {
    VerificationSettingsScreenMiuix(
        title = "Sample",
        onBack = {},
        snackbarHostState = AppSnackbarHostState(),
        body = { _ -> MiuixText("Preview") },
    )
}

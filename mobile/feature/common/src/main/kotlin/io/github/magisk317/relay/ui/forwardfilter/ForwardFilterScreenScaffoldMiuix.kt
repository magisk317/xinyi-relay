package io.github.magisk317.relay.ui.forwardfilter

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.magisk317.relay.mobile.core.R
import androidx.compose.foundation.layout.navigationBarsPadding
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.AppSnackbarHost
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import io.github.magisk317.uikit.preview.MagiskMultiPreview

/**
 * Miuix chrome for the forward-filter rule screen of the same name: the kit PageScaffoldMiuix
 * page contract (static title, glass top bar over the recording page surface, horizontal-only
 * content insets).
 */
@Composable
internal fun ForwardFilterScreenScaffoldMiuix(
    title: String,
    onBack: () -> Unit,
    snackbarHostState: AppSnackbarHostState,
    onAdd: () -> Unit,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldMiuix(
        title = title,
        onBack = onBack,
        actions = {
            MiuixTextButton(text = stringResource(id = R.string.forward_filter_action_add), onClick = onAdd)
        },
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
private fun ForwardFilterScreenScaffoldMiuixPreview() {
    ForwardFilterScreenScaffoldMiuix(
        title = "Sample",
        onBack = {},
        snackbarHostState = AppSnackbarHostState(),
        onAdd = {},
        body = { _ -> MiuixText("Preview") },
    )
}

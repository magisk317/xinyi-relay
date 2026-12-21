package io.github.magisk317.relay.ui.scheduled

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.ui.res.stringResource
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.surface.AppIcon
import io.github.magisk317.uikit.surface.AppIconButton
import androidx.compose.foundation.layout.navigationBarsPadding
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.AppSnackbarHost
import androidx.compose.material.icons.filled.Check
import io.github.magisk317.uikit.preview.MagiskMultiPreview
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Miuix chrome for the scheduled-task config screen of the same: the kit PageScaffoldMiuix
 * page contract (static title, glass top bar over the recording page surface, horizontal-only
 * content insets).
 */
@Composable
internal fun ScheduledTaskConfigScreenMiuix(
    title: String,
    onBack: () -> Unit,
    onSave: () -> Unit,
    snackbarHostState: AppSnackbarHostState,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldMiuix(
        title = title,
        onBack = onBack,
        actions = {
            AppIconButton(onClick = onSave) {
                AppIcon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = stringResource(R.string.save),
                )
            }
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
private fun ScheduledTaskConfigScreenMiuixPreview() {
    ScheduledTaskConfigScreenMiuix(
        title = "Sample",
        onBack = {},
        onSave = {},
        snackbarHostState = AppSnackbarHostState(),
        body = { _ -> MiuixText("Preview") },
    )
}

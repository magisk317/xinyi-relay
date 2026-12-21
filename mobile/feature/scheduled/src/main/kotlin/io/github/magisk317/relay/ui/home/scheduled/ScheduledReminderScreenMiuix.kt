package io.github.magisk317.relay.ui.home.scheduled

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
 * Miuix chrome for the scheduled-reminder settings screen of the: the kit PageScaffoldMiuix
 * page contract (static title, glass top bar over the recording page surface, horizontal-only
 * content insets).
 * The settings dialog tail stays at entry level.
 */
@Composable
internal fun ScheduledReminderScreenMiuix(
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
private fun ScheduledReminderScreenMiuixPreview() {
    ScheduledReminderScreenMiuix(
        title = "Sample",
        onBack = {},
        snackbarHostState = AppSnackbarHostState(),
        body = { _ -> MiuixText("Preview") },
    )
}

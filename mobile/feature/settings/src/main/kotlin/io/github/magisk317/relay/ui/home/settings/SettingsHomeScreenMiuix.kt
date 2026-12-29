package io.github.magisk317.relay.ui.home.settings

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import io.github.magisk317.uikit.preview.MagiskMultiPreview
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Miuix chrome for the Settings tab of the same name: the kit PageScaffoldMiuix page contract
 * (static title, glass top bar over the recording page surface, horizontal-only content
 * insets).
 * The back icon renders only when the entry supplies an `onBack`; the snackbar and the chooser
 * dialog stay at entry level.
 */
@Composable
internal fun SettingsHomeScreenMiuix(
    title: String,
    onBack: (() -> Unit)?,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldMiuix(
        title = title,
        onBack = onBack,
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}


@MagiskMultiPreview
@Composable
private fun SettingsHomeScreenMiuixPreview() {
    SettingsHomeScreenMiuix(
        title = "Sample",
        onBack = {},
        body = { _ -> MiuixText("Preview") },
    )
}

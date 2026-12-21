package io.github.magisk317.relay.ui.sender

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import io.github.magisk317.uikit.preview.MagiskMultiPreview
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Miuix chrome for the sender-type picker of the same name: the kit PageScaffoldMiuix page
 * contract (static title, glass top bar over the recording page surface, horizontal-only
 * content insets).
 */
@Composable
internal fun SenderTypeScreenMiuix(
    title: String,
    onBack: () -> Unit,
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
private fun SenderTypeScreenMiuixPreview() {
    SenderTypeScreenMiuix(
        title = "Sample",
        onBack = {},
        body = { _ -> MiuixText("Preview") },
    )
}

package io.github.magisk317.relay.ui.sender.forms

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import io.github.magisk317.uikit.preview.MagiskMultiPreview
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Miuix chrome for the schema-driven sender config form of the same: the kit PageScaffoldMiuix
 * page contract (static title, glass top bar over the recording page surface, horizontal-only
 * content insets).
 */
@Composable
internal fun SchemaSenderConfigFormMiuix(
    title: String,
    onBack: () -> Unit,
    onSave: () -> Unit,
    saveLabel: String,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldMiuix(
        title = title,
        onBack = onBack,
        actions = {
            MiuixTextButton(text = saveLabel, onClick = onSave)
        },
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}


@MagiskMultiPreview
@Composable
private fun SchemaSenderConfigFormMiuixPreview() {
    SchemaSenderConfigFormMiuix(
        title = "Sample",
        onBack = {},
        onSave = {},
        saveLabel = "Sample",
        body = { _ -> MiuixText("Preview") },
    )
}

package io.github.magisk317.relay.ui.smscoderule

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import io.github.magisk317.uikit.preview.MagiskMultiPreview

/**
 * Miuix chrome for the rule screen of the same name: the kit PageScaffoldMiuix page contract
 * (static title, glass top bar over the recording page surface, horizontal-only content
 * insets).
 */
@Composable
internal fun SmsCodeRuleEditorScreenMiuix(
    title: String,
    onBack: () -> Unit,
    confirmLabel: String,
    saveEnabled: Boolean,
    saveActionVisible: Boolean,
    onSave: () -> Unit,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldMiuix(
        title = title,
        onBack = onBack,
        actions = {
            if (saveActionVisible) {
                MiuixTextButton(text = confirmLabel, onClick = onSave, enabled = saveEnabled)
            }
        },
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}


@MagiskMultiPreview
@Composable
private fun SmsCodeRuleEditorScreenMiuixPreview() {
    SmsCodeRuleEditorScreenMiuix(
        title = "Sample",
        onBack = {},
        confirmLabel = "Sample",
        saveEnabled = true,
        saveActionVisible = true,
        onSave = {},
        body = { _ -> MiuixText("Preview") },
    )
}

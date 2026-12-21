
package io.github.magisk317.relay.ui.smscoderule

import io.github.magisk317.uikit.surface.PageScaffoldExpressive
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton

/**
 * Expressive/Material chrome for the rule screen of the same name: the kit
 * PageScaffoldExpressive page contract (static title, glass top bar over the recording page
 * surface, horizontal-only content insets).
 */
@Composable
internal fun SmsCodeRuleEditorScreenMaterial(
    title: String,
    onBack: () -> Unit,
    confirmLabel: String,
    saveEnabled: Boolean,
    saveActionVisible: Boolean,
    onSave: () -> Unit,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldExpressive(
        title = title,
        onBack = onBack,
        actions = {
            if (saveActionVisible) {
                TextButton(onClick = onSave, enabled = saveEnabled) {
                    Text(confirmLabel)
                }
            }
        },
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}

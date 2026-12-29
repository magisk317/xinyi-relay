
package io.github.magisk317.relay.ui.home.appconfig

import io.github.magisk317.uikit.surface.PageScaffoldExpressive
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton

/**
 * Expressive/Material chrome for the app-notify sender binding screen of the: the kit
 * PageScaffoldExpressive page contract (static title, glass top bar over the recording page
 * surface, horizontal-only content insets).
 */
@Composable
internal fun AppNotifySenderBindingScreenMaterial(
    title: String,
    onBack: () -> Unit,
    onSave: () -> Unit,
    saveLabel: String,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldExpressive(
        title = title,
        onBack = onBack,
        actions = {
            TextButton(onClick = onSave) {
                Text(saveLabel)
            }
        },
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}

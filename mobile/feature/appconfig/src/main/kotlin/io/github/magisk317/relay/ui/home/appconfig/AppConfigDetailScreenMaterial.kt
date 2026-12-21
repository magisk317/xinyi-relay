
package io.github.magisk317.relay.ui.home.appconfig

import io.github.magisk317.uikit.surface.PageScaffoldExpressive
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable

/**
 * Expressive/Material chrome for the app-config detail screen of the same name: the kit
 * PageScaffoldExpressive page contract (static title, glass top bar over the recording page
 * surface, horizontal-only content insets).
 */
@Composable
internal fun AppConfigDetailScreenMaterial(
    title: String,
    onBack: () -> Unit,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldExpressive(
        title = title,
        onBack = onBack,
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}

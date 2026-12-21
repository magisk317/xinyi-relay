
package io.github.magisk317.relay.ui.home.settings

import io.github.magisk317.uikit.surface.PageScaffoldExpressive
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable

/**
 * Expressive/Material chrome for the Settings tab of the same name: the kit
 * PageScaffoldExpressive page contract (static title, glass top bar over the recording page
 * surface, horizontal-only content insets).
 * The back icon renders only when the entry supplies an `onBack` (pager tab entry passes
 * none); the snackbar and the ui-kit-style chooser dialog stay at entry level.
 */
@Composable
internal fun SettingsHomeScreenMaterial(
    title: String,
    onBack: (() -> Unit)?,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldExpressive(
        title = title,
        onBack = onBack,
        titleMode = PageTitleMode.Static,
        content = { listPadding, _ -> body(listPadding) },
    )
}

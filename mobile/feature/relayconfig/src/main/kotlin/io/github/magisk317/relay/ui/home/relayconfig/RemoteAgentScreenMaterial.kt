
package io.github.magisk317.relay.ui.home.relayconfig

import io.github.magisk317.uikit.surface.PageScaffoldExpressive
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.navigationBarsPadding
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.AppSnackbarHost

/**
 * Expressive/Material chrome for the remote-agent binding screen: the kit
 * PageScaffoldExpressive page contract (static title, glass top bar over the recording page
 * surface, horizontal-only content insets).
 */
@Composable
internal fun RemoteAgentScreenMaterial(
    title: String,
    onBack: () -> Unit,
    snackbarHostState: AppSnackbarHostState,
    body: @Composable (PaddingValues) -> Unit
) {
    PageScaffoldExpressive(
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

package io.github.magisk317.relay.ui.home.forward

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import io.github.magisk317.uikit.surface.DoubleTapToTopOverlay
import io.github.magisk317.uikit.surface.ScrollToTopFAB
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.navigationBarsPadding
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.common.AppSnackbarHost
import io.github.magisk317.uikit.preview.MagiskMultiPreview
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import androidx.compose.foundation.lazy.rememberLazyListState

/**
 * Miuix chrome for the app-scoped forward-filter screen of the: the kit PageScaffoldMiuix page
 * contract (static list title, glass top bar over the recording page surface, horizontal-only
 * content insets).
 * The rule-editor dialog tail stays at entry level.
 */
@Composable
internal fun AppForwardFilterScreenMiuix(
    title: String,
    onBack: () -> Unit,
    snackbarHostState: AppSnackbarHostState,
    listState: LazyListState,
    body: @Composable (PaddingValues) -> Unit
) {
    val scrollScope = rememberCoroutineScope()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = Modifier.fillMaxSize()) {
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
        DoubleTapToTopOverlay(
            onDoubleTap = {
                scrollScope.launch { listState.animateScrollToItem(0) }
            },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 72.dp, top = statusBarTop, end = 112.dp)
                .fillMaxWidth()
                .height(64.dp),
        )
        ScrollToTopFAB(listState = listState)
    }
}


@MagiskMultiPreview
@Composable
private fun AppForwardFilterScreenMiuixPreview() {
    AppForwardFilterScreenMiuix(
        title = "Sample",
        onBack = {},
        snackbarHostState = AppSnackbarHostState(),
        listState = rememberLazyListState(),
        body = { _ -> MiuixText("Preview") },
    )
}

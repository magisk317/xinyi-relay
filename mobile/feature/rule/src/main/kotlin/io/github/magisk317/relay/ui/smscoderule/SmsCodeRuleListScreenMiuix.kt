package io.github.magisk317.relay.ui.smscoderule

import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.PageTitleMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import io.github.magisk317.uikit.surface.DoubleTapToTopOverlay
import io.github.magisk317.uikit.surface.ScrollToTopFAB
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.ui.res.stringResource
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.surface.AppIcon
import io.github.magisk317.uikit.surface.AppIconButton
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.unit.dp
import io.github.magisk317.uikit.surface.AppFloatingActionButton
import androidx.compose.foundation.lazy.rememberLazyListState
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import io.github.magisk317.uikit.preview.MagiskMultiPreview
import io.github.magisk317.uikit.surface.AppRefreshIcon

/**
 * Miuix chrome for the rule screen of the same name: the kit PageScaffoldMiuix page contract
 * (static list title, glass top bar over the recording page surface, horizontal-only content
 * insets).
 */
@Composable
internal fun SmsCodeRuleListScreenMiuix(
    title: String,
    onBack: () -> Unit,
    onSourceSettingsClick: () -> Unit,
    onRefresh: () -> Unit,
    refreshEnabled: Boolean,
    refreshing: Boolean = false,
    onAddClick: () -> Unit,
    fabContentDescription: String,
    listState: LazyListState,
    body: @Composable (PaddingValues) -> Unit
) {
    val scrollScope = rememberCoroutineScope()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = Modifier.fillMaxSize()) {
        PageScaffoldMiuix(
            title = title,
            onBack = onBack,
            actions = {
                AppIconButton(onClick = onSourceSettingsClick) {
                    AppIcon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.action_rule_source_settings),
                    )
                }
                AppIconButton(onClick = onRefresh, enabled = refreshEnabled) {
                    AppRefreshIcon(
                        refreshing = refreshing,
                        contentDescription = stringResource(R.string.action_refresh),
                    )
                }
            },
            floatingActionButton = {
                AppFloatingActionButton(
                    onClick = onAddClick,
                    imageVector = Icons.Filled.Add,
                    contentDescription = fabContentDescription,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(bottom = 56.dp),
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
        ScrollToTopFAB(
            listState = listState,
            extraBottomPadding = 96.dp,
        )
    }
}


@MagiskMultiPreview
@Composable
private fun SmsCodeRuleListScreenMiuixPreview() {
    SmsCodeRuleListScreenMiuix(
        title = "SMS code rules",
        onBack = {},
        onSourceSettingsClick = {},
        onRefresh = {},
        refreshEnabled = true,
        onAddClick = {},
        fabContentDescription = "Add rule",
        listState = rememberLazyListState(),
        body = { MiuixText("Rule body") },
    )
}

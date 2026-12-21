package io.github.magisk317.relay.ui.record

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.R as UiKitR
import io.github.magisk317.uikit.scroll.ScrollChromeState
import io.github.magisk317.uikit.surface.AppIcon
import io.github.magisk317.uikit.surface.AppIconButton
import io.github.magisk317.uikit.surface.AppTopBar
import io.github.magisk317.uikit.surface.DoubleTapToTopOverlay
import io.github.magisk317.uikit.surface.GlassAnchorMenuButton
import io.github.magisk317.uikit.surface.GlassAnchorMenuPopup
import io.github.magisk317.uikit.surface.ScrollToTopFAB
import io.github.magisk317.uikit.surface.chromeSurfaceColor
import io.github.magisk317.uikit.surface.pageSurfaceColor
import io.github.magisk317.uikit.surface.rememberGlassAnchorMenuState
import io.github.magisk317.uikit.surface.rememberUiKitGlassTopBar
import io.github.magisk317.uikit.surface.uiKitSurfaceGlassSample
import io.github.magisk317.uikit.theme.LocalUiKitSurfaceBlur
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import androidx.compose.foundation.lazy.rememberLazyListState
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import io.github.magisk317.uikit.preview.MagiskMultiPreview

/**
 * Miuix chrome for [CodeRecordScreen]: collapsing miuix top bar floating over
 * the pull-to-refresh record list, with the record tab strip pinned below the
 * bar. The measured chrome height is fed back as the list's top padding so
 * content never hides under the overlay header. When the theme backdrop is
 * active the bar frosts over the recorded list (same glass model as
 * OverviewScreenMiuix / XSC CodeRecordScreenMiuix).
 * Quick return-to-top: double-tap the bar title strip or use the FAB that
 * appears once the bar has collapsed. The settings trigger becomes an
 * anchored glass popup when [settingsMenu] is provided (reference XSC
 * contract), otherwise it stays a plain icon opening the host sheet.
 */
@Composable
internal fun CodeRecordScreenMiuix(
    title: String,
    isSelectionMode: Boolean,
    onBack: (() -> Unit)?,
    onExitSelectionMode: () -> Unit,
    onSelectAllVisible: () -> Unit,
    onDeleteSelected: () -> Unit,
    onOpenSettings: () -> Unit,
    settingsMenu: (@Composable (dismiss: () -> Unit) -> Unit)? = null,
    tabRow: @Composable () -> Unit,
    scrollChromeState: ScrollChromeState?,
    listState: LazyListState,
    bottomContentPadding: Dp,
    body: @Composable (PaddingValues, Modifier) -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val topGlass = rememberUiKitGlassTopBar()
    val glassOn = LocalUiKitSurfaceBlur.current.usesBackdrop
    val scrollScope = rememberCoroutineScope()
    val density = LocalDensity.current
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    val headerOffset = with(density) {
        (scrollChromeState?.animatedHeaderOffsetY ?: 0f).coerceAtMost(0f).toDp()
    }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val defaultTopPadding = statusBarTop + 120.dp
    val measuredTopHeight = if (topBarHeightPx > 0) {
        with(density) { topBarHeightPx.toDp() }
    } else {
        defaultTopPadding
    }
    val topPadding = (measuredTopHeight + headerOffset).coerceAtLeast(0.dp)
    val navigationBarPadding = WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val bottomPadding = maxOf(bottomContentPadding, navigationBarPadding)
    val menuState = rememberGlassAnchorMenuState()
    val menuIcon: @Composable () -> Unit = {
        AppIcon(
            imageVector = Icons.Default.Settings,
            contentDescription = stringResource(UiKitR.string.pref_code_records_title),
        )
    }

    // Paint the page with the same surface as the chrome. Without it the window backdrop
    // (#242424 in dark) shows through: it appears as a seam between the title bar and the tab
    // strip (both painted with the black Miuix surface) and it matches the `surfaceContainer`
    // record cards, so the cards could not be told apart from the page. Black page + grey cards
    // is how MiuixScaffold pages such as MiPush look.
    Box(modifier = Modifier.fillMaxSize().background(pageSurfaceColor())) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (glassOn) topGlass.contentRecorder() else Modifier)
                // The layer records only this subtree; the page fill has to sit
                // inside the recording or the anchored popup frosts an empty
                // sample (the MiuixListScaffold rule, same as XSC's record chrome).
                .then(if (glassOn) Modifier.background(pageSurfaceColor()) else Modifier),
        ) {
            body(
                PaddingValues(top = topPadding, bottom = bottomPadding),
                Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .offset(y = headerOffset)
                .onSizeChanged {
                    topBarHeightPx = it.height
                    scrollChromeState?.headerHeightPx = it.height.toFloat()
                },
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                AppTopBar(
                    modifier = Modifier.uiKitSurfaceGlassSample(topGlass),
                    title = title,
                    navigationIcon = {
                        if (isSelectionMode) {
                            AppIconButton(onClick = onExitSelectionMode) {
                                AppIcon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.action_back),
                                )
                            }
                        } else if (onBack != null) {
                            AppIconButton(onClick = onBack) {
                                AppIcon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.action_back),
                                )
                            }
                        }
                    },
                    actions = {
                        if (isSelectionMode) {
                            AppIconButton(onClick = onSelectAllVisible) {
                                AppIcon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = stringResource(R.string.action_select_all),
                                )
                            }
                            AppIconButton(onClick = onDeleteSelected) {
                                AppIcon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.action_delete),
                                )
                            }
                        } else if (settingsMenu != null) {
                            GlassAnchorMenuButton(state = menuState) {
                                AppIcon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = stringResource(
                                        UiKitR.string.pref_code_records_title,
                                    ),
                                )
                            }
                        } else {
                            AppIconButton(onClick = onOpenSettings) {
                                AppIcon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = stringResource(
                                        UiKitR.string.pref_code_records_title,
                                    ),
                                )
                            }
                        }
                    },
                    miuixScrollBehavior = scrollBehavior,
                    windowInsets = WindowInsets.statusBars,
                    // The bar paints its own surface instead of the surrounding Column:
                    // the Column is measured taller than the bar (the 64dp double-tap
                    // hotspot plus the tab strip below it inflate the height that feeds
                    // the list's top padding), so a Column-wide background would extend
                    // past the bar and leave the first record flush against the title.
                    // Painting only the bar keeps the same safe distance the app-list
                    // page gets from its overlay header.
                    containerColor = if (glassOn) Color.Transparent else chromeSurfaceColor(),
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
            }
            tabRow()
        }
        ScrollToTopFAB(
            listState = listState,
            visible = scrollChromeState?.isChromeVisible != true,
            extraBottomPadding = bottomPadding,
        )
        // miuix contract: the anchored panel composes in the page's root Box,
        // the same BoxScope that hosts the top-bar trigger button.
        if (settingsMenu != null) {
            GlassAnchorMenuPopup(
                state = menuState,
                icon = menuIcon,
                menu = settingsMenu,
                backdrop = topGlass.backdrop.takeIf { glassOn },
            )
        }
    }
}


@MagiskMultiPreview
@Composable
private fun CodeRecordScreenMiuixPreview() {
    CodeRecordScreenMiuix(
        title = "Code record",
        isSelectionMode = false,
        onBack = null,
        onExitSelectionMode = {},
        onSelectAllVisible = {},
        onDeleteSelected = {},
        onOpenSettings = {},
        tabRow = {},
        scrollChromeState = null,
        listState = rememberLazyListState(),
        bottomContentPadding = 0.dp,
        body = { _, _ -> MiuixText("Record body") },
    )
}

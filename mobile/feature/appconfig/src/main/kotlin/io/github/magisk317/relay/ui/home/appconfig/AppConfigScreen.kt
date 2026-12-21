@file:Suppress("LocalContextGetResourceValueCall")

package io.github.magisk317.relay.ui.home.appconfig

import io.github.magisk317.uikit.common.showLatestSnackbar
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import io.github.magisk317.uikit.common.AppSnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.forward.engine.model.AppInfoData
import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.relay.ui.common.AppIconBitmapImage
import io.github.magisk317.uikit.foundation.LoadingIndicatorTokens
import io.github.magisk317.uikit.foundation.PolygonMorphLoadingIndicator
import io.github.magisk317.uikit.foundation.SessionLoadingRegistry
import io.github.magisk317.uikit.foundation.rememberMinDurationLoading
import io.github.magisk317.uikit.scroll.ReportLazyListScrollToChrome
import io.github.magisk317.uikit.scroll.ScrollChromeState
import io.github.magisk317.uikit.surface.WorkspaceEmptyState
import io.github.magisk317.uikit.surface.WorkspaceListDivider
import io.github.magisk317.uikit.surface.WorkspaceListItem
import io.github.magisk317.uikit.surface.rememberSearchOverlayState
import io.github.magisk317.uikit.surface.WorkspaceTrailingIcon
import io.github.magisk317.uikit.preference.ActionSwitchItem
import io.github.magisk317.uikit.preference.AppDropdownMenu
import io.github.magisk317.uikit.preference.AppArrowItem
import io.github.magisk317.uikit.surface.AppAlertDialog
import io.github.magisk317.uikit.surface.AppBottomSheet
import io.github.magisk317.uikit.surface.AppPrimaryButton
import io.github.magisk317.uikit.surface.AppPullToRefresh
import io.github.magisk317.uikit.surface.AppSecondaryButton
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.compose.viewmodel.koinViewModel
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.theme.AppColorRole
import io.github.magisk317.uikit.theme.appColor
import androidx.compose.material.icons.filled.Settings
import io.github.magisk317.uikit.surface.AppConfigScreenMaterial
import io.github.magisk317.uikit.surface.AppConfigScreenMiuix
import top.yukonga.miuix.kmp.glass.GlassPopupItem

private const val APP_LIST_PREFETCH_DISTANCE = 12
private const val BENCHMARK_APPS_LIST = "xinyi_benchmark_apps_list"
private val APP_CONFIG_ICON_SIZE = 40.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppConfigScreen(
    onBack: (() -> Unit)? = null,
    onAppClick: ((AppInfoData) -> Unit)? = null,
    refreshTrigger: Int = 0,
    viewModel: AppConfigViewModel = koinViewModel(),
    scrollChromeState: ScrollChromeState? = null,
    isActive: Boolean = true,
    bottomContentPadding: Dp = 0.dp,
    benchmarkTagsEnabled: Boolean = true,
) {
    val workPolicy = appConfigPageWorkPolicy(isActive)
    val retainedUiStateFlow = remember(viewModel, isActive) {
        retainedAppConfigUiStateFlow(
            policy = appConfigPageWorkPolicy(isActive),
            uiState = viewModel.uiState,
        )
    }
    val uiState by retainedUiStateFlow.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value,
    )
    val apps = uiState.apps
    val isLoading = uiState.isLoading
    val hasMoreApps = uiState.hasMoreApps
    val hideSystemApps = uiState.hideSystemApps
    val currentSortOption = uiState.sortOption
    val appNotifyBindingCount = uiState.appNotifyBindingCount
    val appIcons = uiState.appIcons
    val context = LocalContext.current
    val density = LocalDensity.current
    val targetIconPx = remember(density) {
        with(density) { APP_CONFIG_ICON_SIZE.roundToPx() }
    }
    val shouldShowInitialLoading = remember { SessionLoadingRegistry.shouldShowInitial("app_config") }
    val snackbarHostState = remember { AppSnackbarHostState() }

    var initialLoadingStarted by remember { mutableStateOf(false) }
    var manualRefreshing by remember { mutableStateOf(false) }
    var manualRefreshStartedAt by remember { mutableLongStateOf(0L) }
    var manualRefreshRequest by remember { mutableIntStateOf(0) }
    var handledManualRefreshRequest by remember { mutableIntStateOf(0) }
    // A trigger is an edge, not durable screen state. A newly created secondary screen starts at
    // the current counter so it does not replay a top-level reselect that happened in the past.
    var handledRefreshTrigger by rememberSaveable { mutableIntStateOf(refreshTrigger) }
    var showUsagePermissionDialog by remember { mutableStateOf(false) }
    val searchState = rememberSearchOverlayState(
        onSearchChange = { viewModel.doFilter(it) },
    )
    var showSettingsMenu by remember { mutableStateOf(false) }
    // Sort options offered in the settings surfaces: the Miuix anchored popup lists them as
    // selectable items (reference XSC/MiPush), the Expressive sheet keeps the dropdown. The same
    // three choices the radio row used to expose (PACKAGE stays internal), in the same order.
    val sortOptions = listOf(
        AppConfigViewModel.SortOption.LABEL,
        AppConfigViewModel.SortOption.SELECTION,
        AppConfigViewModel.SortOption.USAGE,
    )
    val sortOptionLabels = listOf(
        stringResource(R.string.action_sort_by_label),
        stringResource(R.string.action_sort_by_selection),
        stringResource(R.string.action_sort_by_usage),
    )
    var sortMenuExpanded by remember { mutableStateOf(false) }

    BackHandler(enabled = searchState.expanded) { searchState.close() }
    LaunchedEffect(isActive) { if (!isActive) searchState.close() }

    val showLoading = rememberMinDurationLoading(
        actualLoading = isActive && isLoading && shouldShowInitialLoading,
        minDurationMillis = LoadingIndicatorTokens.MIN_VISIBLE_DURATION_MILLIS,
    )

    LaunchedEffect(isActive, isLoading, shouldShowInitialLoading, initialLoadingStarted) {
        if (!isActive) return@LaunchedEffect
        if (!shouldShowInitialLoading) return@LaunchedEffect
        if (isLoading) {
            initialLoadingStarted = true
        } else if (initialLoadingStarted) {
            SessionLoadingRegistry.markShown("app_config")
        }
    }

    LaunchedEffect(isActive, isLoading, manualRefreshing) {
        if (!isActive) {
            manualRefreshing = false
            manualRefreshStartedAt = 0L
            return@LaunchedEffect
        }
        if (manualRefreshing && !isLoading) {
            val elapsed = if (manualRefreshStartedAt > 0L) {
                SystemClock.elapsedRealtime() - manualRefreshStartedAt
            } else {
                LoadingIndicatorTokens.MIN_VISIBLE_DURATION_MILLIS
            }
            val remaining = (LoadingIndicatorTokens.MIN_VISIBLE_DURATION_MILLIS - elapsed).coerceAtLeast(0L)
            if (remaining > 0L) delay(remaining)
            manualRefreshing = false
            manualRefreshStartedAt = 0L
        }
    }

    LaunchedEffect(isActive, refreshTrigger, manualRefreshRequest) {
        if (!workPolicy.refreshData) return@LaunchedEffect

        val refreshTriggered = refreshTrigger > 0 && refreshTrigger != handledRefreshTrigger
        val manualRefreshTriggered = manualRefreshRequest != handledManualRefreshRequest
        if (refreshTriggered) {
            handledRefreshTrigger = refreshTrigger
        }
        if (manualRefreshTriggered) {
            handledManualRefreshRequest = manualRefreshRequest
        }
        val forceRefresh = refreshTriggered || manualRefreshTriggered
        if (forceRefresh) {
            manualRefreshStartedAt = SystemClock.elapsedRealtime()
            manualRefreshing = true
        }
        viewModel.refreshData(force = forceRefresh)
    }

    LaunchedEffect(isActive, apps, targetIconPx) {
        if (!workPolicy.preloadIcons) return@LaunchedEffect
        viewModel.preloadAppIcons(
            packageNames = apps.map { it.packageName },
            sizePx = targetIconPx,
        )
    }

    LaunchedEffect(isActive, viewModel) {
        if (!workPolicy.collectEvents) return@LaunchedEffect
        viewModel.events.collect { event ->
            when (event) {
                is AppConfigViewModel.AppConfigEvent.Error -> {
                    snackbarHostState.showLatestSnackbar(event.throwable.message ?: context.getString(R.string.save_failed))
                }

                is AppConfigViewModel.AppConfigEvent.ShowUsageStatsPermission -> {
                    showUsagePermissionDialog = true
                }
            }
        }
    }

    val listState = rememberLazyListState()
    ReportLazyListScrollToChrome(listState, scrollChromeState)
    io.github.magisk317.uikit.surface.ScrollToTopEffect(listState, refreshTrigger)
    val isMiuix = currentUiKitStyle() == UiKitStyle.Miuix
    val navigationBarPadding = WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val effectiveBottomPadding = maxOf(bottomContentPadding, navigationBarPadding)

    LaunchedEffect(isActive, listState, apps.size, hasMoreApps, manualRefreshing, showLoading) {
        if (!workPolicy.paginate) return@LaunchedEffect
        if (manualRefreshing || showLoading) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastVisibleIndex ->
                if (!hasMoreApps || apps.isEmpty()) return@collect
                if (lastVisibleIndex >= apps.lastIndex - APP_LIST_PREFETCH_DISTANCE) {
                    viewModel.loadMoreApps()
                }
            }
    }

    val appConfigBody: @Composable (PaddingValues, Modifier) -> Unit = { listPadding, scrollModifier ->
        val overlayTopPadding = listPadding.calculateTopPadding()
        AppPullToRefresh(
            isRefreshing = manualRefreshing,
            onRefresh = {
                if (workPolicy.refreshData) {
                    manualRefreshRequest++
                }
            },
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = overlayTopPadding),
        ) {
            if (showLoading && !manualRefreshing) {
                Box(modifier = Modifier.fillMaxSize()) {
                    PolygonMorphLoadingIndicator(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = overlayTopPadding + LoadingIndicatorTokens.OverlayTopSpacing),
                    )
                }
            } else if (apps.isEmpty()) {
                WorkspaceEmptyState(
                    title = stringResource(R.string.list_empty_prompt),
                    summary = "",
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (benchmarkTagsEnabled) {
                                Modifier.testTag(BENCHMARK_APPS_LIST)
                            } else {
                                Modifier
                            },
                        )
                        .then(scrollModifier),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(if (isMiuix) 12.dp else 0.dp),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = overlayTopPadding,
                        bottom = listPadding.calculateBottomPadding(),
                    ),
                ) {
                    items(
                        items = apps,
                        key = { app -> app.packageName },
                    ) { app ->
                        AppConfigItem(
                            app = app,
                            appBoundSenderCount = appNotifyBindingCount[app.packageName] ?: 0,
                            appIcon = appIcons[app.packageName],
                            onClick = { onAppClick?.invoke(app) },
                        )
                        // Miuix rows are gapped cards (MiPush/XSC rhythm); dividers belong to the
                        // Expressive full-bleed rows only.
                        if (!isMiuix) {
                            WorkspaceListDivider()
                        }
                    }
                }
            }
        }
    }

    // No explicit background: the theme's own backdrop shows through, matching XSC/MiPush
    // (a hard-coded M3 background token would fight the miuix colour scheme).
    Box(
        modifier = Modifier
            .fillMaxSize(),
    ) {
        when (currentUiKitStyle()) {
            UiKitStyle.Miuix -> AppConfigScreenMiuix(
                title = stringResource(R.string.app_config_settings),
                searchPlaceholder = stringResource(R.string.action_search),
                backContentDescription = stringResource(R.string.action_back),
                onBack = onBack,
                onOpenSettings = { showSettingsMenu = true },
                settingsMenu = { dismiss ->
                    sortOptions.forEachIndexed { index, option ->
                        GlassPopupItem(
                            text = sortOptionLabels[index],
                            selected = currentSortOption == option,
                            onClick = {
                                viewModel.setSortOption(option)
                                dismiss()
                            },
                        )
                    }
                    GlassPopupItem(
                        text = stringResource(R.string.action_hide_system_apps),
                        selected = hideSystemApps,
                        onClick = {
                            viewModel.setHideSystemApps(!hideSystemApps)
                            dismiss()
                        },
                    )
                },
                actionIcon = Icons.Default.Settings,
                scrollChromeState = scrollChromeState,
                searchState = searchState,
                listState = listState,
                bottomPadding = effectiveBottomPadding,
                actionsAfterSearch = true,
                body = appConfigBody,
            )

            UiKitStyle.Expressive -> AppConfigScreenMaterial(
                title = stringResource(R.string.app_config_settings),
                searchPlaceholder = stringResource(R.string.action_search),
                backContentDescription = stringResource(R.string.action_back),
                onBack = onBack,
                onOpenSettings = { showSettingsMenu = true },
                actionIcon = Icons.Default.Settings,
                scrollChromeState = scrollChromeState,
                searchState = searchState,
                listState = listState,
                bottomPadding = effectiveBottomPadding,
                actionsAfterSearch = true,
                body = appConfigBody,
            )
        }

        AppBottomSheet(
            show = showSettingsMenu,
            onDismissRequest = { showSettingsMenu = false },
        ) {
            AppArrowItem(
                title = stringResource(R.string.app_config_sort_mode),
                summary = sortOptionLabels[
                    sortOptions.indexOf(currentSortOption).coerceAtLeast(0),
                ],
            ) {
                sortMenuExpanded = true
            }
            AppDropdownMenu(
                expanded = sortMenuExpanded,
                onDismissRequest = { sortMenuExpanded = false },
                title = stringResource(R.string.app_config_sort_mode),
                options = sortOptionLabels,
                selectedIndex = sortOptions.indexOf(currentSortOption).coerceAtLeast(0),
                onSelectionChange = { index ->
                    viewModel.setSortOption(sortOptions[index])
                    sortMenuExpanded = false
                },
            )
            ActionSwitchItem(
                title = stringResource(R.string.action_hide_system_apps),
                summary = "",
                checked = hideSystemApps,
                onClick = {
                    viewModel.setHideSystemApps(!hideSystemApps)
                    showSettingsMenu = false
                },
                onCheckedChange = {
                    viewModel.setHideSystemApps(it)
                },
            )
        }

        io.github.magisk317.uikit.common.AppSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .padding(bottom = effectiveBottomPadding),
        )
    }

    if (showUsagePermissionDialog) {
        UsageStatsPermissionDialog(
            packageName = context.packageName,
            onGrant = { viewModel.grantUsageStatsPermission(it) },
            onDismiss = { showUsagePermissionDialog = false },
        )
    }
}

@Composable
fun AppConfigItem(
    app: AppInfoData,
    appBoundSenderCount: Int,
    appIcon: Bitmap?,
    onClick: () -> Unit,
) {
    val isDark = androidx.compose.foundation.isSystemInDarkTheme()
    val bgColor = when {
        app.blocked && app.sourceMode == AppSourceMode.ENABLED -> {
            val base = appColor(AppColorRole.SecondaryContainer)
            if (isDark) base.copy(alpha = 0.25f) else base.copy(alpha = 0.4f)
        }

        app.blocked -> {
            val base = appColor(AppColorRole.ErrorContainer)
            if (isDark) base.copy(alpha = 0.25f) else base.copy(alpha = 0.4f)
        }

        app.sourceMode == AppSourceMode.ENABLED -> {
            val base = appColor(AppColorRole.PrimaryContainer)
            if (isDark) base.copy(alpha = 0.25f) else base.copy(alpha = 0.4f)
        }

        else -> Color.Transparent
    }

    WorkspaceListItem(
        containerColor = bgColor,
        onClick = onClick,
        leadingContent = {
            AppIconBitmapImage(
                bitmap = appIcon,
                size = APP_CONFIG_ICON_SIZE,
                contentDescription = null,
            )
        },
        trailingContent = {
            WorkspaceTrailingIcon(imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight)
        },
    ) {
        AppText(
            text = app.label ?: app.packageName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Bold,
        )
        AppText(
            text = app.packageName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            role = AppTextRole.BodySmall,
        )
        AppText(
            text = stringResource(
                R.string.app_notify_summary_line,
                if (app.blocked) {
                    stringResource(R.string.app_input_status_on)
                } else {
                    stringResource(R.string.app_input_status_off)
                },
                stringResource(app.sourceMode.labelRes()),
                if (appBoundSenderCount <= 0) {
                    stringResource(R.string.app_notify_channel_global_summary_short)
                } else {
                    stringResource(R.string.app_notify_channel_bound_count_short, appBoundSenderCount)
                },
            ),
            role = AppTextRole.BodySmall,
            color = appColor(AppColorRole.OnSurfaceVariant),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

package io.github.magisk317.relay.ui.home.overview

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.surface.DoubleTapToTopOverlay
import io.github.magisk317.uikit.surface.OverviewAppInfoCard
import io.github.magisk317.uikit.surface.OverviewDeviceInfoCard
import io.github.magisk317.uikit.surface.OverviewLinksCard
import io.github.magisk317.uikit.surface.PageScaffoldExpressive
import io.github.magisk317.uikit.theme.spacing
import io.github.magisk317.uikit.update.AppUpdateController
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * Expressive/Material implementation of the Overview page: the XSC/MiPush
 * `OverviewScreenMaterial` composition through the kit
 * [PageScaffoldExpressive] collapsing page contract — status card, the kit
 * app-info card with framework rows, the device card and the links card.
 * Quick return-to-top: double-tap the bar title strip.
 */
@Composable
internal fun OverviewScreenMaterial(
    runtime: OverviewRuntimeUiState,
    actions: OverviewActions,
    scrollState: ScrollState,
    bottomContentPadding: Dp,
) {
    val scrollScope = rememberCoroutineScope()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navigationBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val effectiveBottomPadding = maxOf(bottomContentPadding, navigationBarPadding)

    val updateController = koinInject<AppUpdateController>()
    val hasUpdate by updateController.hasUpdate.collectAsState()

    val frameworkInfo = frameworkInfoRows(runtime.statusCard)

    Box(modifier = Modifier.fillMaxSize()) {
        PageScaffoldExpressive(
            title = stringResource(id = R.string.app_name),
        ) { listPadding, scrollModifier ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .then(scrollModifier)
                    .padding(
                        PaddingValues(
                            start = MaterialTheme.spacing.medium,
                            end = MaterialTheme.spacing.medium,
                            top = listPadding.calculateTopPadding() + MaterialTheme.spacing.medium,
                            bottom = effectiveBottomPadding + 80.dp,
                        ),
                    ),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
            ) {
                StatusCard(
                    statusCard = runtime.statusCard,
                    diagnostics = runtime.statusDiagnostics,
                )

                OverviewAppInfoCard(
                    appVersionName = runtime.appVersionName,
                    commitInfo = runtime.commitInfo,
                    frameworkType = frameworkInfo.first,
                    frameworkVersion = frameworkInfo.second,
                    interactive = true,
                    hasUpdateBadge = hasUpdate,
                    onVersionClick = { updateController.check(userInitiated = true) },
                    onRootHint = if (runtime.hasRootAccess) null else actions.onRootHintClick,
                )

                OverviewDeviceInfoCard()

                OverviewLinksCard(
                    onJoinTelegram = actions.onJoinTelegram,
                    onJoinQqChannel = actions.onJoinQqChannel,
                    onSourceCode = actions.onSourceCode,
                    onDonate = actions.onDonate,
                )
            }
        }
        // Transparent double-tap hotspot over the top bar title strip. This
        // page's bar has no navigation icon or actions, so the strip spans the
        // full bar width; single taps fall through to the bar underneath.
        DoubleTapToTopOverlay(
            onDoubleTap = {
                scrollScope.launch { scrollState.animateScrollTo(0) }
            },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = statusBarTop, end = 16.dp)
                .fillMaxWidth()
                .height(64.dp),
        )
    }
}

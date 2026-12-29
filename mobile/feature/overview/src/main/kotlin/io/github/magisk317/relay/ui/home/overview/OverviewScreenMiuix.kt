package io.github.magisk317.relay.ui.home.overview

import android.os.Build
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.R as UiKitR
import io.github.magisk317.uikit.platform.deviceModelName
import io.github.magisk317.uikit.platform.resolveAndroidDeviceDisplayName
import io.github.magisk317.uikit.surface.MiuixActionRow
import io.github.magisk317.uikit.surface.OverviewInfoItem
import io.github.magisk317.uikit.surface.PageScaffoldMiuix
import io.github.magisk317.uikit.surface.overviewIcon
import io.github.magisk317.uikit.update.AppUpdateController
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Card as AppCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Messages
import top.yukonga.miuix.kmp.icon.symbol.MyDevice
import top.yukonga.miuix.kmp.icon.symbol.Processor
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.icon.symbol.Tags

/**
 * Miuix implementation of the Overview page, line-for-line the XSC/MiPush
 * composition (kit [PageScaffoldMiuix] chrome, glass top bar over the
 * recording page surface): status card, one info card carrying version info,
 * commit info, device model and the merged Android version (API) row, and one
 * links card of [MiuixActionRow]s. Quick return-to-top: a double-tap on the
 * body (rows keep their own taps).
 */
@Composable
internal fun OverviewScreenMiuix(
    runtime: OverviewRuntimeUiState,
    actions: OverviewActions,
    scrollState: ScrollState,
    bottomContentPadding: Dp,
) {
    val scrollScope = rememberCoroutineScope()
    val navigationBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val effectiveBottomPadding = maxOf(bottomContentPadding, navigationBarPadding)
    val unknown = stringResource(id = R.string.unknown)

    val updateController = koinInject<AppUpdateController>()
    val hasUpdate by updateController.hasUpdate.collectAsState()

    PageScaffoldMiuix(
        title = stringResource(id = R.string.app_name),
    ) { listPadding, scrollModifier ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .then(scrollModifier)
                // Double-tap anywhere that is not itself interactive returns
                // to top; taps on rows are handled by the rows' own
                // clickables and never reach this detector as completed taps.
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { scrollScope.launch { scrollState.animateScrollTo(0) } },
                    )
                }
                .padding(
                    PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = listPadding.calculateTopPadding() + 12.dp,
                        bottom = effectiveBottomPadding + 80.dp,
                    ),
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusCard(
                statusCard = runtime.statusCard,
                diagnostics = runtime.statusDiagnostics,
            )

            // MiPush-parity single info card: version info, commit info,
            // device model and the merged Android version (API) row.
            AppCard(modifier = Modifier.fillMaxWidth()) {
                OverviewInfoItem(
                    icon = MiuixIcons.Symbol.Tags.overviewIcon(),
                    label = stringResource(R.string.overview_version_info),
                    value = runtime.appVersionName.ifBlank { unknown },
                    hasBadge = hasUpdate,
                    onClick = { updateController.check(userInitiated = true) },
                )
                OverviewInfoItem(
                    icon = MiuixIcons.Symbol.Info.overviewIcon(),
                    label = stringResource(UiKitR.string.uikit_commit_info),
                    value = runtime.commitInfo.ifBlank { unknown },
                )
                OverviewInfoItem(
                    icon = MiuixIcons.Symbol.MyDevice.overviewIcon(),
                    label = stringResource(R.string.overview_device_model),
                    value = deviceModelName(Build.MANUFACTURER, resolveAndroidDeviceDisplayName()),
                )
                OverviewInfoItem(
                    icon = MiuixIcons.Symbol.Processor.overviewIcon(),
                    label = stringResource(UiKitR.string.uikit_android_version),
                    value = stringResource(
                        R.string.overview_android_version_api,
                        Build.VERSION.RELEASE,
                        Build.VERSION.SDK_INT,
                    ),
                )
            }

            AppCard(modifier = Modifier.fillMaxWidth()) {
                MiuixActionRow(
                    icon = MiuixIcons.Symbol.Send,
                    label = UiKitR.string.uikit_pref_join_telegram_group_title,
                    summary = UiKitR.string.uikit_pref_join_telegram_group_summary,
                    onClick = actions.onJoinTelegram,
                )
                MiuixActionRow(
                    icon = MiuixIcons.Symbol.Messages,
                    label = UiKitR.string.uikit_pref_join_qq_channel_title,
                    summary = UiKitR.string.uikit_pref_join_qq_channel_summary,
                    onClick = actions.onJoinQqChannel,
                )
                MiuixActionRow(
                    icon = MiuixIcons.Symbol.Link,
                    label = UiKitR.string.uikit_pref_source_code_title,
                    summary = UiKitR.string.uikit_pref_source_code_summary,
                    onClick = actions.onSourceCode,
                )
                MiuixActionRow(
                    icon = MiuixIcons.Symbol.Favorites,
                    label = UiKitR.string.uikit_pref_donate_by_alipay_title,
                    summary = UiKitR.string.uikit_dialog_donate_summary,
                    onClick = actions.onDonate,
                )
            }
        }
    }
}

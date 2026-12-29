package io.github.magisk317.relay.ui.home.overview

import io.github.magisk317.relay.mobilefeature.overview.BuildConfig
import android.widget.Toast
import io.github.magisk317.uikit.surface.DonateDialog
import io.github.magisk317.uikit.surface.QRCodeDialog
import io.github.magisk317.uikit.surface.startAlipayPlatformDonate
import io.github.magisk317.uikit.surface.saveImageToGalleryAsync
import io.github.magisk317.uikit.R as UiKitR

import io.github.magisk317.uikit.common.showLatestSnackbar

import androidx.activity.compose.LocalActivity
import io.github.magisk317.uikit.foundation.LocalSnackbarHostState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.magisk317.relay.contract.constant.RelayAppConst as Const
import io.github.magisk317.smscode.runtime.common.utils.BrowserUtils
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.relay.billing.BillingProvider
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Handlers for the fixed overview composition, mirroring the XSC/MiPush
 * `OverviewActions`: diagnostics navigation, link rows and the donate flow.
 * The per-track pages inject the kit `AppUpdateController` themselves for the
 * version-check row.
 */
internal class OverviewActions(
    val onOpenDiagnostics: (() -> Unit)?,
    val onRootHintClick: () -> Unit,
    val onJoinTelegram: () -> Unit,
    val onJoinQqChannel: () -> Unit,
    val onSourceCode: () -> Unit,
    val onDonate: () -> Unit,
)

/**
 * Overview page: the fixed fleet-parity composition shared with XposedSmsCode
 * and MiPush — status card, single info card and links card, identical on both
 * chrome tracks. Like the reference projects the page owns no card editor: the
 * card set and order are not user-configurable. Quick return-to-top (FAB and
 * double-tap) lives inside each track's page.
 */
@Composable
fun OverviewScreen(
    isActive: Boolean = true,
    bottomContentPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onOpenDiagnostics: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val viewModel: OverviewViewModel = koinViewModel()
    val billingProvider: BillingProvider = koinInject()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current
    fun showMessage(message: String) {
        coroutineScope.launch { snackbarHostState.showLatestSnackbar(message) }
    }
    var showDonateDialog by remember { mutableStateOf(false) }
    var showQRCodeDialog by remember { mutableStateOf<Pair<Int, String>?>(null) }

    DisposableEffect(viewModel, isActive) {
        viewModel.setPageActive(isActive)
        onDispose {
            if (isActive) viewModel.setPageActive(false)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(
        lifecycleOwner,
        isActive,
    ) {
        if (!isActive) {
            viewModel.invalidateRuntimeRefresh()
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.observeRuntimeSnapshot(context)
        }
    }

    val overviewUiState by viewModel.uiState.collectAsStateWithLifecycle()

    fun openLink(url: String) {
        BrowserUtils.openWebPage(
            context,
            url,
            R.string.browser_install_or_enable_prompt,
        )?.let { message ->
            coroutineScope.launch { snackbarHostState.showLatestSnackbar(message) }
        }
    }

    val actions = OverviewActions(
        onOpenDiagnostics = onOpenDiagnostics,
        onRootHintClick = {
            coroutineScope.launch {
                snackbarHostState.showLatestSnackbar(context.getString(R.string.root_permission_hint))
            }
        },
        onJoinTelegram = { openLink(Const.TELEGRAM_GROUP_URL) },
        onJoinQqChannel = { openLink(Const.QQ_CHANNEL_URL) },
        onSourceCode = { openLink(Const.PROJECT_SOURCE_CODE_URL) },
        onDonate = { showDonateDialog = true },
    )

    val scrollState = rememberScrollState()
    when (currentUiKitStyle()) {
        UiKitStyle.Miuix -> OverviewScreenMiuix(
            runtime = overviewUiState.runtimeSnapshot,
            actions = actions,
            scrollState = scrollState,
            bottomContentPadding = bottomContentPadding,
        )

        UiKitStyle.Expressive -> OverviewScreenMaterial(
            runtime = overviewUiState.runtimeSnapshot,
            actions = actions,
            scrollState = scrollState,
            bottomContentPadding = bottomContentPadding,
        )
    }

    if (showDonateDialog) {
        DonateDialog(
            onDismiss = { showDonateDialog = false },
            onAlipay = {
                showDonateDialog = false
                Toast.makeText(
                    context,
                    UiKitR.string.alipay_platform_opening,
                    Toast.LENGTH_SHORT,
                ).show()
                coroutineScope.launch {
                    val error = startAlipayPlatformDonate(context)
                    if (error != null) {
                        Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                        showQRCodeDialog = Pair(UiKitR.drawable.alipay, "alipay")
                    }
                }
            },
            onWechat = {
                showDonateDialog = false
                showQRCodeDialog = Pair(UiKitR.drawable.wx, "wechat")
            },
            showPlayDonations = BuildConfig.HAS_BILLING,
            onDonate099 = { activity?.let { billingProvider.launchDonation(it, "donate_099") } },
            onDonate200 = { activity?.let { billingProvider.launchDonation(it, "donate_200") } },
            onDonate999 = { activity?.let { billingProvider.launchDonation(it, "donate_999") } },
            onDonate1999 = { activity?.let { billingProvider.launchDonation(it, "donate_1999") } },
        )
    }

    showQRCodeDialog?.let { pair ->
        QRCodeDialog(
            resId = pair.first,
            type = pair.second,
            onDismiss = { showQRCodeDialog = null },
            onSave = {
                coroutineScope.launch {
                    saveImageToGalleryAsync(context, pair.first, "${pair.second}_qrcode")
                        .forEach(::showMessage)
                }
            },
        )
    }
}

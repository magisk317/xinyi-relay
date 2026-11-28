@file:Suppress("LocalContextGetResourceValueCall")

package io.github.magisk317.relay.ui.home.appconfig

import io.github.magisk317.uikit.common.showLatestSnackbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import io.github.magisk317.uikit.common.AppSnackbarHostState
import io.github.magisk317.uikit.preference.AppSwitch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle
import io.github.magisk317.forward.engine.model.ReadRecordData
import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.relay.ui.common.SegmentedOption
import io.github.magisk317.relay.ui.common.SingleChoiceSegmentedSelector
import org.koin.compose.viewmodel.koinViewModel
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.launch
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.surface.AppCard
import io.github.magisk317.uikit.surface.AppHorizontalDivider
import io.github.magisk317.uikit.surface.AppTextButton
import io.github.magisk317.uikit.theme.AppColorRole
import io.github.magisk317.uikit.theme.appColor

@Composable
fun AppConfigDetailScreen(
    packageName: String,
    onBack: () -> Unit,
    onConfigureNotifyChannels: () -> Unit,
    onConfigureForwardFilters: () -> Unit,
    viewModel: AppConfigViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val app = uiState.apps.firstOrNull { it.packageName == packageName } ?: viewModel.getAppByPackageName(packageName)
    val appLogs by remember(packageName) { viewModel.appNotifyLogsFlow(packageName) }

        .collectAsStateWithLifecycle(initialValue = emptyList())
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { AppSnackbarHostState() }

    val appConfigDetailBody: @Composable (PaddingValues) -> Unit = { listPadding ->
if (app == null) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(listPadding)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppText(text = stringResource(R.string.app_config_detail_not_found))
    }
} else {

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(listPadding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppCard(
            color = appColor(AppColorRole.SurfaceContainer),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ConfigToggleRow(
                    title = stringResource(R.string.label_blocked),
                    checked = app.blocked,
                    onCheckedChange = {
                        viewModel.setBlocked(app.packageName, it)
                        scope.launch {
                            snackbarHostState.showLatestSnackbar(context.getString(R.string.pref_sync_snackbar))
                        }
                    },
                )
                AppHorizontalDivider()
                AppSourceModeRow(
                    sourceMode = app.sourceMode,
                    onSourceModeChange = { mode ->
                        viewModel.setSourceMode(app.packageName, mode)
                        scope.launch {
                            snackbarHostState.showLatestSnackbar(context.getString(R.string.pref_sync_snackbar))
                        }
                    },
                )
                AppHorizontalDivider()
                androidx.compose.material3.ListItem(
                    supportingContent = {
                        val count = viewModel.getAppNotifyBindingCount(app.packageName)
                        AppText(
                            text = if (count <= 0) {
                                stringResource(R.string.app_notify_channel_global_summary)
                            } else {
                                stringResource(R.string.app_notify_channel_bound_count, count)
                            },
                        )
                    },
                    trailingContent = {
                        AppTextButton(text = stringResource(R.string.item_config), onClick = onConfigureNotifyChannels)
                    },
                ) {
                    AppText(text = stringResource(R.string.app_notify_channel_config_title))
                }
                AppHorizontalDivider()
                androidx.compose.material3.ListItem(
                    supportingContent = {
                        AppText(text = stringResource(R.string.app_detail_forward_filter_summary))
                    },
                    trailingContent = {
                        AppTextButton(text = stringResource(R.string.item_config), onClick = onConfigureForwardFilters)
                    },
                ) {
                    AppText(text = stringResource(R.string.app_detail_forward_filter_title))
                }
            }
        }

        AppRecentLogCard(logs = appLogs)
    }
    }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (currentUiKitStyle()) {
            UiKitStyle.Miuix -> AppConfigDetailScreenMiuix(
                title = app?.label ?: packageName,
                onBack = onBack,
                body = appConfigDetailBody,
            )

            UiKitStyle.Expressive -> AppConfigDetailScreenMaterial(
                title = app?.label ?: packageName,
                onBack = onBack,
                body = appConfigDetailBody,
            )
        }

        io.github.magisk317.uikit.common.AppSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .navigationBarsPadding(),
        )
    }
}

@Composable
private fun AppSourceModeRow(
    sourceMode: AppSourceMode,
    onSourceModeChange: (AppSourceMode) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppText(text = stringResource(R.string.app_source_mode_title))
        AppText(
            text = stringResource(R.string.app_source_mode_summary),
            role = AppTextRole.BodySmall,
            color = appColor(AppColorRole.OnSurfaceVariant),
        )
        SingleChoiceSegmentedSelector(
            options = AppSourceMode.entries.map { mode ->
                SegmentedOption(
                    value = mode,
                    label = stringResource(mode.labelRes()),
                )
            },
            selected = sourceMode,
            onSelect = onSourceModeChange,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AppRecentLogCard(logs: List<ReadRecordData>) {
    val dateFormat = remember { SimpleDateFormat("yyyy.MM.dd HH:mm:ss", Locale.getDefault()) }
    AppCard(
        color = appColor(AppColorRole.SurfaceContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppText(
                text = stringResource(R.string.app_detail_recent_logs_title),
                role = AppTextRole.Subtitle,
                fontWeight = FontWeight.SemiBold,
            )
            if (logs.isEmpty()) {
                AppText(
                    text = stringResource(R.string.app_detail_recent_logs_empty),
                    role = AppTextRole.BodySmall,
                    color = appColor(AppColorRole.OnSurfaceVariant),
                )
                return@Column
            }

            logs.forEachIndexed { index, log ->
                val forwardMessage = log.forwardMessage.orEmpty()
                val statusText = when (log.forwardStatus) {
                    ReadRecordData.FORWARD_STATUS_SUCCESS -> stringResource(R.string.forward_status_success)
                    ReadRecordData.FORWARD_STATUS_FAILED -> stringResource(R.string.forward_status_failed)
                    ReadRecordData.FORWARD_STATUS_PARTIAL -> stringResource(R.string.app_detail_status_partial)
                    ReadRecordData.FORWARD_STATUS_BLOCKED -> stringResource(R.string.forward_status_none)
                    else -> stringResource(R.string.forward_status_none)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AppText(
                        text = stringResource(R.string.app_detail_recent_logs_time, dateFormat.format(java.util.Date(log.date))),
                        role = AppTextRole.Footnote,
                        color = appColor(AppColorRole.OnSurfaceVariant),
                    )
                    AppText(
                        text = stringResource(R.string.app_detail_recent_logs_content, log.body.orEmpty()),
                        role = AppTextRole.BodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AppText(
                        text = stringResource(R.string.app_detail_recent_logs_status, statusText, log.forwardTarget ?: "-"),
                        role = AppTextRole.BodySmall,
                    )
                    if (forwardMessage.isNotBlank()) {
                        AppText(
                            text = stringResource(R.string.app_detail_recent_logs_result, forwardMessage),
                            role = AppTextRole.Footnote,
                            color = appColor(AppColorRole.OnSurfaceVariant),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (index != logs.lastIndex) {
                    AppHorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun ConfigToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    androidx.compose.material3.ListItem(
        trailingContent = {
            AppSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        },
    ) {
        AppText(text = title)
    }
}

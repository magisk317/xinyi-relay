package io.github.magisk317.relay.ui.home.relayconfig

import io.github.magisk317.uikit.preference.SectionCard
import io.github.magisk317.relay.ui.common.StateSwitchItem
import io.github.magisk317.uikit.preference.AppArrowItem
import io.github.magisk317.uikit.preference.TextInputDialog
import io.github.magisk317.uikit.common.showLatestSnackbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import io.github.magisk317.uikit.common.AppSnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.contract.constant.RelayAppConst as Const
import io.github.magisk317.relay.contract.constant.RelayPrefConst as PrefConst
import io.github.magisk317.relay.contract.repository.SettingsPreferencesRepository
import io.github.magisk317.relay.contract.settings.RelaySettingsSnapshot
import io.github.magisk317.relay.contract.settings.RelaySettingsUpdate
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.HandlingMode
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.relay.contract.settings.GeneralSettingsSnapshot
import io.github.magisk317.relay.contract.settings.GeneralSettingsUpdate
import io.github.magisk317.uikit.R as UiKitR
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.currentUiKitStyle
import io.github.magisk317.relay.ui.common.filterNonNegativeIntegerInput
import io.github.magisk317.relay.ui.common.parseIntInRangeInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.compose.koinInject

private const val BENCHMARK_RELAY_SENDERS = "xinyi_benchmark_relay_senders"

@Composable
fun RelayConfigScreen(
    onBack: () -> Unit,
    onOpenSenders: () -> Unit,
    onOpenAppRouting: () -> Unit,
    onOpenFilters: () -> Unit,
    onOpenRecords: () -> Unit,
    onOpenIntercept: () -> Unit,
    onOpenRemoteAgent: () -> Unit,
    onOpenPluginCenter: () -> Unit,
) {
    val repository: SettingsPreferencesRepository = koinInject()
    val scope = rememberCoroutineScope()
    val savedSnackbarText = stringResource(id = R.string.pref_sync_snackbar)
    val saveFailedText = stringResource(id = R.string.save_failed)
    val snackbarHostState = remember { AppSnackbarHostState() }
    val controlPlaneUpdateMutex = remember { Mutex() }

    val notifySaved: () -> Unit = {
        scope.launch {
            snackbarHostState.showLatestSnackbar(savedSnackbarText)
        }
    }
    var relay by remember { mutableStateOf<RelaySettingsSnapshot?>(null) }
    var controlPlane by remember { mutableStateOf<ControlPlaneConfigSnapshot?>(null) }
    var general by remember { mutableStateOf<GeneralSettingsSnapshot?>(null) }
    var showDedupWindowDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        relay = repository.getRelaySettings()
        controlPlane = repository.getControlPlaneConfig()
        general = repository.getGeneralSettings()
    }

    val relayConfigBody: @Composable (PaddingValues) -> Unit = { padding ->
    val current = relay
    val currentControlPlane = controlPlane
    val currentGeneral = general
    if (current != null && currentControlPlane != null && currentGeneral != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Const.SPACING_SMALL.dp),
        ) {
            Spacer(modifier = Modifier.height(Const.PADDING_SMALL.dp))
            // The hook-wide module switch lives here now: the settings home is entries only,
            // and this is the page whose behaviour the switch actually gates.
            StateSwitchItem(
                title = stringResource(id = UiKitR.string.pref_enable_title),
                summary = stringResource(id = UiKitR.string.pref_enable_summary),
                checked = currentGeneral.moduleEnabled,
                modifier = Modifier.padding(horizontal = Const.PADDING_SMALL.dp),
            ) { enabled ->
                scope.launch {
                    general = repository.updateGeneralSettings(GeneralSettingsUpdate(moduleEnabled = enabled))
                    notifySaved()
                }
            }
            StateSwitchItem(
                title = stringResource(id = R.string.pref_relay_features_title),
                summary = stringResource(id = R.string.pref_relay_features_summary),
                checked = current.relayFeaturesEnabled,
                modifier = Modifier.padding(horizontal = Const.PADDING_SMALL.dp),
            ) { enabled ->
                scope.launch {
                    relay = repository.updateRelaySettings(
                        RelaySettingsUpdate(relayFeaturesEnabled = enabled),
                    )
                    notifySaved()
                }
            }
            SectionCard(
                title = stringResource(R.string.control_plane_handling_title),
                summary = stringResource(R.string.control_plane_handling_summary),
            ) {
                controlPlaneCategories.forEach { category ->
                    ControlPlaneModeRow(
                        category = category,
                        mode = currentControlPlane.modeFor(category),
                        onModeChange = { mode ->
                            scope.launch {
                                try {
                                    controlPlaneUpdateMutex.withLock {
                                        val latest = repository.getControlPlaneConfig()
                                        controlPlane = repository.updateControlPlaneConfig(
                                            latest.withCategoryMode(category, mode),
                                        )
                                    }
                                    snackbarHostState.showLatestSnackbar(savedSnackbarText)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    snackbarHostState.showLatestSnackbar(saveFailedText)
                                }
                            }
                        },
                    )
                }
            }
            SectionCard {
                StateSwitchItem(
                    title = stringResource(id = R.string.pref_forward_content_mask_title),
                    summary = stringResource(id = R.string.pref_forward_content_mask_summary),
                    checked = current.forwardContentMaskEnabled,
                ) { enabled ->
                    scope.launch {
                        relay = repository.updateRelaySettings(RelaySettingsUpdate(forwardContentMaskEnabled = enabled))
                        notifySaved()
                    }
                }
                AppArrowItem(
                    title = stringResource(id = R.string.tab_senders),
                    summary = stringResource(id = R.string.pref_enable_forward_summary),
                    modifier = Modifier.testTag(BENCHMARK_RELAY_SENDERS),
                ) { onOpenSenders() }
                AppArrowItem(
                    title = stringResource(id = R.string.title_notification_rules),
                    summary = stringResource(id = R.string.subtitle_notification_rules),
                ) { onOpenAppRouting() }
                AppArrowItem(
                    title = stringResource(id = R.string.forward_filter_global_title),
                    summary = stringResource(id = R.string.forward_filter_global_summary),
                ) { onOpenFilters() }
                AppArrowItem(
                    title = stringResource(id = R.string.pref_relay_records_title),
                    summary = stringResource(id = R.string.pref_relay_records_summary),
                ) { onOpenRecords() }
                AppArrowItem(
                    title = stringResource(id = R.string.advanced_filter_title),
                    summary = stringResource(id = R.string.advanced_filter_summary),
                ) { onOpenIntercept() }
                AppArrowItem(
                    title = stringResource(id = R.string.pref_remote_agent_title),
                    summary = stringResource(id = R.string.pref_remote_agent_summary),
                ) { onOpenRemoteAgent() }
                AppArrowItem(
                    title = stringResource(id = R.string.plugin_center_title),
                    summary = stringResource(id = R.string.plugin_center_summary),
                ) { onOpenPluginCenter() }
                AppArrowItem(
                    title = stringResource(id = R.string.pref_sms_forward_dedup_window_title),
                    summary = stringResource(
                        id = R.string.pref_sms_forward_dedup_window_summary,
                        current.smsForwardDedupWindowSec,
                    ),
                ) { showDedupWindowDialog = true }
            }
        }
    }
    }

    when (currentUiKitStyle()) {
        UiKitStyle.Miuix -> RelayConfigScreenMiuix(
            title = stringResource(R.string.pref_relay_config_title),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = relayConfigBody,
        )

        UiKitStyle.Expressive -> RelayConfigScreenMaterial(
            title = stringResource(R.string.pref_relay_config_title),
            onBack = onBack,
            snackbarHostState = snackbarHostState,
            body = relayConfigBody,
        )
    }

    val current = relay
    if (showDedupWindowDialog && current != null) {
        val rangeError = stringResource(
            id = R.string.pref_sms_forward_dedup_window_error,
            PrefConst.SMS_FORWARD_DEDUP_WINDOW_SEC_MIN,
            PrefConst.SMS_FORWARD_DEDUP_WINDOW_SEC_MAX,
        )
        TextInputDialog(
            title = stringResource(id = R.string.pref_sms_forward_dedup_window_title),
            initialValue = current.smsForwardDedupWindowSec.toString(),
            selectAllOnOpen = true,
            onDismiss = { showDedupWindowDialog = false },
            supportingText = stringResource(id = R.string.pref_sms_forward_dedup_window_hint),
            validator = {
                if (parseIntInRangeInput(
                    it,
                    PrefConst.SMS_FORWARD_DEDUP_WINDOW_SEC_MIN..PrefConst.SMS_FORWARD_DEDUP_WINDOW_SEC_MAX,
                ) != null) {
                    null
                } else {
                    rangeError
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            inputFilter = ::filterNonNegativeIntegerInput,
        ) { updated ->
            showDedupWindowDialog = false
            scope.launch {
                relay = repository.updateRelaySettings(
                    RelaySettingsUpdate(
                        smsForwardDedupWindowSec = parseIntInRangeInput(
                            updated,
                            PrefConst.SMS_FORWARD_DEDUP_WINDOW_SEC_MIN..PrefConst.SMS_FORWARD_DEDUP_WINDOW_SEC_MAX,
                        ) ?: PrefConst.SMS_FORWARD_DEDUP_WINDOW_SEC_DEFAULT,
                    ),
                )
                notifySaved()
            }
        }
    }
}

@Composable
private fun ControlPlaneModeRow(
    category: ControlPlaneCategory,
    mode: HandlingMode,
    onModeChange: (HandlingMode) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        androidx.compose.material3.Text(text = stringResource(category.titleRes))
        io.github.magisk317.relay.ui.common.SingleChoiceSegmentedSelector(
            options = HandlingMode.entries.map { handlingMode ->
                io.github.magisk317.relay.ui.common.SegmentedOption(
                    value = handlingMode,
                    label = stringResource(handlingMode.labelRes()),
                )
            },
            selected = mode,
            onSelect = onModeChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

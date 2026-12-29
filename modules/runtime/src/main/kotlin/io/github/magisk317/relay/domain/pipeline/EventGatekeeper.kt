package io.github.magisk317.relay.domain.pipeline

import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.EventOrigin
import io.github.magisk317.forward.contract.constant.MessageType
import io.github.magisk317.forward.db.ForwardDatabase
import io.github.magisk317.forward.engine.event.RelayEvent
import io.github.magisk317.relay.android.diagnostics.ForwardFlowLog
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigMigrator
import io.github.magisk317.relay.contract.settings.HandlingMode
import io.github.magisk317.relay.contract.repository.SettingsPreferencesRepository
import io.github.magisk317.relay.platform.ipc.ForwardDatabaseBootstrapper
import io.github.magisk317.xposed.logging.MagiskOtel
import io.github.magisk317.xposed.logging.XLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GateDecision(
    val allowed: Boolean,
    val reason: String,
    val dispatchAllowed: Boolean = allowed,
    val settingPath: String = "",
)

class EventGatekeeper(
    private val db: ForwardDatabase,
    private val settingsRepository: SettingsPreferencesRepository,
) {
    suspend fun check(event: RelayEvent, traceId: String): GateDecision {
        ForwardDatabaseBootstrapper.awaitReady()
        val config = settingsRepository.getControlPlaneConfig()
        val appInfo = if (ControlPlanePolicyEvaluator.requiresAppSource(event, config)) {
            runCatching {
                withContext(Dispatchers.IO) { db.forwardAppInfoDao().byPackage(event.packageName.trim()) }
            }.getOrElse { error ->
                ForwardFlowLog.e(traceId, "Control plane app source query failed", error)
                XLog.e(message = "Control plane app source query failed", error)
                null
            }
        } else {
            null
        }
        val sourceMode = appInfo?.sourceMode?.let { raw ->
            runCatching { AppSourceMode.valueOf(raw) }.getOrDefault(AppSourceMode.UNCONFIGURED)
        } ?: AppSourceMode.UNCONFIGURED
        val effectiveModes = ControlPlaneConfigMigrator.effectiveModes(config)
        val configuredCategoryMode = when (event.messageType) {
            MessageType.SMS_CODE -> config.categories.smsCode
            MessageType.SMS_PLAIN -> config.categories.smsPlain
            MessageType.APP_NOTIFY -> config.categories.appNotify
            MessageType.CALL_NOTIFY -> if (event.isCallAlertStart()) config.categories.callStart else config.categories.callFinal
        }
        val effectiveCategoryMode = when (event.messageType) {
            MessageType.SMS_CODE -> effectiveModes.smsCode
            MessageType.SMS_PLAIN -> effectiveModes.smsPlain
            MessageType.APP_NOTIFY -> effectiveModes.appNotify
            MessageType.CALL_NOTIFY -> if (event.isCallAlertStart()) effectiveModes.callStart else effectiveModes.callFinal
        }
        val effective = ControlPlanePolicyEvaluator.evaluate(
            event = event,
            config = config,
            appSourceMode = sourceMode,
        )
        val decision = GateDecision(
            allowed = effective.allowed,
            reason = effective.reason,
            dispatchAllowed = effective.dispatchAllowed,
            settingPath = effective.settingPath,
        )
        val controlPlaneCause = when {
            !config.moduleEnabled -> "module_disabled"
            event.messageType == MessageType.SMS_CODE && !config.verificationFeaturesEnabled ->
                "verification_features_disabled"
            configuredCategoryMode == HandlingMode.OFF -> "category_mode_off"
            decision.reason == "external_delivery_disabled" -> "external_delivery_disabled"
            else -> decision.reason
        }
        MagiskOtel.event(
            name = "sms.pipeline",
            attributes = mapOf(
                "result" to if (decision.allowed && decision.dispatchAllowed) "ok" else "skip",
                "duration_ms" to "0",
                "process" to "app",
                "stage" to "gate",
                "reason" to decision.reason,
                "setting_path" to decision.settingPath,
                "msg_type" to event.messageType.name.lowercase(),
                "event_origin" to event.origin.name.lowercase(),
                "config_schema" to config.schemaVersion.toString(),
                "module_enabled" to config.moduleEnabled.toString(),
                "verification_features_enabled" to config.verificationFeaturesEnabled.toString(),
                "external_delivery_enabled" to config.externalDeliveryEnabled.toString(),
                "configured_category_mode" to configuredCategoryMode.name.lowercase(),
                "effective_category_mode" to effectiveCategoryMode.name.lowercase(),
                "control_plane_cause" to controlPlaneCause,
                "app_source_mode" to sourceMode.name.lowercase(),
                "event_id_present" to traceId.isNotBlank().toString(),
            ),
            statusOk = true,
        )
        val configDiagnostic =
            "cfg=${config.schemaVersion} module=${config.moduleEnabled} " +
                "verify=${config.verificationFeaturesEnabled} external=${config.externalDeliveryEnabled} " +
                "path=${decision.settingPath}"
        val modeDiagnostic =
            "mode=$configuredCategoryMode eff=$effectiveCategoryMode cause=$controlPlaneCause"
        if (!decision.allowed) {
            ForwardFlowLog.w(
                traceId,
                "Control plane blocked type=${event.messageType} reason=${decision.reason}",
            )
            ForwardFlowLog.w(traceId, configDiagnostic)
            ForwardFlowLog.w(traceId, modeDiagnostic)
            if (event.messageType == MessageType.APP_NOTIFY) {
                ForwardFlowLog.w(traceId, "app_source_mode=$sourceMode")
            }
        } else if (!decision.dispatchAllowed) {
            ForwardFlowLog.i(
                traceId,
                "Control plane local-only origin=${event.origin} type=${event.messageType} reason=${decision.reason}",
            )
            ForwardFlowLog.i(traceId, configDiagnostic)
            ForwardFlowLog.i(traceId, modeDiagnostic)
        }
        return decision
    }
}

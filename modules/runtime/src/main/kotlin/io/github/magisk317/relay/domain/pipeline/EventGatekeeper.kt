package io.github.magisk317.relay.domain.pipeline

import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.EventOrigin
import io.github.magisk317.forward.db.ForwardDatabase
import io.github.magisk317.forward.engine.event.RelayEvent
import io.github.magisk317.relay.android.data.datasource.PreferenceDataSource
import io.github.magisk317.relay.android.diagnostics.ForwardFlowLog
import io.github.magisk317.relay.contract.constant.RelayPrefConst as PrefConst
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
    private val preferenceDataSource: PreferenceDataSource,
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
        val authorizationAllowed = preferenceDataSource.getBoolean(
            PrefConst.KEY_MOBILE_ENTITLEMENT_AUTOMATION_ALLOWED,
            PrefConst.DEFAULT_MOBILE_ENTITLEMENT_AUTOMATION_ALLOWED,
        )
        val effective = ControlPlanePolicyEvaluator.evaluate(
            event = event,
            config = config,
            appSourceMode = sourceMode,
            deviceAuthorized = authorizationAllowed,
        )
        val decision = GateDecision(
            allowed = effective.allowed,
            reason = effective.reason,
            dispatchAllowed = effective.dispatchAllowed,
            settingPath = effective.settingPath,
        )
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
                "event_id_present" to traceId.isNotBlank().toString(),
            ),
            statusOk = true,
        )
        if (!decision.allowed) {
            ForwardFlowLog.w(traceId, "Control plane blocked origin=${event.origin} type=${event.messageType} reason=${decision.reason}")
        } else if (!decision.dispatchAllowed) {
            ForwardFlowLog.i(traceId, "Control plane local-only origin=${event.origin} type=${event.messageType} reason=${decision.reason}")
        }
        return decision
    }
}

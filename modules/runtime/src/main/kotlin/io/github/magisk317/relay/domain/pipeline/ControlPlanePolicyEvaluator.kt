package io.github.magisk317.relay.domain.pipeline

import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.EventOrigin
import io.github.magisk317.forward.contract.constant.MessageType
import io.github.magisk317.forward.engine.event.RelayEvent
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigMigrator
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.EffectiveControlPlaneModes
import io.github.magisk317.relay.contract.settings.HandlingMode

data class EffectiveDecision(
    val allowed: Boolean,
    val dispatchAllowed: Boolean,
    val reason: String,
    val settingPath: String,
) {
    companion object {
        fun allowLocal(reason: String = "local_only", settingPath: String = "categories"): EffectiveDecision =
            EffectiveDecision(allowed = true, dispatchAllowed = false, reason = reason, settingPath = settingPath)

        fun allowForward(): EffectiveDecision =
            EffectiveDecision(allowed = true, dispatchAllowed = true, reason = "allowed", settingPath = "")

        fun block(reason: String, settingPath: String): EffectiveDecision =
            EffectiveDecision(allowed = false, dispatchAllowed = false, reason = reason, settingPath = settingPath)
    }
}

object ControlPlanePolicyEvaluator {
    fun evaluate(
        event: RelayEvent,
        config: ControlPlaneConfigSnapshot,
        appSourceMode: AppSourceMode = AppSourceMode.UNCONFIGURED,
        deviceAuthorized: Boolean = true,
    ): EffectiveDecision {
        if (!config.moduleEnabled) return EffectiveDecision.block("module_disabled", "moduleEnabled")
        val mode = if (event.origin == EventOrigin.INTERNAL) {
            HandlingMode.FORWARD
        } else {
            categoryMode(ControlPlaneConfigMigrator.effectiveModes(config), event)
        }
        when (mode) {
            HandlingMode.OFF -> return EffectiveDecision.block("category_off", "categories")
            HandlingMode.LOCAL_ONLY -> return EffectiveDecision.allowLocal()
            HandlingMode.FORWARD -> Unit
        }
        if (!config.externalDeliveryEnabled) {
            return EffectiveDecision.allowLocal("external_delivery_disabled", "externalDeliveryEnabled")
        }
        if (!deviceAuthorized) {
            return EffectiveDecision.allowLocal("device_not_authorized", "deviceAuthorization")
        }
        if (event.origin == EventOrigin.EXTERNAL && event.messageType == MessageType.APP_NOTIFY) {
            when (appSourceMode) {
                AppSourceMode.UNCONFIGURED -> return EffectiveDecision.block("app_source_unconfigured", "sourceMode")
                AppSourceMode.DISABLED -> return EffectiveDecision.block("app_source_disabled", "sourceMode")
                AppSourceMode.ENABLED -> Unit
            }
        }
        return EffectiveDecision.allowForward()
    }

    fun requiresAppSource(event: RelayEvent, config: ControlPlaneConfigSnapshot): Boolean =
        event.origin == EventOrigin.EXTERNAL &&
            event.messageType == MessageType.APP_NOTIFY &&
            categoryMode(ControlPlaneConfigMigrator.effectiveModes(config), event) == HandlingMode.FORWARD &&
            config.externalDeliveryEnabled

    private fun categoryMode(modes: EffectiveControlPlaneModes, event: RelayEvent): HandlingMode = when (event.messageType) {
        MessageType.SMS_CODE -> modes.smsCode
        MessageType.SMS_PLAIN -> modes.smsPlain
        MessageType.APP_NOTIFY -> modes.appNotify
        MessageType.CALL_NOTIFY -> if (event.isCallAlertStart()) modes.callStart else modes.callFinal
    }
}

package io.github.magisk317.relay.contract.settings

import kotlinx.serialization.Serializable

@Serializable
enum class HandlingMode {
    OFF,
    LOCAL_ONLY,
    FORWARD,
}

@Serializable
data class CategoryHandlingModes(
    val smsCode: HandlingMode,
    val smsPlain: HandlingMode,
    val appNotify: HandlingMode,
    val callStart: HandlingMode,
    val callFinal: HandlingMode,
)

@Serializable
data class ControlPlaneConfigSnapshot(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val moduleEnabled: Boolean,
    val verificationFeaturesEnabled: Boolean,
    val externalDeliveryEnabled: Boolean,
    val categories: CategoryHandlingModes,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }
}

@Serializable
data class EffectiveControlPlaneModes(
    val smsCode: HandlingMode,
    val smsPlain: HandlingMode,
    val appNotify: HandlingMode,
    val callStart: HandlingMode,
    val callFinal: HandlingMode,
)

/** Converts the legacy independent processing and forwarding toggles into one non-contradictory mode. */
object ControlPlaneConfigMigrator {
    fun fromLegacy(
        moduleEnabled: Boolean,
        verificationFeaturesEnabled: Boolean,
        externalDeliveryEnabled: Boolean,
        messageGates: MessageTypeGateSnapshot,
        forwardGates: ForwardTypeGateSnapshot,
        callLocalEnabled: Boolean = false,
    ): ControlPlaneConfigSnapshot = ControlPlaneConfigSnapshot(
        moduleEnabled = moduleEnabled,
        verificationFeaturesEnabled = verificationFeaturesEnabled,
        externalDeliveryEnabled = externalDeliveryEnabled,
        categories = CategoryHandlingModes(
            smsCode = mapLegacyMode(messageGates.smsCodeEnabled, forwardGates.smsCodeEnabled),
            smsPlain = mapLegacyMode(messageGates.smsPlainEnabled, forwardGates.smsPlainEnabled),
            appNotify = mapLegacyMode(messageGates.appNotifyEnabled, forwardGates.appNotifyEnabled),
            callStart = mapLegacyCallStartMode(
                messageEnabled = messageGates.callNotifyEnabled,
                forwardEnabled = forwardGates.callNotifyEnabled,
                localEnabled = callLocalEnabled,
            ),
            callFinal = mapLegacyCallStartMode(
                messageEnabled = messageGates.callNotifyEnabled,
                forwardEnabled = forwardGates.callNotifyFinalEnabled,
                localEnabled = callLocalEnabled,
            ),
        ),
    )

    fun effectiveModes(config: ControlPlaneConfigSnapshot): EffectiveControlPlaneModes {
        fun effective(mode: HandlingMode, isSmsCode: Boolean = false): HandlingMode {
            if (!config.moduleEnabled || (isSmsCode && !config.verificationFeaturesEnabled)) {
                return HandlingMode.OFF
            }
            return if (!config.externalDeliveryEnabled && mode == HandlingMode.FORWARD) {
                HandlingMode.LOCAL_ONLY
            } else {
                mode
            }
        }

        return EffectiveControlPlaneModes(
            smsCode = effective(config.categories.smsCode, isSmsCode = true),
            smsPlain = effective(config.categories.smsPlain),
            appNotify = effective(config.categories.appNotify),
            callStart = effective(config.categories.callStart),
            callFinal = effective(config.categories.callFinal),
        )
    }

    private fun mapLegacyMode(messageEnabled: Boolean, forwardEnabled: Boolean): HandlingMode = when {
        !messageEnabled -> HandlingMode.OFF
        forwardEnabled -> HandlingMode.FORWARD
        else -> HandlingMode.LOCAL_ONLY
    }

    private fun mapLegacyCallStartMode(
        messageEnabled: Boolean,
        forwardEnabled: Boolean,
        localEnabled: Boolean,
    ): HandlingMode = when {
        messageEnabled && forwardEnabled -> HandlingMode.FORWARD
        messageEnabled || localEnabled -> HandlingMode.LOCAL_ONLY
        else -> HandlingMode.OFF
    }
}

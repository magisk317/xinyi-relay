package io.github.magisk317.relay.ui.home.relayconfig

import androidx.annotation.StringRes
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.HandlingMode
import io.github.magisk317.relay.mobile.core.R

internal enum class ControlPlaneCategory(@StringRes val titleRes: Int) {
    SMS_CODE(R.string.control_plane_category_sms_code),
    SMS_PLAIN(R.string.control_plane_category_sms_plain),
    APP_NOTIFY(R.string.control_plane_category_app_notify),
    CALL_START(R.string.control_plane_category_call_start),
    CALL_FINAL(R.string.control_plane_category_call_final),
}

internal fun ControlPlaneConfigSnapshot.modeFor(category: ControlPlaneCategory): HandlingMode =
    when (category) {
        ControlPlaneCategory.SMS_CODE -> categories.smsCode
        ControlPlaneCategory.SMS_PLAIN -> categories.smsPlain
        ControlPlaneCategory.APP_NOTIFY -> categories.appNotify
        ControlPlaneCategory.CALL_START -> categories.callStart
        ControlPlaneCategory.CALL_FINAL -> categories.callFinal
    }

internal fun ControlPlaneConfigSnapshot.withCategoryMode(
    category: ControlPlaneCategory,
    mode: HandlingMode,
): ControlPlaneConfigSnapshot = copy(
    categories = when (category) {
        ControlPlaneCategory.SMS_CODE -> categories.copy(smsCode = mode)
        ControlPlaneCategory.SMS_PLAIN -> categories.copy(smsPlain = mode)
        ControlPlaneCategory.APP_NOTIFY -> categories.copy(appNotify = mode)
        ControlPlaneCategory.CALL_START -> categories.copy(callStart = mode)
        ControlPlaneCategory.CALL_FINAL -> categories.copy(callFinal = mode)
    },
)

@StringRes
internal fun HandlingMode.labelRes(): Int = when (this) {
    HandlingMode.OFF -> R.string.handling_mode_off
    HandlingMode.LOCAL_ONLY -> R.string.handling_mode_local_only
    HandlingMode.FORWARD -> R.string.handling_mode_forward
}

internal val controlPlaneCategories: List<ControlPlaneCategory> = ControlPlaneCategory.entries

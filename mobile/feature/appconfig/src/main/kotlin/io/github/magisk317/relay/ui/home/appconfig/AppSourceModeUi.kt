package io.github.magisk317.relay.ui.home.appconfig

import androidx.annotation.StringRes
import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.relay.mobile.core.R

@StringRes
internal fun AppSourceMode.labelRes(): Int = when (this) {
    AppSourceMode.UNCONFIGURED -> R.string.app_source_mode_unconfigured
    AppSourceMode.ENABLED -> R.string.app_source_mode_enabled
    AppSourceMode.DISABLED -> R.string.app_source_mode_disabled
}

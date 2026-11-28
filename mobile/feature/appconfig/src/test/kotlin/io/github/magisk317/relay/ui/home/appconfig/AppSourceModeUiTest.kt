package io.github.magisk317.relay.ui.home.appconfig

import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.relay.mobile.core.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppSourceModeUiTest {

    @Test
    fun sourceModeLabels_coverEveryState() {
        assertEquals(
            listOf(
                R.string.app_source_mode_unconfigured,
                R.string.app_source_mode_enabled,
                R.string.app_source_mode_disabled,
            ),
            AppSourceMode.entries.map(AppSourceMode::labelRes),
        )
    }
}

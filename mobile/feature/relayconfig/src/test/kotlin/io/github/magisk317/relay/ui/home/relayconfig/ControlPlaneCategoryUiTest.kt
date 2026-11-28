package io.github.magisk317.relay.ui.home.relayconfig

import io.github.magisk317.relay.contract.settings.CategoryHandlingModes
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.HandlingMode
import io.github.magisk317.relay.mobile.core.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ControlPlaneCategoryUiTest {

    @Test
    fun categoryModeUpdate_changesOnlySelectedCategory() {
        val initial = ControlPlaneConfigSnapshot(
            moduleEnabled = true,
            verificationFeaturesEnabled = true,
            externalDeliveryEnabled = false,
            categories = CategoryHandlingModes(
                smsCode = HandlingMode.FORWARD,
                smsPlain = HandlingMode.OFF,
                appNotify = HandlingMode.LOCAL_ONLY,
                callStart = HandlingMode.OFF,
                callFinal = HandlingMode.FORWARD,
            ),
        )

        val updated = initial.withCategoryMode(ControlPlaneCategory.SMS_PLAIN, HandlingMode.LOCAL_ONLY)

        assertEquals(HandlingMode.LOCAL_ONLY, updated.modeFor(ControlPlaneCategory.SMS_PLAIN))
        assertEquals(initial.categories.copy(smsPlain = HandlingMode.LOCAL_ONLY), updated.categories)
        assertEquals(initial.moduleEnabled, updated.moduleEnabled)
        assertEquals(initial.verificationFeaturesEnabled, updated.verificationFeaturesEnabled)
        assertEquals(initial.externalDeliveryEnabled, updated.externalDeliveryEnabled)
    }

    @Test
    fun handlingModeLabels_coverEveryMode() {
        val labels = HandlingMode.entries.map(HandlingMode::labelRes)

        assertEquals(
            listOf(R.string.handling_mode_off, R.string.handling_mode_local_only, R.string.handling_mode_forward),
            labels,
        )
    }
}

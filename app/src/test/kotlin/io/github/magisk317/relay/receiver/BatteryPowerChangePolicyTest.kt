package io.github.magisk317.relay.receiver

import android.content.Intent
import android.os.Process
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BatteryPowerChangePolicyTest {
    @Test
    fun onlyPowerConnectAndDisconnectActionsMapToBooleanState() {
        assertEquals(1, BatteryPowerChangePolicy.pluggedValueForAction(Intent.ACTION_POWER_CONNECTED))
        assertEquals(0, BatteryPowerChangePolicy.pluggedValueForAction(Intent.ACTION_POWER_DISCONNECTED))
        assertEquals(null, BatteryPowerChangePolicy.pluggedValueForAction(Intent.ACTION_BATTERY_CHANGED))
    }

    @Test
    fun api34RequiresSystemOrigin() {
        assertTrue(BatteryPowerChangePolicy.isTrustedSender(sdkInt = 34, sentFromUid = Process.SYSTEM_UID))
        assertFalse(BatteryPowerChangePolicy.isTrustedSender(sdkInt = 34, sentFromUid = 10_001))
        assertFalse(BatteryPowerChangePolicy.isTrustedSender(sdkInt = 34, sentFromUid = -1, hasHookEvent = false))
        assertTrue(BatteryPowerChangePolicy.isTrustedSender(sdkInt = 34, sentFromUid = -1, hasHookEvent = true))
        assertFalse(BatteryPowerChangePolicy.isTrustedSender(sdkInt = 34, sentFromUid = 10_001, hasHookEvent = true))
    }

    @Test
    fun pre34ReliesOnProtectedManifestDelivery() {
        assertTrue(BatteryPowerChangePolicy.isTrustedSender(sdkInt = 33, sentFromUid = -1))
        assertTrue(BatteryPowerChangePolicy.isTrustedSender(sdkInt = 28, sentFromUid = 10_001))
    }
}

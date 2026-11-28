package io.github.magisk317.relay.xp.hook.battery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BatteryProbeDescriptorTest {
    @Test
    fun inventoryReportsFullMethodAndRelevantFieldTypes() {
        val inventory = describeBatteryServiceClass(Fixture::class.java)

        assertTrue(inventory.methodDescriptors.any { it == "${Fixture::class.java.name}.updateHealthInfo(java.lang.String):boolean" })
        assertTrue(inventory.fieldDescriptors.any { it == "${Fixture::class.java.name}.mHealthInfo:java.lang.String" })
        assertEquals("found", inventory.state)
        assertTrue(inventory.codeSource.isNotBlank())
    }

    @Test
    fun systemServerTargetRequiresSystemUidAndDomain() {
        assertTrue(
            RelayBatteryServiceProbeHook.isSystemServerProbeTarget(
                packageName = "android",
                processName = "system_server",
                uid = android.os.Process.SYSTEM_UID,
                domain = "u:r:system_server:s0",
            ),
        )
        assertFalse(
            RelayBatteryServiceProbeHook.isSystemServerProbeTarget(
                packageName = "system",
                processName = "system",
                uid = 10088,
                domain = "u:r:untrusted_app:s0",
            ),
        )
    }

    @Test
    fun systemServerTargetAcceptsProcfsNulTerminatedDomain() {
        assertTrue(
            RelayBatteryServiceProbeHook.isSystemServerProbeTarget(
                packageName = "android",
                processName = "android",
                uid = android.os.Process.SYSTEM_UID,
                domain = "u:r:system_server:s0\u0000",
            ),
        )
    }

    @Test
    fun candidateClassUsesBatteryServiceNestedRegistrarName() {
        assertTrue(
            RelayBatteryServiceProbeHook.BATTERY_CLASSES.contains(
                "com.android.server.BatteryService\$BatteryPropertiesRegistrar",
            ),
        )
        assertFalse(
            RelayBatteryServiceProbeHook.BATTERY_CLASSES.contains(
                "com.android.server.BatteryPropertiesRegistrar",
            ),
        )
    }

    class Fixture {
        @JvmField
        var mHealthInfo: String = ""

        @Suppress("unused")
        private fun updateHealthInfo(source: String): Boolean = source.isNotEmpty()
    }
}

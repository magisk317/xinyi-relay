package io.github.magisk317.relay.xp.hook.battery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.jvm.JvmName
import android.content.Intent

class BatteryServiceEventPolicyTest {
    @Test
    fun greezeBypassIsLimitedToXinyiPowerActions() {
        assertTrue(
            GreezeBatteryBypassPolicy.shouldBypass(
                Intent.ACTION_POWER_CONNECTED,
                "io.github.magisk317.xinyi.relay",
            ),
        )
        assertTrue(
            GreezeBatteryBypassPolicy.shouldBypass(
                Intent.ACTION_POWER_DISCONNECTED,
                "io.github.magisk317.xinyi.relay",
            ),
        )
        assertFalse(
            GreezeBatteryBypassPolicy.shouldBypass(
                Intent.ACTION_BATTERY_CHANGED,
                "io.github.magisk317.xinyi.relay",
            ),
        )
        assertFalse(
            GreezeBatteryBypassPolicy.shouldBypass(
                Intent.ACTION_POWER_CONNECTED,
                "com.tencent.mm",
            ),
        )
    }
    @Test
    fun greezeThawIsLimitedToSameXinyiPowerActions() {
        assertTrue(GreezeBatteryBypassPolicy.shouldThaw(Intent.ACTION_POWER_CONNECTED, "io.github.magisk317.xinyi.relay"))
        assertTrue(GreezeBatteryBypassPolicy.shouldThaw(Intent.ACTION_POWER_DISCONNECTED, "io.github.magisk317.xinyi.relay"))
        assertFalse(GreezeBatteryBypassPolicy.shouldThaw(Intent.ACTION_BATTERY_CHANGED, "io.github.magisk317.xinyi.relay"))
        assertFalse(GreezeBatteryBypassPolicy.shouldThaw(Intent.ACTION_POWER_CONNECTED, "com.tencent.mm"))
    }

    @Test
    fun selectsExactlyOneKnownBooleanVoidMethod() {
        val method = BatteryServiceEventPolicy.selectEventMethod(Fixture::class.java.declaredMethods)
        assertEquals("lambda\$setChargerAcOnline\$3", method?.name)
    }

    class ProcessValuesFixture {
        private fun processValuesLocked(forceUpdate: Boolean) {}
    }

    @Test
    fun selectsPuddingAndroid17Method() {
        val method = BatteryServiceEventPolicy.selectEventMethod(PuddingFixture::class.java.declaredMethods)
        assertEquals("lambda\$setChargerAcOnline\$4", method?.name)
    }

    @Test
    fun selectsProcessValuesLockedRuntimeMethod() {
        val methods = BatteryServiceEventPolicy.selectEventMethods(ProcessValuesFixture::class.java.declaredMethods)
        assertEquals(listOf("processValuesLocked"), methods.map { it.name })
    }

    @Test
    fun failsClosedWhenTwoKnownMethodsExist() {
        val methods = DualFixture::class.java.declaredMethods
        assertNull(BatteryServiceEventPolicy.selectEventMethod(methods))
    }

    @Test
    fun ignoresWrongSignatureAndUnknownNames() {
        val methods = WrongFixture::class.java.declaredMethods
        assertNull(BatteryServiceEventPolicy.selectEventMethod(methods))
    }

    @Test
    fun recognizesOnlyTransitionsAcrossPluggedBoundary() {
        assertFalse(BatteryServiceEventPolicy.isPlugEdge(null, 1))
        assertFalse(BatteryServiceEventPolicy.isPlugEdge(-1, 1))
        assertFalse(BatteryServiceEventPolicy.isPlugEdge(0, -1))
        assertFalse(BatteryServiceEventPolicy.isPlugEdge(0, 0))
        assertFalse(BatteryServiceEventPolicy.isPlugEdge(1, 2))
        assertTrue(BatteryServiceEventPolicy.isPlugEdge(0, 1))
        assertTrue(BatteryServiceEventPolicy.isPlugEdge(2, 0))
    }

    class Fixture {
        @JvmName("lambda\$setChargerAcOnline\$3")
        private fun edge(forceUpdate: Boolean) {}
    }

    class PuddingFixture {
        @JvmName("lambda\$setChargerAcOnline\$4")
        private fun edge(forceUpdate: Boolean) {}
    }

    class DualFixture {
        @JvmName("lambda\$setChargerAcOnline\$0")
        private fun first(forceUpdate: Boolean) {}
        @JvmName("m82lambda\$setChargerAcOnline\$1\$comandroidserverBatteryService")
        private fun second(forceUpdate: Boolean) {}
    }

    class WrongFixture {
        @JvmName("lambda\$setChargerAcOnline\$3")
        private fun wrong(forceUpdate: Int) {}
        private fun unknownBatteryMethod(forceUpdate: Boolean) {}
    }
}

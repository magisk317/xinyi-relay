package io.github.magisk317.relay.android.prefs

import android.content.Context
import android.os.SystemClock
import io.github.magisk317.forward.contract.constant.MessageType
import io.github.magisk317.relay.contract.prefs.PrefsSource
import io.github.magisk317.relay.contract.settings.CategoryHandlingModes
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.HandlingMode
import io.github.magisk317.smscode.runtime.contract.prefs.PrefRead
import io.mockk.mockk
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PrefsReaderRemotePreferencesTest {
    @org.junit.jupiter.api.BeforeEach
    fun setUpClock() {
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 1_000L
        PrefsReader.invalidateCache()
    }

    @org.junit.jupiter.api.AfterEach
    fun tearDownClock() {
        unmockkStatic(SystemClock::class)
    }

    @Test
    fun unavailableRemoteValueDoesNotReusePreviousResolvedValue() {
        val source = MutableSource()
        val context = mockk<Context>(relaxed = true)

        source.booleanRead = PrefRead.Hit(true, "remote_test")
        val first = PrefsReader.resolveBooleanWithSourcesForTest(context, "enabled", false, listOf(source))

        source.booleanRead = PrefRead.Unavailable
        val second = PrefsReader.resolveBooleanWithSourcesForTest(context, "enabled", false, listOf(source))

        assertTrue(first.value)
        assertFalse(second.value)
        assertEquals("default", second.source)
    }

    @Test
    fun missingAndExplicitValuesKeepTheirDistinctSourceSemantics() {
        val source = MutableSource()
        val context = mockk<Context>(relaxed = true)

        source.booleanRead = PrefRead.Miss
        val missingBoolean = PrefsReader.resolveBooleanWithSourcesForTest(context, "enabled", true, listOf(source))
        source.booleanRead = PrefRead.Hit(false, "remote_test")
        val explicitFalse = PrefsReader.resolveBooleanWithSourcesForTest(context, "enabled", true, listOf(source))

        source.stringRead = PrefRead.Miss
        val missingString = PrefsReader.resolveStringWithSourcesForTest(context, "label", "fallback", listOf(source))
        source.stringRead = PrefRead.Hit("", "remote_test")
        val explicitEmpty = PrefsReader.resolveStringWithSourcesForTest(context, "label", "fallback", listOf(source))

        assertEquals(true, missingBoolean.value)
        assertEquals("default", missingBoolean.source)
        assertFalse(explicitFalse.value)
        assertEquals("remote_test", explicitFalse.source)
        assertEquals("fallback", missingString.value)
        assertEquals("default", missingString.source)
        assertEquals("", explicitEmpty.value)
        assertEquals("remote_test", explicitEmpty.source)
    }

    @Test
    fun remoteHitRefreshesWhenTheProviderChanges() {
        val source = MutableSource()
        val context = mockk<Context>(relaxed = true)

        source.booleanRead = PrefRead.Hit(true, "remote_test")
        assertTrue(PrefsReader.resolveBooleanWithSourcesForTest(context, "changed", false, listOf(source)).value)

        source.booleanRead = PrefRead.Hit(false, "remote_test")
        assertFalse(PrefsReader.resolveBooleanWithSourcesForTest(context, "changed", false, listOf(source)).value)
    }

    @Test
    fun controlPlaneLocalOnlyRemainsEnabledAtTheHookIngressBoundary() {
        val config = controlPlane(
            smsCode = HandlingMode.LOCAL_ONLY,
            appNotify = HandlingMode.LOCAL_ONLY,
            callStart = HandlingMode.LOCAL_ONLY,
            callFinal = HandlingMode.OFF,
            smsPlain = HandlingMode.OFF,
            externalDeliveryEnabled = false,
        )

        assertTrue(PrefsReader.isMessageTypeEnabled(config, MessageType.SMS_CODE))
        assertTrue(PrefsReader.isMessageTypeEnabled(config, MessageType.APP_NOTIFY))
        assertTrue(PrefsReader.isMessageTypeEnabled(config, MessageType.CALL_NOTIFY))
        assertFalse(PrefsReader.isMessageTypeEnabled(config, MessageType.SMS_PLAIN))
    }

    @Test
    fun controlPlaneGlobalAndVerificationSwitchesDisableHookIngress() {
        val moduleDisabled = controlPlane(moduleEnabled = false)
        val verificationDisabled = controlPlane(verificationFeaturesEnabled = false)

        assertFalse(moduleDisabled.moduleEnabled)
        assertFalse(PrefsReader.isMessageTypeEnabled(moduleDisabled, MessageType.SMS_PLAIN))
        assertFalse(PrefsReader.isMessageTypeEnabled(verificationDisabled, MessageType.SMS_CODE))
        assertTrue(PrefsReader.isMessageTypeEnabled(verificationDisabled, MessageType.SMS_PLAIN))
    }

    @Test
    fun controlPlaneHookDecoderDistinguishesMissingValidAndCorruptValues() {
        val encoded = "{\"schemaVersion\":2,\"moduleEnabled\":true,\"verificationFeaturesEnabled\":true," +
            "\"externalDeliveryEnabled\":false,\"categories\":{\"smsCode\":\"LOCAL_ONLY\",\"smsPlain\":\"FORWARD\"," +
            "\"appNotify\":\"OFF\",\"callStart\":\"LOCAL_ONLY\",\"callFinal\":\"OFF\"}}"

        assertEquals(null, PrefsReader.decodeControlPlaneConfig(""))
        val decoded = PrefsReader.decodeControlPlaneConfig(encoded)?.getOrNull()
        assertEquals(HandlingMode.OFF, decoded?.categories?.appNotify)
        assertFalse(decoded?.externalDeliveryEnabled ?: true)
        assertTrue(PrefsReader.decodeControlPlaneConfig("{broken")?.isFailure == true)
    }

    private fun controlPlane(
        moduleEnabled: Boolean = true,
        verificationFeaturesEnabled: Boolean = true,
        externalDeliveryEnabled: Boolean = true,
        smsCode: HandlingMode = HandlingMode.FORWARD,
        smsPlain: HandlingMode = HandlingMode.FORWARD,
        appNotify: HandlingMode = HandlingMode.FORWARD,
        callStart: HandlingMode = HandlingMode.FORWARD,
        callFinal: HandlingMode = HandlingMode.FORWARD,
    ) = ControlPlaneConfigSnapshot(
        moduleEnabled = moduleEnabled,
        verificationFeaturesEnabled = verificationFeaturesEnabled,
        externalDeliveryEnabled = externalDeliveryEnabled,
        categories = CategoryHandlingModes(smsCode, smsPlain, appNotify, callStart, callFinal),
    )

    private class MutableSource : PrefsSource {
        override val sourceName: String = "remote_test"
        var booleanRead: PrefRead<Boolean> = PrefRead.Unavailable
        var stringRead: PrefRead<String> = PrefRead.Unavailable

        override fun readBoolean(key: String, defaultValue: Boolean): PrefRead<Boolean> = booleanRead

        override fun readString(key: String, defaultValue: String): PrefRead<String> = stringRead

        override fun readInt(key: String, defaultValue: Int): PrefRead<Int> = PrefRead.Unavailable
    }
}

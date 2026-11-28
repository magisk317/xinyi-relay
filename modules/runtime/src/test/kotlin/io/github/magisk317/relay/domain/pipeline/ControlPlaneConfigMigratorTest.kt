package io.github.magisk317.relay.domain.pipeline

import io.github.magisk317.relay.contract.settings.ControlPlaneConfigMigrator
import io.github.magisk317.relay.contract.settings.ForwardTypeGateSnapshot
import io.github.magisk317.relay.contract.settings.HandlingMode
import io.github.magisk317.relay.contract.settings.MessageTypeGateSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ControlPlaneConfigMigratorTest {

    @Test
    fun `legacy mode conversion keeps local-only and never forwards contradictory disabled categories`() {
        val migrated = ControlPlaneConfigMigrator.fromLegacy(
            moduleEnabled = true,
            verificationFeaturesEnabled = true,
            externalDeliveryEnabled = true,
            messageGates = MessageTypeGateSnapshot(
                smsCodeEnabled = false,
                smsPlainEnabled = true,
                appNotifyEnabled = true,
                callNotifyEnabled = true,
            ),
            forwardGates = ForwardTypeGateSnapshot(
                smsCodeEnabled = true,
                smsPlainEnabled = false,
                appNotifyEnabled = true,
                callNotifyEnabled = true,
                callNotifyFinalEnabled = false,
            ),
            callLocalEnabled = false,
        )

        assertEquals(HandlingMode.OFF, migrated.categories.smsCode)
        assertEquals(HandlingMode.LOCAL_ONLY, migrated.categories.smsPlain)
        assertEquals(HandlingMode.FORWARD, migrated.categories.appNotify)
        assertEquals(HandlingMode.FORWARD, migrated.categories.callStart)
        assertEquals(HandlingMode.LOCAL_ONLY, migrated.categories.callFinal)
    }

    @Test
    fun `legacy migration preserves global switches`() {
        val migrated = ControlPlaneConfigMigrator.fromLegacy(
            moduleEnabled = false,
            verificationFeaturesEnabled = false,
            externalDeliveryEnabled = true,
            messageGates = MessageTypeGateSnapshot(true, true, true, false),
            forwardGates = ForwardTypeGateSnapshot(true, true, true, false, false),
        )

        assertEquals(false, migrated.moduleEnabled)
        assertEquals(false, migrated.verificationFeaturesEnabled)
        assertEquals(true, migrated.externalDeliveryEnabled)
        assertEquals(2, migrated.schemaVersion)
    }

    @Test
    fun `legacy local call alert stays local-only when call forwarding was disabled`() {
        val migrated = ControlPlaneConfigMigrator.fromLegacy(
            moduleEnabled = true,
            verificationFeaturesEnabled = true,
            externalDeliveryEnabled = true,
            messageGates = MessageTypeGateSnapshot(true, true, true, false),
            forwardGates = ForwardTypeGateSnapshot(true, true, true, false, false),
            callLocalEnabled = true,
        )

        assertEquals(HandlingMode.LOCAL_ONLY, migrated.categories.callStart)
        assertEquals(HandlingMode.LOCAL_ONLY, migrated.categories.callFinal)
    }

    @Test
    fun `legacy call message gate off does not become forwarding when forward toggle remains on`() {
        val migrated = ControlPlaneConfigMigrator.fromLegacy(
            moduleEnabled = true,
            verificationFeaturesEnabled = true,
            externalDeliveryEnabled = true,
            messageGates = MessageTypeGateSnapshot(true, true, true, false),
            forwardGates = ForwardTypeGateSnapshot(true, true, true, true, true),
            callLocalEnabled = false,
        )

        assertEquals(HandlingMode.OFF, migrated.categories.callStart)
        assertEquals(HandlingMode.OFF, migrated.categories.callFinal)
    }
}

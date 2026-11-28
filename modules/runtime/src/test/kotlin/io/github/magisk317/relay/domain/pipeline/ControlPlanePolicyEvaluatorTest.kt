package io.github.magisk317.relay.domain.pipeline

import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.EventOrigin
import io.github.magisk317.forward.contract.constant.MessageType
import io.github.magisk317.forward.engine.event.RelayEvent
import io.github.magisk317.relay.contract.settings.CategoryHandlingModes
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.HandlingMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ControlPlanePolicyEvaluatorTest {

    @Test
    fun `local-only app notification does not require an app source configuration`() {
        val decision = ControlPlanePolicyEvaluator.evaluate(
            event = event(MessageType.APP_NOTIFY),
            config = config(appNotify = HandlingMode.LOCAL_ONLY),
            appSourceMode = AppSourceMode.UNCONFIGURED,
        )

        assertTrue(decision.allowed)
        assertFalse(decision.dispatchAllowed)
        assertEquals("local_only", decision.reason)
    }

    @Test
    fun `app notification source mode remains independent of auto-input interception`() {
        val decision = ControlPlanePolicyEvaluator.evaluate(
            event = event(MessageType.APP_NOTIFY),
            config = config(),
            appSourceMode = AppSourceMode.ENABLED,
        )

        assertTrue(decision.allowed)
        assertTrue(decision.dispatchAllowed)
        assertEquals("allowed", decision.reason)
    }

    @Test
    fun `internal event ignores category and source gates but respects external delivery`() {
        val decision = ControlPlanePolicyEvaluator.evaluate(
            event = event(MessageType.APP_NOTIFY, EventOrigin.INTERNAL),
            config = config(appNotify = HandlingMode.OFF),
            appSourceMode = AppSourceMode.UNCONFIGURED,
        )

        assertTrue(decision.allowed)
        assertTrue(decision.dispatchAllowed)
    }

    @Test
    fun `disabled module blocks local and external pipeline events`() {
        val decision = ControlPlanePolicyEvaluator.evaluate(
            event = event(MessageType.SMS_PLAIN),
            config = config(moduleEnabled = false),
        )

        assertFalse(decision.allowed)
        assertEquals("module_disabled", decision.reason)
    }

    private fun config(
        moduleEnabled: Boolean = true,
        externalDeliveryEnabled: Boolean = true,
        appNotify: HandlingMode = HandlingMode.FORWARD,
    ) = ControlPlaneConfigSnapshot(
        moduleEnabled = moduleEnabled,
        verificationFeaturesEnabled = true,
        externalDeliveryEnabled = externalDeliveryEnabled,
        categories = CategoryHandlingModes(
            smsCode = HandlingMode.FORWARD,
            smsPlain = HandlingMode.FORWARD,
            appNotify = appNotify,
            callStart = HandlingMode.FORWARD,
            callFinal = HandlingMode.FORWARD,
        ),
    )

    private fun event(
        messageType: MessageType,
        origin: EventOrigin = EventOrigin.EXTERNAL,
    ) = RelayEvent(
        messageType = messageType,
        sourceType = if (origin == EventOrigin.INTERNAL) "internal_reminder" else "test",
        sender = "sender",
        body = "body",
        timestamp = 1L,
        packageName = if (origin == EventOrigin.INTERNAL) "io.github.magisk317.relay" else "com.example.app",
        notifyChannelId = "main",
        companyOrAppName = "Example",
        smsCode = null,
        callType = 0,
        callStage = "",
        simSlot = -1,
        subId = 0,
        origin = origin,
    )
}

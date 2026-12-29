package io.github.magisk317.relay.xp.hook.mms

import android.content.Context
import io.github.magisk317.relay.testing.relaxedIntent
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MmsNotificationForwarderTest {

    @Test
    fun forward_skipsWithoutDispatchWhenModuleDisabled() {
        var dispatchCount = 0

        val dispatched = MmsNotificationForwarder.forward(
            pluginContext = mockk(relaxed = true),
            intent = relaxedIntent(),
            eventId = "mms_test",
            moduleEnabled = false,
            plainSmsEnabled = true,
            dispatch = { _, _ -> dispatchCount++; true },
        )

        assertFalse(dispatched)
        assertEquals(0, dispatchCount)
    }

    @Test
    fun forward_skipsWithoutDispatchWhenPlainSmsTypeDisabled() {
        var dispatchCount = 0

        val dispatched = MmsNotificationForwarder.forward(
            pluginContext = mockk(relaxed = true),
            intent = relaxedIntent(),
            eventId = "mms_test",
            moduleEnabled = true,
            plainSmsEnabled = false,
            dispatch = { _, _ -> dispatchCount++; true },
        )

        assertFalse(dispatched)
        assertEquals(0, dispatchCount)
    }

    @Test
    fun forward_dispatchesNotificationIntentOnce() {
        val pluginContext = mockk<Context>()
        val notificationIntent = relaxedIntent()
        var seenContext: Context? = null
        var sawSameIntent = false

        val dispatched = MmsNotificationForwarder.forward(
            pluginContext = pluginContext,
            intent = notificationIntent,
            eventId = "mms_test",
            moduleEnabled = true,
            plainSmsEnabled = true,
            dispatch = { context, intent ->
                seenContext = context
                sawSameIntent = intent === notificationIntent
                true
            },
        )

        assertTrue(dispatched)
        assertEquals(pluginContext, seenContext)
        assertTrue(sawSameIntent)
    }

    @Test
    fun forward_propagatesDispatchRejection() {
        val dispatched = MmsNotificationForwarder.forward(
            pluginContext = mockk(relaxed = true),
            intent = relaxedIntent(),
            eventId = "mms_test",
            moduleEnabled = true,
            plainSmsEnabled = true,
            dispatch = { _, _ -> false },
        )

        assertFalse(dispatched)
    }
}

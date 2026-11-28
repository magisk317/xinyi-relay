package io.github.magisk317.relay.ui.sender

import io.github.magisk317.forward.engine.sender.SenderType
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SenderUiPolicyTest {

    @Test
    fun qqBot_is_hidden_from_add_picker() {
        assertFalse(isSenderTypeVisibleInPicker(SenderType.QQ_BOT))
        assertTrue(isSenderTypeVisibleInPicker(SenderType.WEBHOOK))
    }

    @Test
    fun qqBot_existing_card_does_not_open_configuration() {
        assertFalse(isSenderCardClickable(SenderType.QQ_BOT))
        assertTrue(isSenderCardClickable(SenderType.WEBHOOK))
    }
}

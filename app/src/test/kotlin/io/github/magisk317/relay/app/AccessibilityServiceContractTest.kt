package io.github.magisk317.relay.app

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class AccessibilityServiceContractTest {
    @Test
    fun autoInputServiceDoesNotSubscribeToHighFrequencyContentChanges() {
        val file = File("app/src/main/res/xml/auto_input_accessibility_service.xml")
            .takeIf(File::exists)
            ?: File("../app/src/main/res/xml/auto_input_accessibility_service.xml")
        val xml = file.readText()
        assertFalse(xml.contains("typeWindowContentChanged"))
        assertTrue(xml.contains("typeWindowStateChanged"))
        assertTrue(xml.contains("typeViewFocused"))
        assertTrue(Regex("android:notificationTimeout=\\\"(\\d+)\\\"").find(xml)?.groupValues?.get(1)?.toLongOrNull()?.let { it >= 300L } == true)
    }
}

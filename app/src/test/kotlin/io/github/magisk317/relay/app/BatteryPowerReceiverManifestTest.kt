package io.github.magisk317.relay.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class BatteryPowerReceiverManifestTest {
    @Test
    fun backgroundPowerReceiverIsRegisteredForConnectAndDisconnect() {
        val relativePath = "app/src/main/AndroidManifest.xml"
        val fromRoot = File(relativePath)
        val file = fromRoot.takeIf(File::exists) ?: File("../$relativePath")
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
        val receiver = document.getElementsByTagName("receiver")
            .asElements()
            .single { it.getAttributeNS(ANDROID_NS, "name").endsWith("BatteryPowerChangeReceiver") }

        assertEquals("true", receiver.getAttributeNS(ANDROID_NS, "exported"))
        assertEquals(
            "android.permission.BATTERY_STATS",
            receiver.getAttributeNS(ANDROID_NS, "permission"),
        )
        val actions = receiver.getElementsByTagName("action")
            .asElements()
            .map { it.getAttributeNS(ANDROID_NS, "name") }
        assertTrue("android.intent.action.ACTION_POWER_CONNECTED" in actions)
        assertTrue("android.intent.action.ACTION_POWER_DISCONNECTED" in actions)
    }

    private fun org.w3c.dom.NodeList.asElements(): List<Element> =
        List(length) { item(it) }.filterIsInstance<Element>()

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}

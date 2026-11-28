package io.github.magisk317.relay.data.repository

import io.github.magisk317.forward.contract.json.RelayJson
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocalConfigControlPlaneMigrationTest {

    @Test
    fun `v1 mirror migrates paired gates into one control plane and removes duplicate sections`() {
        val legacy = RelayJson.parseElement(
            """
            {
              "general":{"moduleEnabled":true,"accordionMode":false},
              "specialAlerts":{"callAlertLocalEnabled":true},
              "verification":{"verificationFeaturesEnabled":true,"copyToClipboard":false},
              "relay":{"relayFeaturesEnabled":true,"forwardContentMaskEnabled":false,"smsForwardDedupWindowSec":60},
              "messageTypeGates":{"smsCodeEnabled":false,"smsPlainEnabled":true,"appNotifyEnabled":true,"callNotifyEnabled":true},
              "forwardTypeGates":{"smsCodeEnabled":true,"smsPlainEnabled":false,"appNotifyEnabled":true,"callNotifyEnabled":true,"callNotifyFinalEnabled":false},
              "senders":[],"rules":[],"smsCodeRules":[],"notifyRoutes":[],"forwardFilters":[]
            }
            """.trimIndent(),
        ).jsonObject

        val migrated = migrateLegacyControlPlaneMirror(legacy)

        val root = migrated.jsonObject
        val controlPlane = root.getValue("controlPlane").jsonObject
        val categories = controlPlane.getValue("categories").jsonObject
        assertEquals(2, controlPlane.getValue("schemaVersion").jsonPrimitive.content.toInt())
        assertEquals("OFF", categories.getValue("smsCode").jsonPrimitive.content)
        assertEquals("LOCAL_ONLY", categories.getValue("smsPlain").jsonPrimitive.content)
        assertEquals("FORWARD", categories.getValue("appNotify").jsonPrimitive.content)
        assertEquals("FORWARD", categories.getValue("callStart").jsonPrimitive.content)
        assertEquals("LOCAL_ONLY", categories.getValue("callFinal").jsonPrimitive.content)
        assertFalse(root.containsKey("messageTypeGates"))
        assertFalse(root.containsKey("forwardTypeGates"))
        assertFalse(root.getValue("general").jsonObject.containsKey("moduleEnabled"))
        assertFalse(root.getValue("verification").jsonObject.containsKey("verificationFeaturesEnabled"))
        assertFalse(root.getValue("relay").jsonObject.containsKey("relayFeaturesEnabled"))
        assertEquals(false, root.getValue("general").jsonObject.getValue("accordionMode").jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `v1 sender and app controls migrate without changing source subscription meaning`() {
        val legacy = RelayJson.parseElement(
            """
            {
              "senders":[{"id":9,"status":1,"receiveCode":1,"receiveNonCode":0,"receiveAppNotify":1,"receiveCallNotify":0}],
              "deviceAppInfos":{"7":[
                {"packageName":"enabled","forwarding":true,"forwardingConfigured":false},
                {"packageName":"disabled","forwarding":false,"forwardingConfigured":true},
                {"packageName":"unknown","forwarding":false,"forwardingConfigured":false}
              ]}
            }
            """.trimIndent(),
        ).jsonObject

        val migrated = migrateLegacyControlPlaneMirror(legacy).jsonObject
        val sender = migrated.getValue("senders").jsonArray.single().jsonObject
        assertEquals(
            listOf("sms_code", "app_notify"),
            sender.getValue("subscriptions").jsonArray.map { it.jsonPrimitive.content },
        )
        assertFalse(sender.containsKey("receiveCode"))
        val apps = migrated.getValue("deviceAppInfos").jsonObject.getValue("7").jsonArray.map { it.jsonObject }
        assertEquals(listOf("ENABLED", "DISABLED", "UNCONFIGURED"), apps.map { it.getValue("sourceMode").jsonPrimitive.content })
        assertTrue(apps.all { !it.containsKey("forwarding") && !it.containsKey("forwardingConfigured") })
    }

    @Test
    fun `v2 control plane still migrates mixed legacy sender and app fields with new fields taking precedence`() {
        val mirror = RelayJson.parseElement(
            """
            {
              "controlPlane":{"schemaVersion":2,"moduleEnabled":false,"verificationFeaturesEnabled":true,"externalDeliveryEnabled":false,"categories":{"smsCode":"OFF","smsPlain":"LOCAL_ONLY","appNotify":"FORWARD","callStart":"OFF","callFinal":"OFF"}},
              "senders":[
                {"id":1,"status":1,"subscriptions":["sms_plain"],"receiveCode":1,"receiveNonCode":0,"receiveAppNotify":1,"receiveCallNotify":0},
                {"id":2,"status":1,"receiveCode":1,"receiveNonCode":0,"receiveAppNotify":0,"receiveCallNotify":1}
              ],
              "deviceAppInfos":{"7":[
                {"packageName":"new","sourceMode":"DISABLED","forwarding":true,"forwardingConfigured":false},
                {"packageName":"legacy","forwarding":true,"forwardingConfigured":false}
              ]}
            }
            """.trimIndent(),
        ).jsonObject

        val migrated = migrateLegacyControlPlaneMirror(mirror).jsonObject
        val controlPlane = migrated.getValue("controlPlane").jsonObject
        assertEquals("FORWARD", controlPlane.getValue("categories").jsonObject.getValue("appNotify").jsonPrimitive.content)

        val senders = migrated.getValue("senders").jsonArray.map { it.jsonObject }
        assertEquals(listOf("sms_plain"), senders[0].getValue("subscriptions").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(
            listOf("sms_code", "call_notify"),
            senders[1].getValue("subscriptions").jsonArray.map { it.jsonPrimitive.content },
        )
        assertTrue(senders.all { listOf("receiveCode", "receiveNonCode", "receiveAppNotify", "receiveCallNotify").none(it::containsKey) })

        val apps = migrated.getValue("deviceAppInfos").jsonObject.getValue("7").jsonArray.map { it.jsonObject }
        assertEquals(listOf("DISABLED", "ENABLED"), apps.map { it.getValue("sourceMode").jsonPrimitive.content })
        assertTrue(apps.all { !it.containsKey("forwarding") && !it.containsKey("forwardingConfigured") })
    }
}

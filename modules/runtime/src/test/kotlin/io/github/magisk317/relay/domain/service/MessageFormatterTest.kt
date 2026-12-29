package io.github.magisk317.forward.engine.service

import io.github.magisk317.forward.contract.constant.MessageType
import io.github.magisk317.forward.engine.event.RelayEvent
import io.github.magisk317.forward.engine.model.BatterySnapshot
import io.github.magisk317.forward.engine.model.NetworkSnapshot
import io.github.magisk317.forward.engine.model.SystemEnvironment
import io.github.magisk317.forward.contract.model.ForwardCommonConfig
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MessageFormatterTest {

    private fun formatter(simSlotRemarkResolver: (Int) -> String = { "" }) = MessageFormatter(
        systemInfoProvider = object : SystemInfoProvider {
            override fun getSnapshot(deviceName: String): SystemEnvironment = snapshot

            override fun resolveAppName(packageName: String): String = "ResolvedApp"
        },
        simSlotRemarkResolver = simSlotRemarkResolver,
    )

    private val snapshot = SystemEnvironment(
        battery = BatterySnapshot(
            percent = "80%",
            status = "充电中",
            plugged = "USB",
            fullInfo = "80%, charging",
            simpleInfo = "80%",
        ),
        network = NetworkSnapshot(
            ipv4 = "127.0.0.1",
            ipv6 = "::1",
            ipList = "127.0.0.1,::1",
            netType = "Wi-Fi",
        ),
        currentTime = 1_700_000_000_000L,
        deviceName = "RelayDevice",
        appVersion = "1.0.0",
    )

    @Test
    fun `app notify formatting uses app wording`() = runBlocking {
        val result = formatter().format(
            event = baseEvent.copy(
                messageType = MessageType.APP_NOTIFY,
                sender = "微信支付",
                body = "到账 52 元",
                companyOrAppName = "微信",
                simSlot = -1,
            ),
            payloadContext = DispatchPayloadContext(
                appName = "微信",
                title = "微信支付",
                message = "到账 52 元",
            ),
            config = ForwardCommonConfig(messageTemplate = "卡槽：{{CARD_SLOT}}\n【卡槽与来源】"),
            env = snapshot,
        )

        assertTrue(result.contains("应用：微信"))
        assertTrue(result.contains("【应用与来源】"))
    }

    @Test
    fun `call notify formatting uses call wording`() = runBlocking {
        val result = formatter().format(
            event = baseEvent.copy(
                messageType = MessageType.CALL_NOTIFY,
                callType = 3,
            ),
            payloadContext = DispatchPayloadContext.from(baseEvent.copy(messageType = MessageType.CALL_NOTIFY, callType = 3)),
            config = ForwardCommonConfig(messageTemplate = "卡槽：{{CARD_SLOT}}\n【卡槽与来源】"),
            env = snapshot,
        )

        assertTrue(result.contains("通话：SIM1"))
        assertTrue(result.contains("【通话与来源】"))
    }

    @Test
    fun `sms formatting keeps card slot wording`() = runBlocking {
        val result = formatter().format(
            event = baseEvent.copy(messageType = MessageType.SMS_PLAIN),
            payloadContext = DispatchPayloadContext.from(baseEvent.copy(messageType = MessageType.SMS_PLAIN)),
            config = ForwardCommonConfig(messageTemplate = "卡槽：{{CARD_SLOT}}"),
            env = snapshot,
        )

        assertTrue(result.contains("卡槽：SIM1"))
        assertFalse(result.contains("应用："))
        assertFalse(result.contains("通话："))
    }

    @Test
    fun `sms formatting prefers configured sim remark`() = runBlocking {
        val result = formatter { simSlot ->
            if (simSlot == 0) "联通主卡" else ""
        }.format(
            event = baseEvent.copy(messageType = MessageType.SMS_PLAIN),
            payloadContext = DispatchPayloadContext.from(baseEvent.copy(messageType = MessageType.SMS_PLAIN)),
            config = ForwardCommonConfig(messageTemplate = "卡槽：{{CARD_SLOT}}"),
            env = snapshot,
        )

        assertTrue(result.contains("卡槽：联通主卡"))
        assertFalse(result.contains("卡槽：SIM1"))
    }

    @Test
    fun `default template omits sub id line`() = runBlocking {
        val result = formatter().format(
            event = baseEvent.copy(messageType = MessageType.SMS_CODE),
            payloadContext = DispatchPayloadContext.from(baseEvent),
            config = ForwardCommonConfig(),
            env = snapshot,
        )

        assertTrue(result.contains("卡槽：SIM1"))
        assertFalse(result.contains("SubId"))
        assertFalse(result.contains("CARD_SUBID"))
    }

    @Test
    fun `sms code variable is rendered in message templates`() = runBlocking {
        val result = formatter().format(
            event = baseEvent.copy(messageType = MessageType.SMS_CODE, smsCode = "654321"),
            payloadContext = DispatchPayloadContext.from(baseEvent.copy(messageType = MessageType.SMS_CODE)),
            config = ForwardCommonConfig(messageTemplate = "验证码 {{SMS_CODE}} / {{CODE}}"),
            env = snapshot,
        )

        assertEquals("验证码 654321 / 654321", result)
    }

    @Test
    fun `app notify can render sms code variable without sms reclassification`() = runBlocking {
        val event = baseEvent.copy(
            messageType = MessageType.APP_NOTIFY,
            sender = "Gmail",
            body = "Your verification code is 864210",
            companyOrAppName = "Gmail",
            smsCode = "864210",
            simSlot = -1,
        )

        val result = formatter().format(
            event = event,
            payloadContext = DispatchPayloadContext(
                appName = "Gmail",
                title = "Gmail",
                message = event.body,
            ),
            config = ForwardCommonConfig(messageTemplate = "应用：{{CARD_SLOT}}\n验证码：{{SMS_CODE}}"),
            env = snapshot,
        )

        assertEquals("应用：Gmail\n验证码：864210", result)
    }

    @Test
    fun `APP_ICON is replaced with valid base64 appIcon value`() = runBlocking {
        val fakeBase64Icon = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
        val template = "图标：{{APP_ICON}}\n内容：{{SMS}}"

        val result = formatter().format(
            event = baseEvent.copy(appIcon = fakeBase64Icon),
            payloadContext = DispatchPayloadContext.from(baseEvent),
            config = ForwardCommonConfig(messageTemplate = template),
            env = snapshot,
        )

        assertTrue(result.contains(fakeBase64Icon), "Expected base64 icon in output")
        assertFalse(result.contains("{{APP_ICON}}"), "Placeholder should be replaced")
        assertTrue(result.contains("图标：$fakeBase64Icon"), "Icon should appear after label")
    }

    @Test
    fun `empty appIcon causes APP_ICON line to be removed by removeEmptyValueLines`() = runBlocking {
        val template = "图标：{{APP_ICON}}\n内容：{{SMS}}"

        val result = formatter().format(
            event = baseEvent.copy(appIcon = ""),
            payloadContext = DispatchPayloadContext.from(baseEvent),
            config = ForwardCommonConfig(messageTemplate = template),
            env = snapshot,
        )

        assertFalse(result.contains("{{APP_ICON}}"), "Placeholder should be replaced")
        assertFalse(result.contains("图标："), "Empty-value line '图标：' should be removed")
        assertTrue(result.contains("内容：验证码 123456"), "Other lines should remain intact")
    }

    @Test
    fun `regex tag extracts the code through the sms body in the body pipeline`() = runBlocking {
        val result = formatter().format(
            event = baseEvent,
            payloadContext = DispatchPayloadContext.from(baseEvent),
            config = ForwardCommonConfig(messageTemplate = "{{SMS###验证码\\s*(\\d{6})===$1}}"),
            env = snapshot,
        )

        assertEquals("123456", result)
    }

    @Test
    fun `regex tag keeps the whole value when the pattern misses`() = runBlocking {
        val result = formatter().format(
            event = baseEvent,
            payloadContext = DispatchPayloadContext.from(baseEvent),
            config = ForwardCommonConfig(messageTemplate = "code={{SMS###letter\\d+===$0}}"),
            env = snapshot,
        )

        assertEquals("code=验证码 123456", result)
    }

    private companion object {
        val baseEvent = RelayEvent(
            messageType = MessageType.SMS_CODE,
            sourceType = "test",
            sender = "10690001234",
            body = "验证码 123456",
            timestamp = 1_700_000_000_000L,
            packageName = "com.example.app",
            notifyChannelId = "",
            companyOrAppName = "SIM1",
            smsCode = "123456",
            callType = 0,
            callStage = "",
            simSlot = 0,
            subId = 1,
        )
    }
}

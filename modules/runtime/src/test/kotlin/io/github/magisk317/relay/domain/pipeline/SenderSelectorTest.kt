package io.github.magisk317.forward.engine.pipeline

import io.github.magisk317.forward.contract.constant.MessageType
import io.github.magisk317.forward.contract.constant.SenderSubscription
import io.github.magisk317.forward.engine.event.RelayEvent
import io.github.magisk317.forward.engine.model.Sender
import io.github.magisk317.forward.engine.sender.SenderActiveSchedule
import io.github.magisk317.forward.engine.sender.SenderActiveScheduleConst
import io.github.magisk317.forward.engine.sender.SenderActiveScheduleRange
import io.github.magisk317.forward.engine.sender.SenderActiveScheduleRule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlinx.datetime.LocalDateTime
import java.util.Date

class SenderSelectorTest {

    @Test
    fun selectBaseSenders_respectsTargetSenderIdsForAppNotify() {
        val selector = SenderSelector()
        val senders = listOf(
            sender(id = 1L, subscriptions = setOf(SenderSubscription.APP_NOTIFY)),
            sender(id = 2L, subscriptions = setOf(SenderSubscription.APP_NOTIFY)),
            sender(id = 3L, subscriptions = emptySet()),
        )

        val selected = selector.selectBaseSenders(
            enabledSenders = senders,
            event = RelayEvent(
                messageType = MessageType.APP_NOTIFY,
                sourceType = "custom_broadcast",
                sender = "custom",
                body = "hello",
                timestamp = 1L,
                packageName = "com.example.tool",
                notifyChannelId = "custom_broadcast",
                companyOrAppName = "Custom",
                smsCode = null,
                callType = 0,
                callStage = "",
                simSlot = -1,
                subId = 0,
                targetSenderIds = listOf(2L, 3L),
            ),
        )

        assertEquals(listOf(2L), selected.map { it.id })
    }

    @Test
    fun selectBaseSenders_filtersByActiveScheduleAfterTargeting() {
        val selector = SenderSelector {
            LocalDateTime.parse("2026-04-27T20:00:00")
        }
        val senders = listOf(
            sender(
                id = 1L,
                subscriptions = setOf(SenderSubscription.APP_NOTIFY),
                activeSchedule = SenderActiveSchedule(
                    appNotify = SenderActiveScheduleRule(
                        enabled = true,
                        mode = SenderActiveScheduleConst.MODE_WHITELIST,
                        weekdays = SenderActiveScheduleConst.ALL_WEEKDAYS,
                        ranges = listOf(SenderActiveScheduleRange("09:00", "18:00")),
                    ),
                ),
            ),
            sender(
                id = 2L,
                subscriptions = setOf(SenderSubscription.APP_NOTIFY),
                activeSchedule = SenderActiveSchedule(),
            ),
        )

        val selected = selector.selectBaseSenders(
            enabledSenders = senders,
            event = RelayEvent(
                messageType = MessageType.APP_NOTIFY,
                sourceType = "custom_broadcast",
                sender = "custom",
                body = "hello",
                timestamp = 1L,
                packageName = "com.example.tool",
                notifyChannelId = "custom_broadcast",
                companyOrAppName = "Custom",
                smsCode = null,
                callType = 0,
                callStage = "",
                simSlot = -1,
                subId = 0,
                targetSenderIds = listOf(1L),
            ),
        )

        assertEquals(emptyList<Long>(), selected.map { it.id })
    }

    @Test
    fun buildNoEligibleReason_usesScheduleSpecificMessageWhenOnlyScheduleBlocks() {
        val selector = SenderSelector {
            LocalDateTime.parse("2026-04-27T20:00:00")
        }
        val senders = listOf(
            sender(
                id = 1L,
                subscriptions = setOf(SenderSubscription.APP_NOTIFY),
                activeSchedule = SenderActiveSchedule(
                    appNotify = SenderActiveScheduleRule(
                        enabled = true,
                        mode = SenderActiveScheduleConst.MODE_WHITELIST,
                        weekdays = SenderActiveScheduleConst.ALL_WEEKDAYS,
                        ranges = listOf(SenderActiveScheduleRange("09:00", "18:00")),
                    ),
                ),
            ),
        )

        val reason = selector.buildNoEligibleReason(
            allSenders = senders,
            enabledSenders = senders,
            event = RelayEvent(
                messageType = MessageType.APP_NOTIFY,
                sourceType = "custom_broadcast",
                sender = "custom",
                body = "hello",
                timestamp = 1L,
                packageName = "com.example.tool",
                notifyChannelId = "custom_broadcast",
                companyOrAppName = "Custom",
                smsCode = null,
                callType = 0,
                callStage = "",
                simSlot = -1,
                subId = 0,
                targetSenderIds = listOf(1L),
            ),
        )

        assertEquals("已启用通道均不在应用通知生效时间段内", reason)
    }

    private fun sender(
        id: Long,
        subscriptions: Set<SenderSubscription>,
        activeSchedule: SenderActiveSchedule = SenderActiveSchedule(),
    ): Sender {
        return Sender(
            id = id,
            name = "sender$id",
            jsonSetting = "{}",
            time = Date(),
            status = 1,
            subscriptions = subscriptions,
            activeSchedule = activeSchedule,
        )
    }
}

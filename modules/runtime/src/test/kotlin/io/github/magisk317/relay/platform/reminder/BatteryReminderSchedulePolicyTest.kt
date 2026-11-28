package io.github.magisk317.relay.platform.reminder

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BatteryReminderSchedulePolicyTest {
    @Test
    fun anyEnabledBatteryReminderKeepsFallbackAlarmScheduled() {
        assertTrue(BatteryReminderSchedulePolicy.shouldSchedule(false, false, true))
        assertTrue(BatteryReminderSchedulePolicy.shouldSchedule(true, false, false))
        assertTrue(BatteryReminderSchedulePolicy.shouldSchedule(false, true, false))
    }

    @Test
    fun noEnabledBatteryReminderCancelsFallbackAlarm() {
        assertFalse(BatteryReminderSchedulePolicy.shouldSchedule(false, false, false))
    }

    @Test
    fun chargingStateChangesOnlyWhenPluggedBooleanChanges() {
        assertTrue(BatteryReminderSchedulePolicy.isChargingEdge(previous = 0, currentPlugged = 2))
        assertTrue(BatteryReminderSchedulePolicy.isChargingEdge(previous = 1, currentPlugged = 0))
        assertFalse(BatteryReminderSchedulePolicy.isChargingEdge(previous = 1, currentPlugged = 2))
        assertFalse(BatteryReminderSchedulePolicy.isChargingEdge(previous = -1, currentPlugged = 2))
    }
}

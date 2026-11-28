package io.github.magisk317.relay.platform.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.magisk317.relay.contract.constant.RelayPrefConst as PrefConst
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.relay.bootstrap.RuntimeDependencies
import io.github.magisk317.relay.domain.system.RuntimeSettingsCache
import io.github.magisk317.xposed.logging.MagiskOtel

object BatteryReminderSchedulePolicy {
    fun shouldSchedule(lowEnabled: Boolean, fullEnabled: Boolean, chargingChangeEnabled: Boolean): Boolean =
        lowEnabled || fullEnabled || chargingChangeEnabled

    fun isChargingEdge(previous: Int, currentPlugged: Int): Boolean =
        previous >= 0 && (previous != 0) != (currentPlugged != 0)
}

object LowBatteryReminderScheduler {

    private const val REQUEST_CODE = 4101
    private const val DEFAULT_INTERVAL_MIN = 15L
    private const val IMMEDIATE_DELAY_MS = 5_000L
    private const val MAX_OTEL_REASON_LENGTH = 64

    suspend fun syncFromPrefs(context: Context, reason: String) {
        val settings = RuntimeSettingsCache.getSpecialAlertSettings(
            RuntimeDependencies.get().settingsRepository,
        )
        if (BatteryReminderSchedulePolicy.shouldSchedule(
                lowEnabled = settings.lowBatteryReminderEnabled,
                fullEnabled = settings.fullBatteryReminderEnabled,
                chargingChangeEnabled = settings.chargingChangeReminderEnabled,
            )
        ) {
            scheduleNext(context, reason = "sync:$reason", immediate = false)
        } else {
            cancel(context, reason = "sync:$reason")
        }
    }

    fun scheduleNext(context: Context, reason: String, immediate: Boolean) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager? ?: return
        val pendingIntent = buildPendingIntent(context)
        val delayMs = if (immediate) IMMEDIATE_DELAY_MS else DEFAULT_INTERVAL_MIN * 60_000L
        val triggerAt = System.currentTimeMillis() + delayMs
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
                XLog.i("LowBattery reminder scheduled inexact (no exact alarm access)")
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            XLog.w(message = "LowBattery reminder fallback inexact: %s", e.message ?: "unknown")
        }
        XLog.i(
            message = "LowBattery reminder scheduled: triggerAt=%d delayMs=%d reason=%s",
            triggerAt,
            delayMs,
            reason,
        )
        MagiskOtel.event(
            name = "battery.reminder",
            attributes = mapOf(
                "result" to "ok",
                "duration_ms" to "0",
                "process" to "main",
                "stage" to "schedule",
                "reason" to reason.take(MAX_OTEL_REASON_LENGTH),
                "delay_ms" to delayMs.toString(),
            ),
            statusOk = true,
        )
    }

    fun cancel(context: Context, reason: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager? ?: return
        val pendingIntent = buildPendingIntent(context)
        alarmManager.cancel(pendingIntent)
        XLog.i(message = "LowBattery reminder cancelled reason=%s", reason)
        MagiskOtel.event(
            name = "battery.reminder",
            attributes = mapOf(
                "result" to "ok",
                "duration_ms" to "0",
                "process" to "main",
                "stage" to "cancel",
                "reason" to reason.take(MAX_OTEL_REASON_LENGTH),
            ),
            statusOk = true,
        )
    }

    private fun buildPendingIntent(context: Context): PendingIntent {
        val intent = Intent(PrefConst.ACTION_LOW_BATTERY_REMINDER).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }
}

package io.github.magisk317.relay.feature.reminder

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import io.github.magisk317.relay.contract.constant.RelayPrefConst as PrefConst
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.smscode.runtime.common.prefs.AppPreferencesDataStore
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.forward.engine.event.RelayEvent
import io.github.magisk317.relay.domain.pipeline.EventPipeline
import io.github.magisk317.relay.bootstrap.RuntimeGraph
import io.github.magisk317.relay.domain.system.RuntimeSettingsCache
import io.github.magisk317.relay.platform.reminder.BatteryReminderSchedulePolicy
import io.github.magisk317.relay.platform.reminder.LowBatteryReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.magisk317.xposed.logging.MagiskOtel

/**
 * 电量提醒处理器。
 *
 * 内部状态位与用户设置统一保存在应用私有 DataStore 中。
 */
class BatteryReminderHandler(
    private val context: Context,
    private val eventPipeline: EventPipeline,
) {
    suspend fun handle(
        batteryIntent: Intent,
        scheduleNext: Boolean,
        reason: String,
    ) {
        processingMutex.withLock {
            handleSerial(batteryIntent, scheduleNext, reason)
        }
    }

    private suspend fun handleSerial(
        batteryIntent: Intent,
        scheduleNext: Boolean,
        reason: String,
    ) {
        XLog.i(
            message = "Battery reminder handler entered: reason=%s scheduleNext=%s level=%d scale=%d status=%d plugged=%d",
            reason,
            scheduleNext,
            batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
            batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
            batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
        )
        val settings = RuntimeSettingsCache.getSpecialAlertSettings(
            RuntimeGraph.from(context).settingsRepository,
        )
        val lowEnabled = settings.lowBatteryReminderEnabled
        val fullEnabled = settings.fullBatteryReminderEnabled
        val chargingChangeEnabled = settings.chargingChangeReminderEnabled
        XLog.i(
            message = "Battery reminder settings: low=%s full=%s chargingChange=%s lowSender=%s fullSender=%s chargingSender=%s",
            lowEnabled,
            fullEnabled,
            chargingChangeEnabled,
            settings.lowBatteryChannelId,
            settings.fullBatteryChannelId,
            settings.chargingChangeChannelId,
        )
        if (!lowEnabled && !fullEnabled && !chargingChangeEnabled) {
            XLog.i(message = "Battery reminder skipped: all reminder switches disabled reason=%s", reason)
            if (scheduleNext) {
                LowBatteryReminderScheduler.cancel(context, reason = "disabled:$reason")
            }
            MagiskOtel.event(
                name = "battery.reminder",
                attributes = mapOf(
                    "result" to "skip",
                    "duration_ms" to "0",
                    "process" to "app",
                    "stage" to "handle",
                    "reason" to "disabled",
                    "source" to reason,
                ),
                statusOk = true,
            )
            return
        }
        val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        if (level < 0 || scale <= 0) {
            XLog.w(message = "Battery reminder skipped: invalid snapshot level=%d scale=%d reason=%s", level, scale, reason)
            if (scheduleNext) {
                LowBatteryReminderScheduler.scheduleNext(
                    context,
                    reason = "battery_invalid:$reason",
                    immediate = false,
                )
            }
            return
        }
        val percent = (level * 100f / scale).toInt()

        val threshold = if (lowEnabled) settings.lowBatteryThreshold else 0
        val wasBelow = if (lowEnabled) {
            AppPreferencesDataStore.getBoolean(context, PrefConst.KEY_INTERNAL_LOW_BATTERY_BELOW, false)
        } else {
            false
        }
        val wasFull = if (fullEnabled) {
            AppPreferencesDataStore.getBoolean(context, PrefConst.KEY_INTERNAL_FULL_BATTERY_ABOVE, false)
        } else {
            false
        }

        if (lowEnabled) {
            if (percent <= threshold) {
                if (!wasBelow) {
                    sendLowReminder(percent, threshold)
                    AppPreferencesDataStore.setBoolean(context, PrefConst.KEY_INTERNAL_LOW_BATTERY_BELOW, true)
                }
            } else if (wasBelow) {
                AppPreferencesDataStore.setBoolean(context, PrefConst.KEY_INTERNAL_LOW_BATTERY_BELOW, false)
            }
        }

        if (fullEnabled) {
            val isFull = percent >= 100 || status == BatteryManager.BATTERY_STATUS_FULL
            if (isFull) {
                if (!wasFull) {
                    sendFullReminder(percent)
                    AppPreferencesDataStore.setBoolean(context, PrefConst.KEY_INTERNAL_FULL_BATTERY_ABOVE, true)
                }
            } else if (wasFull) {
                AppPreferencesDataStore.setBoolean(context, PrefConst.KEY_INTERNAL_FULL_BATTERY_ABOVE, false)
            }
        }

        if (chargingChangeEnabled) {
            val plugged = if (batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) 1 else 0
            val wasPlugged = AppPreferencesDataStore.getInt(context, PrefConst.KEY_INTERNAL_CHARGING_STATE, -1)
            val chargingEdge = BatteryReminderSchedulePolicy.isChargingEdge(wasPlugged, plugged)
            XLog.i(
                message = "Battery reminder charging state: previous=%d current=%d edge=%s percent=%d",
                wasPlugged,
                plugged,
                chargingEdge,
                percent,
            )
            if (chargingEdge) {
                sendChargingChangeReminder(percent, plugged != 0)
            }
            AppPreferencesDataStore.setInt(context, PrefConst.KEY_INTERNAL_CHARGING_STATE, plugged)
        }

        if (scheduleNext) {
            LowBatteryReminderScheduler.scheduleNext(context, reason = "cycle:$reason", immediate = false)
        }
    }

    private suspend fun sendLowReminder(percent: Int, threshold: Int) {
        val senderId = RuntimeSettingsCache.getSpecialAlertSettings(
            RuntimeGraph.from(context).settingsRepository,
        ).lowBatteryChannelId.trim().toLongOrNull()
        if (senderId == null) {
            XLog.w("LowBattery reminder skipped: sender not set")
            MagiskOtel.event(
                name = "battery.reminder",
                attributes = mapOf(
                    "result" to "skip",
                    "duration_ms" to "0",
                    "process" to "app",
                    "stage" to "low",
                    "reason" to "sender_not_set",
                ),
                statusOk = true,
            )
            return
        }
        val title = context.getString(R.string.low_battery_notification_title)
        val content = context.getString(R.string.low_battery_notification_content, percent, threshold)
        val outcome = eventPipeline.process(
            event = RelayEvent.batteryReminder(
                title = title,
                content = content,
                timestamp = System.currentTimeMillis(),
                packageName = context.packageName,
                senderId = senderId,
                sourceType = "battery_low",
            ),
            traceId = "low_battery_${System.currentTimeMillis()}",
        )
        emitBattery(
            stage = "low",
            result = if (outcome.dispatched) "ok" else "skip",
            reason = outcome.blockedReason ?: "sent",
        )
        XLog.i(
            message = "LowBattery reminder routed through EventPipeline: pct=%d threshold=%d dispatched=%s reason=%s",
            percent,
            threshold,
            outcome.dispatched,
            outcome.blockedReason ?: "sent",
        )
    }

    private suspend fun sendFullReminder(percent: Int) {
        val senderId = RuntimeSettingsCache.getSpecialAlertSettings(
            RuntimeGraph.from(context).settingsRepository,
        ).fullBatteryChannelId.trim().toLongOrNull()
        if (senderId == null) {
            XLog.w("FullBattery reminder skipped: sender not set")
            MagiskOtel.event(
                name = "battery.reminder",
                attributes = mapOf(
                    "result" to "skip",
                    "duration_ms" to "0",
                    "process" to "app",
                    "stage" to "full",
                    "reason" to "sender_not_set",
                ),
                statusOk = true,
            )
            return
        }
        val title = context.getString(R.string.full_battery_notification_title)
        val content = context.getString(R.string.full_battery_notification_content, percent)
        val outcome = eventPipeline.process(
            event = RelayEvent.batteryReminder(
                title = title,
                content = content,
                timestamp = System.currentTimeMillis(),
                packageName = context.packageName,
                senderId = senderId,
                sourceType = "battery_full",
            ),
            traceId = "full_battery_${System.currentTimeMillis()}",
        )
        emitBattery(
            stage = "full",
            result = if (outcome.dispatched) "ok" else "skip",
            reason = outcome.blockedReason ?: "sent",
        )
        XLog.i(
            message = "FullBattery reminder routed through EventPipeline: pct=%d dispatched=%s reason=%s",
            percent,
            outcome.dispatched,
            outcome.blockedReason ?: "sent",
        )
    }

    private suspend fun sendChargingChangeReminder(percent: Int, isPluggedIn: Boolean) {
        val senderId = RuntimeSettingsCache.getSpecialAlertSettings(
            RuntimeGraph.from(context).settingsRepository,
        ).chargingChangeChannelId.trim().toLongOrNull()
        if (senderId == null) {
            XLog.w("ChargingChange reminder skipped: sender not set")
            MagiskOtel.event(
                name = "battery.reminder",
                attributes = mapOf(
                    "result" to "skip",
                    "duration_ms" to "0",
                    "process" to "app",
                    "stage" to "charging_change",
                    "reason" to "sender_not_set",
                ),
                statusOk = true,
            )
            return
        }
        val title = context.getString(R.string.charging_change_notification_title)
        val content = if (isPluggedIn) {
            context.getString(R.string.charging_change_notification_content_plugged, percent)
        } else {
            context.getString(R.string.charging_change_notification_content_unplugged, percent)
        }
        val outcome = eventPipeline.process(
            event = RelayEvent.batteryReminder(
                title = title,
                content = content,
                timestamp = System.currentTimeMillis(),
                packageName = context.packageName,
                senderId = senderId,
                sourceType = "charging_change",
            ),
            traceId = "charging_change_${System.currentTimeMillis()}",
        )
        emitBattery(
            stage = "charging_change",
            result = if (outcome.dispatched) "ok" else "skip",
            reason = outcome.blockedReason ?: "sent",
        )
        XLog.i(
            message = "ChargingChange reminder routed through EventPipeline: pct=%d plugged=%s dispatched=%s reason=%s",
            percent,
            isPluggedIn,
            outcome.dispatched,
            outcome.blockedReason ?: "sent",
        )
    }


    private fun emitBattery(stage: String, result: String, reason: String? = null, statusOk: Boolean = true) {
        val attrs = mutableMapOf(
            "result" to result,
            "duration_ms" to "0",
            "process" to "app",
            "stage" to stage,
        )
        if (reason != null) attrs["reason"] = reason
        MagiskOtel.event(name = "battery.reminder", attributes = attrs, statusOk = statusOk)
    }

    companion object {
        private val reminderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val processingMutex = Mutex()

        fun handleAsync(
            context: Context,
            batteryIntent: Intent,
            scheduleNext: Boolean,
            reason: String,
            onComplete: (() -> Unit)? = null,
        ) {
            val appContext = context.applicationContext ?: context
            reminderScope.launch {
                runCatching {
                    BatteryReminderHandler(
                        context = appContext,
                        eventPipeline = RuntimeGraph.from(appContext).eventPipeline,
                    ).handle(
                        batteryIntent = batteryIntent,
                        scheduleNext = scheduleNext,
                        reason = reason,
                    )
                }.onFailure {
                    XLog.e(message = "Battery reminder handling failed", it)
                }
                onComplete?.invoke()
            }
        }
    }
}

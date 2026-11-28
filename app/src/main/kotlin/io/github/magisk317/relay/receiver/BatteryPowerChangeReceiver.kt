package io.github.magisk317.relay.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import io.github.magisk317.relay.feature.reminder.BatteryReminderHandler
import io.github.magisk317.xposed.logging.XLog

class BatteryPowerChangeReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_HOOK_EVENT = "io.github.magisk317.relay.extra.BATTERY_HOOK_EVENT"
    }

    override fun onReceive(context: Context, intent: Intent) {
        XLog.i(
            message = "Power change receiver entered: action=%s flags=0x%s ordered=%s package=%s",
            intent.action.orEmpty(),
            intent.flags.toString(16),
            isOrderedBroadcast,
            context.packageName,
        )
        val plugged = BatteryPowerChangePolicy.pluggedValueForAction(intent.action) ?: run {
            XLog.w(message = "Power change receiver ignored unknown action=%s", intent.action.orEmpty())
            return
        }
        val appContext = context.applicationContext ?: context
        val hasHookEvent = intent.getBooleanExtra(EXTRA_HOOK_EVENT, false)
        val sentFromUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { getSentFromUid() }.getOrDefault(-1)
        } else {
            -1
        }
        XLog.i(
            message = "Power change receiver sender: action=%s plugged=%d sentFromUid=%d sdk=%d hasHookEvent=%s",
            intent.action.orEmpty(),
            plugged,
            sentFromUid,
            Build.VERSION.SDK_INT,
            hasHookEvent,
        )
        if (!BatteryPowerChangePolicy.isTrustedSender(Build.VERSION.SDK_INT, sentFromUid, hasHookEvent = hasHookEvent)) {
            XLog.w(
                message = "Power change receiver rejected non-system origin uid=%d hasHookEvent=%s",
                sentFromUid,
                hasHookEvent,
            )
            return
        }
        val snapshot = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrElse { error ->
            XLog.w(message = "Power change snapshot read failed: %s", error.javaClass.simpleName)
            null
        }
        if (snapshot == null) {
            XLog.w("Power change skipped: battery snapshot missing")
            return
        }
        XLog.i(
            message = "Power change snapshot ready: level=%d scale=%d status=%d snapshotPlugged=%d eventPlugged=%d",
            snapshot.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            snapshot.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
            snapshot.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
            snapshot.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
            plugged,
        )

        val pendingResult = goAsync()
        XLog.i("Power change receiver dispatching BatteryReminderHandler: reason=%s", intent.action.orEmpty())
        BatteryReminderHandler.handleAsync(
            context = appContext,
            batteryIntent = Intent(snapshot).putExtra(BatteryManager.EXTRA_PLUGGED, plugged),
            scheduleNext = false,
            reason = intent.action.orEmpty(),
            onComplete = {
                XLog.i("Power change receiver BatteryReminderHandler completed: reason=%s", intent.action.orEmpty())
                pendingResult.finish()
            },
        )
    }

}

internal object BatteryPowerChangePolicy {
    fun pluggedValueForAction(action: String?): Int? = when (action) {
        Intent.ACTION_POWER_CONNECTED -> 1
        Intent.ACTION_POWER_DISCONNECTED -> 0
        else -> null
    }

    fun isTrustedSender(
        sdkInt: Int,
        sentFromUid: Int,
        hasHookEvent: Boolean = false,
    ): Boolean {
        if (sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        if (sentFromUid == android.os.Process.SYSTEM_UID) return true
        return sentFromUid == -1 && hasHookEvent
    }
}

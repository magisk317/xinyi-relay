package io.github.magisk317.relay.xp.hook.mms

import android.content.Context
import android.content.Intent
import android.os.Process
import io.github.magisk317.relay.contract.xpbridge.XpMessageType
import io.github.magisk317.relay.xpbridge.XpDispatchCoordinator
import io.github.magisk317.relay.xpbridge.XpPrefs
import io.github.magisk317.xposed.logging.XLog

/**
 * Turns an observed `WAP_PUSH_RECEIVED` MMS notification into a forward
 * broadcast. Only notification metadata is forwarded (sender, subject,
 * content location); the referenced MMS content is never downloaded, so the
 * messaging app keeps sole ownership of the retrieval job.
 *
 * MMS notifications ride the plain-SMS message-type toggle: they are plain
 * informational traffic, and the payload never carries an SMS code, so they
 * cannot reach the SMS command pipeline downstream.
 */
object MmsNotificationForwarder {
    fun forward(
        pluginContext: Context,
        intent: Intent,
        eventId: String,
        moduleEnabled: Boolean = XpPrefs.isEnabled(pluginContext),
        plainSmsEnabled: Boolean = XpPrefs.isMessageTypeEnabled(pluginContext, XpMessageType.SMS_PLAIN),
        dispatch: (Context, Intent) -> Boolean = { context, notificationIntent ->
            XpDispatchCoordinator.dispatchMmsNotification(
                context = context,
                intent = notificationIntent,
                sentFromUid = Process.myUid(),
            ).dispatched
        },
    ): Boolean {
        if (!moduleEnabled) {
            XLog.w(
                message = "MmsNotificationForwarder: module disabled, skip. event_id=%s",
                eventId,
            )
            return false
        }
        if (!plainSmsEnabled) {
            XLog.w(
                message = "MmsNotificationForwarder: plain sms message type disabled, skip. event_id=%s",
                eventId,
            )
            return false
        }
        val dispatched = dispatch(pluginContext, intent)
        if (dispatched) {
            XLog.i(
                message = "MmsNotificationForwarder: forwarded. event_id=%s",
                eventId,
            )
        } else {
            XLog.w(
                message = "MmsNotificationForwarder: not dispatched (filtered or ipc token missing). event_id=%s",
                eventId,
            )
        }
        return dispatched
    }
}

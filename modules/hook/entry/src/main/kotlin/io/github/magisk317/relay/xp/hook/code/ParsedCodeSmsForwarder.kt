package io.github.magisk317.relay.xp.hook.code

import android.content.Context
import android.content.Intent
import android.os.Process
import io.github.magisk317.relay.xp.hook.SmsForwardConvergence
import io.github.magisk317.relay.xpbridge.PreparedSmsHookDispatch
import io.github.magisk317.relay.xpbridge.SmsMsg
import io.github.magisk317.relay.xpbridge.XpDispatchCoordinator
import io.github.magisk317.relay.xpbridge.XpMessageTypes
import io.github.magisk317.xposed.logging.XLog
import kotlinx.coroutines.runBlocking
import java.util.Collections
import java.util.WeakHashMap

internal class ParsedCodeSmsForwarder(
    private val smsForwardPreparer: suspend (Context, Context, SmsMsg, Intent, String) -> PreparedSmsHookDispatch? =
        { resolvedPluginContext, resolvedPhoneContext, smsMsg, intent, eventId ->
            XpDispatchCoordinator.prepareIngressSms(
                pluginContext = resolvedPluginContext,
                phoneContext = resolvedPhoneContext,
                smsMsg = smsMsg,
                sourceIntent = intent,
                eventId = eventId,
            )
        },
    private val smsForwardDispatcher: (Context, PreparedSmsHookDispatch, String) -> Boolean =
        { resolvedPluginContext, prepared, eventId ->
            val dispatchResult = XpDispatchCoordinator.dispatchPreparedSms(
                context = resolvedPluginContext,
                prepared = prepared,
                sentFromUid = Process.myUid(),
            )
            if (!dispatchResult.dispatched) {
                XLog.e(
                    message = "ParsedCodeSmsForwarder: IPC token empty, skip direct sms forward. event_id=%s",
                    eventId,
                )
                false
            } else {
                if (dispatchResult.bypassUsed) {
                    XLog.w(
                        message = "ParsedCodeSmsForwarder: IPC token empty, continue with receiver-side bypass. event_id=%s uid=%d",
                        eventId,
                        Process.myUid(),
                    )
                }
                XLog.i(
                    message = "ParsedCodeSmsForwarder dispatched parsed sms forward: event_id=%s code_present=%s tokenPresent=%s",
                    eventId,
                    prepared.smsMsg.smsCode?.isNotBlank() == true,
                    dispatchResult.tokenPresent,
                )
                true
            }
        },
    private val parsedForwardMarker: (Intent) -> Unit = SmsForwardConvergence::markParsedSmsForwardDispatched,
) {
    fun forwardIfCodeSms(
        pluginContext: Context,
        phoneContext: Context,
        smsMsg: SmsMsg,
        sourceIntent: Intent,
        eventId: String,
    ): Boolean {
        // Separate instances serve the live and recovery hooks. Claim only the Intent identity;
        // never hold this lock while provider preparation or broadcast dispatch may block.
        synchronized(inFlight) {
            if (SmsForwardConvergence.wasParsedSmsForwardDispatched(sourceIntent)) return true
            if (!inFlight.add(sourceIntent)) return false
        }
        return try {
            forwardClaimed(pluginContext, phoneContext, smsMsg, sourceIntent, eventId)
        } finally {
            synchronized(inFlight) { inFlight.remove(sourceIntent) }
        }
    }

    private fun forwardClaimed(
        pluginContext: Context,
        phoneContext: Context,
        smsMsg: SmsMsg,
        sourceIntent: Intent,
        eventId: String,
    ): Boolean {
        val preparedForward = runCatching {
            runBlocking {
                smsForwardPreparer(
                    pluginContext,
                    phoneContext,
                    smsMsg,
                    sourceIntent,
                    eventId,
                )
            }
        }.onFailure { error ->
            XLog.e(message = "ParsedCodeSmsForwarder failed to prepare direct sms forward", error)
        }.getOrNull() ?: return false

        val hasCode = preparedForward.smsMsg.smsCode?.isNotBlank() == true
        if (!hasCode) {
            return false
        }
        if (preparedForward.messageType != null && !XpMessageTypes.isSmsCode(preparedForward.messageType)) {
            return false
        }

        val dispatched = smsForwardDispatcher(pluginContext, preparedForward, eventId)
        if (dispatched) {
            synchronized(inFlight) { parsedForwardMarker(sourceIntent) }
        }
        return dispatched
    }

    private companion object {
        // Intent keeps Object equality (filterEquals is a separate Android API), so keys are
        // identities. Weak keys also avoid retaining an intercepted message after cancellation.
        val inFlight: MutableSet<Intent> = Collections.newSetFromMap(WeakHashMap<Intent, Boolean>())
    }
}

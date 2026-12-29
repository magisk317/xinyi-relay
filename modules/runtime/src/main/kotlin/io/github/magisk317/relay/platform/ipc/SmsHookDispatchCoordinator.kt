package io.github.magisk317.relay.platform.ipc

import android.content.Context
import android.content.Intent
import io.github.magisk317.forward.contract.constant.MessageType
import io.github.magisk317.relay.android.data.db.legacy.entity.LegacySmsMsg as SmsMsg
import io.github.magisk317.forward.runtime.ingress.ForwardBroadcastPayload

data class PreparedSmsHookDispatch(
    val smsMsg: SmsMsg,
    val payload: ForwardBroadcastPayload,
    val messageType: MessageType? = null,
)

object SmsHookDispatchCoordinator {
    fun ensureIncomingEventId(
        intent: Intent,
        eventIdResolver: (Intent) -> String = ForwardPayloadFactory::ensureSmsEventId,
    ): String {
        return eventIdResolver(intent)
    }

    fun parseIncomingSms(
        intent: Intent,
        smsParser: (Intent) -> SmsMsg = SmsMsg::fromIntent,
    ): SmsMsg? {
        return runCatching { smsParser(intent) }.getOrNull()
    }

    fun prepareParsedSms(
        smsMsg: SmsMsg,
        sourceIntent: Intent? = null,
        eventId: String? = null,
        payloadFactory: (SmsMsg, String?, Intent?) -> ForwardBroadcastPayload = ForwardPayloadFactory::smsPayload,
    ): PreparedSmsHookDispatch {
        return PreparedSmsHookDispatch(
            smsMsg = smsMsg,
            payload = payloadFactory(smsMsg, eventId, sourceIntent),
        )
    }

    suspend fun prepareIngressSms(
        pluginContext: Context,
        phoneContext: Context,
        smsMsg: SmsMsg,
        sourceIntent: Intent? = null,
        eventId: String? = null,
        ingressAdapter: suspend (Context, Context, SmsMsg, Intent?, String?) -> SmsIngressAdapter.Result? = SmsIngressAdapter::toPayload,
    ): PreparedSmsHookDispatch? {
        val result = ingressAdapter(pluginContext, phoneContext, smsMsg, sourceIntent, eventId) ?: return null
        return PreparedSmsHookDispatch(
            smsMsg = result.smsMsg,
            payload = result.payload,
            messageType = result.messageType,
        )
    }

    fun enrichObservedSms(
        phoneContext: Context,
        sender: String,
        body: String,
        date: Long,
        smsCode: String,
        simSlot: Int = -1,
        subId: Int = 0,
        enricher: (Context, SmsMsg, String?) -> SmsMsg = SmsIngressAdapter::enrichSmsMsg,
    ): SmsMsg {
        return enricher(
            phoneContext,
            SmsMsg(
                sender = sender,
                body = body,
                date = date,
                simSlot = simSlot,
                subId = subId,
                msgType = SmsMsg.MSG_TYPE_SMS,
            ),
            smsCode,
        )
    }

    fun dispatchPreparedSms(
        context: Context,
        prepared: PreparedSmsHookDispatch,
        sentFromUid: Int?,
        sdkInt: Int = android.os.Build.VERSION.SDK_INT,
        tokenResolver: (Context) -> String = io.github.magisk317.relay.android.prefs.PrefsReader::getIpcToken,
        dispatchBlock: (String?) -> Unit = { resolvedToken ->
            ForwardBroadcastDispatcher.dispatch(
                context = context,
                payload = prepared.payload,
                token = resolvedToken,
            )
        },
    ): SmsHookDispatchResult {
        return ForwardBroadcastDispatcher.dispatchFromSmsHook(
            context = context,
            payload = prepared.payload,
            sentFromUid = sentFromUid,
            sdkInt = sdkInt,
            tokenResolver = tokenResolver,
            dispatchBlock = dispatchBlock,
        )
    }

    /**
     * Builds the MMS notification payload and dispatches it over the forward
     * broadcast channel. A notification filtered out by the payload factory
     * (non-notification PDU type) returns not-dispatched without touching
     * the IPC token.
     */
    fun dispatchMmsNotification(
        context: Context,
        intent: Intent,
        sentFromUid: Int?,
        payloadFactory: (Intent) -> ForwardBroadcastPayload? = ForwardPayloadFactory::mmsPayload,
        tokenResolver: (Context) -> String = io.github.magisk317.relay.android.prefs.PrefsReader::getIpcToken,
    ): SmsHookDispatchResult {
        val payload = payloadFactory(intent)
            ?: return SmsHookDispatchResult(
                dispatched = false,
                tokenPresent = false,
                bypassUsed = false,
            )
        return ForwardBroadcastDispatcher.dispatchFromSmsHook(
            context = context,
            payload = payload,
            sentFromUid = sentFromUid,
            tokenResolver = tokenResolver,
        )
    }
}

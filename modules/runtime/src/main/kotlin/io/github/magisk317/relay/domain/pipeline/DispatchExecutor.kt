package io.github.magisk317.relay.domain.pipeline

import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.relay.android.diagnostics.ForwardFlowLog
import io.github.magisk317.forward.engine.model.MsgInfo
import io.github.magisk317.forward.engine.model.Sender
import io.github.magisk317.forward.engine.sender.SenderType
import io.github.magisk317.forward.engine.service.SenderDispatchResult
import io.github.magisk317.forward.engine.service.SenderDispatcher

class DispatchExecutor(
    private val delegateProvider: () -> SenderDispatcher,
    private val maskEnabled: suspend () -> Boolean = { false },
) : SenderDispatcher {
    override suspend fun dispatchToSender(
        sender: Sender,
        msgInfo: MsgInfo,
        traceId: String?,
    ): SenderDispatchResult {
        val senderName = SenderType.displayName(sender.type, sender.name)
        XLog.d(message = "Dispatching to sender: id=%d, type=%d, name=%s", sender.id, sender.type, sender.name)
        ForwardFlowLog.d(traceId, "Dispatch sender start name=$senderName type=${sender.type}")
        return runCatching {
            val outbound = runCatching { OutboundContentMask.apply(msgInfo, maskEnabled()) }.getOrDefault(msgInfo)
            val delegate = delegateProvider()
            delegate.dispatchToSender(sender, outbound, traceId)
        }.fold(
            onSuccess = { result ->
                if (result.success) {
                    ForwardFlowLog.i(traceId, "Dispatch sender success name=${result.senderName}")
                } else {
                    ForwardFlowLog.w(traceId, "Dispatch sender failed name=${result.senderName} cause=${result.message}")
                }
                result
            },
            onFailure = { error ->
                val errorSummary = "${error.javaClass.simpleName}: ${error.message ?: "<empty>"}"
                ForwardFlowLog.e(traceId, "Dispatch sender failed name=$senderName cause=$errorSummary", error)
                SenderDispatchResult(sender.id, sender.type, senderName, false, errorSummary)
            },
        )
    }
}

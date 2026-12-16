package io.github.magisk317.relay.xp.hook.forward

import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Telephony
import androidx.core.os.BundleCompat
import io.github.magisk317.relay.hookentry.BuildConfig
import io.github.magisk317.relay.xp.HookTargetDiagnostics
import io.github.magisk317.relay.xp.hook.SmsForwardConvergence
import io.github.magisk317.relay.xpbridge.XpDispatchCoordinator
import io.github.magisk317.relay.xpbridge.XpPrefs
import io.github.magisk317.relay.xpbridge.XpSharedRuntimeGate
import io.github.magisk317.relay.xpbridge.SmsMsg
import io.github.magisk317.relay.xp.hook.code.ParsedCodeSmsForwarder
import io.github.magisk317.relay.xp.hook.code.action.impl.OperateSmsAction
import io.github.magisk317.relay.xp.hook.SmsHookDispatchGate
import io.github.magisk317.relay.xp.hook.PhoneHookTargetPackages
import io.github.magisk317.relay.xp.hook.helper.XinyiHookHostCapabilities
import io.github.magisk317.smscode.xposed.hook.telephony.SmsHookRuntimeSession
import io.github.magisk317.relay.xp.helper.ModuleConflictArbiter
import io.github.magisk317.relay.xp.helper.SmsCodeConflictNoticeHelper
import io.github.magisk317.xposed.contract.dedup.RecentEventDeduplicator
import io.github.magisk317.xposed.contract.dedup.CapturedEventDedupKeyFactory
import io.github.magisk317.xposed.contract.dedup.CapturedEventDedupSpec
import io.github.magisk317.smscode.runtime.verification.SmsIntentHookSupport
import io.github.magisk317.xposed.HookHelpers
import io.github.magisk317.xposed.BaseHook
import io.github.magisk317.xposed.HookEnv
import io.github.magisk317.smscode.xposed.hook.telephony.InboundSmsBlocker
import io.github.magisk317.xposed.LoadParam
import io.github.magisk317.xposed.MethodHook
import io.github.magisk317.xposed.MethodHookParam
import io.github.magisk317.xposed.logging.MagiskOtel
import io.github.magisk317.xposed.logging.StageEventEmitter
import io.github.magisk317.xposed.runtime.contract.logging.LogRoute
import io.github.magisk317.xposed.logging.XLog
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Method
import io.github.magisk317.smscode.runtime.verification.BoundedSmsRetryQueue
import java.util.concurrent.Executors

/**
 * Dedicated SMS forward hook (decoupled from SMS code pipeline).
 */
class SmsForwardHook : BaseHook() {
    private data class IncomingSmsDispatch(
        val intent: Intent,
        val action: String,
        val eventId: String,
        val pluginContext: Context,
        val phoneContext: Context,
    )

    private data class PreparedForwardDispatch(
        val dispatch: IncomingSmsDispatch,
        val dedupKey: String,
        val prepared: io.github.magisk317.relay.xpbridge.PreparedSmsHookDispatch,
    )

    private val smsOperationExecutor = Executors.newSingleThreadScheduledExecutor()
    private val blockedSmsRecovery = BoundedSmsRetryQueue(
        scheduler = smsOperationExecutor,
        onFinished = { eventId, reason, attempts ->
            XLog.w(
                message = "Blocked SMS recovery: event_id=%s result=%s attempts=%d",
                eventId,
                reason.name.lowercase(),
                attempts,
            )
        },
    )

    private val runtimeSession: SmsHookRuntimeSession = XinyiHookHostCapabilities.smsHookRuntimeSession
    private val inboundSmsBlocker = InboundSmsBlocker(SMS_HANDLER_CLASS)
    private val parsedCodeSmsForwarder = ParsedCodeSmsForwarder()
    private val blockHandler = SmsForwardBlockHandler(
        blacklistDeleteScheduler = ::scheduleBlacklistDelete,
        inboundBlocker = { inboundSmsHandler, receiver, reason, eventId ->
            inboundSmsBlocker.blockInboundSms(
                inboundSmsHandler = inboundSmsHandler,
                smsReceiver = receiver,
                reason = reason,
                eventId = eventId,
            )
        },
        parsedCodeForwarder = { pluginContext, phoneContext, smsMsg, intent, eventId ->
            blockedSmsRecovery.submit(eventId) {
                parsedCodeSmsForwarder.forwardIfCodeSms(pluginContext, phoneContext, smsMsg, intent, eventId)
            }
        },
    )
    @Volatile
    private var suppressionLogged = false

    override fun onLoadPackage(param: LoadParam) {
        XLog.withRoute(LogRoute.FORWARD.id) {
            onLoadPackageRouted(param)
        }
    }

    private fun onLoadPackageRouted(lpparam: LoadParam) {
        if (!PhoneHookTargetPackages.contains(lpparam.packageName)) return
        XLog.i("SmsForwardHook initializing")
        val classLoader = lpparam.classLoader
        try {
            hookConstructor(classLoader)
            hookDispatchIntent(classLoader)
            val handlerClass = runCatching { HookHelpers.findClass(SMS_HANDLER_CLASS, classLoader) }.getOrNull()
            val methodFound = handlerClass?.declaredMethods?.any { it.name == DISPATCH_INTENT_METHOD } == true
            XinyiHookHostCapabilities.recordHookInstall(
                context = null,
                hook = "sms_forward",
                status = when {
                    handlerClass == null -> "class_missing"
                    !methodFound -> "method_missing"
                    else -> "installed"
                },
                packageName = lpparam.packageName,
                processName = lpparam.processName.ifBlank { lpparam.packageName },
                detail = when {
                    handlerClass == null -> SMS_HANDLER_CLASS
                    !methodFound -> DISPATCH_INTENT_METHOD
                    else -> "installed"
                },
                verboseLogging = false,
            )
            emitRelay(
                result = "ok",
                reason = "installed",
                stage = "hook_install",
            )
        } catch (t: Throwable) {
            XLog.e(message = "SmsForwardHook init failed", t)
            XinyiHookHostCapabilities.recordHookInstall(
                context = null,
                hook = "sms_forward",
                status = "error",
                packageName = lpparam.packageName,
                processName = lpparam.processName.ifBlank { lpparam.packageName },
                detail = t.javaClass.simpleName,
                verboseLogging = false,
            )
            emitRelay(
                result = "error",
                reason = "install_failed",
                stage = "hook_install",
                statusOk = false,
                errorClass = t.javaClass.simpleName,
            )
        }
    }

    private fun hookConstructor(classLoader: ClassLoader) {
        XLog.i("SmsForwardHook: Hooking InboundSmsHandler constructor")
        val smsHandlerClazz = runCatching { HookHelpers.findClass(SMS_HANDLER_CLASS, classLoader) }.getOrNull() ?: return
        HookEnv.api.hookAllConstructors(smsHandlerClazz, ConstructorHook())
    }

    private fun hookDispatchIntent(classLoader: ClassLoader) {
        XLog.d("SmsForwardHook: Hooking dispatchIntent()")
        val inboundSmsHandlerClass = runCatching { HookHelpers.findClass(SMS_HANDLER_CLASS, classLoader) }.getOrNull() ?: run {
            XLog.e(message = "SmsForwardHook: Class not found: %s", SMS_HANDLER_CLASS)
            return
        }
        val exactMethod = inboundSmsHandlerClass.declaredMethods.firstOrNull { it.name == DISPATCH_INTENT_METHOD }
        if (exactMethod == null) {
            XLog.e(message = "SmsForwardHook: Method not found: %s in %s", DISPATCH_INTENT_METHOD, SMS_HANDLER_CLASS)
            return
        }
        HookEnv.api.hookMethod(exactMethod, DispatchIntentHook())
    }

    private inner class ConstructorHook : MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            XLog.withRoute(LogRoute.FORWARD.id) {
                runCatching { afterConstructorHandler(param) }
                    .onFailure { XLog.e(message = "SmsForwardHook constructor hook failed", it) }
            }
        }
    }

    private fun afterConstructorHandler(param: MethodHookParam) {
        val context = param.args.getOrNull(1) as? Context ?: return
        HookTargetDiagnostics.logInboundSmsRuntimeHitAtInfo(
            source = "SmsForwardHook#constructor",
            packageName = context.packageName,
            processName = context.applicationInfo?.processName ?: context.packageName,
        )
        val runtime = runtimeSession.initialize(context)
        if (runtime == null) {
            XLog.e("SmsForwardHook: plugin context is null after creation attempt")
            return
        }
        SmsCodeConflictNoticeHelper.initNotificationChannel(runtime.pluginContext, runtime.phoneContext)
        runtimeSession.recordHeartbeat("sms_forward_constructor")
        if (ModuleConflictArbiter.shouldSuppressByRelay(runtime.phoneContext, "SmsForwardHook#constructor")) {
            logSuppressedOnce("constructor")
        }
    }

    private inner class DispatchIntentHook : MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            XLog.w("SmsForwardHook: dispatchIntent hook ENTERED")
            XLog.withRoute(LogRoute.FORWARD.id) {
                runCatching { beforeDispatchIntentHandler(param) }
                    .onFailure { XLog.e(message = "SmsForwardHook dispatchIntent hook failed", it) }
            }
        }
    }

    private fun beforeDispatchIntentHandler(param: MethodHookParam) {
        runtimeSession.currentOrResolveWithFallback(param.thisObject)
        val dispatch = resolveIncomingSmsDispatch(param) ?: return
        if (shouldSkipDispatch(dispatch)) return
        val blockOutcome = blockHandler.handle(
            SmsForwardBlockHandler.Request(
                pluginContext = dispatch.pluginContext,
                phoneContext = dispatch.phoneContext,
                intent = dispatch.intent,
                eventId = dispatch.eventId,
                inboundSmsHandler = param.thisObject,
                hookArgs = param.args,
                methodReturnType = (param.method as? Method)?.returnType,
            ),
        )
        if (blockOutcome.shouldSetMethodResult) {
            param.result = blockOutcome.methodResult
        }
        if (blockOutcome.suppressForward) return
        val preparedDispatch = prepareForwardDispatch(dispatch) ?: return
        if (shouldSuppressDuplicateDispatch(preparedDispatch)) return
        dispatchPreparedForward(preparedDispatch)
    }

    private fun resolveIncomingSmsDispatch(param: MethodHookParam): IncomingSmsDispatch? {
        val intent = param.args.getOrNull(0) as? Intent ?: return null
        val action = intent.action

        // Android 17 (API 37) Impact:
        // - OTP messages (WebOTP format) are delayed by 3 hours for non-expected receivers
        // - This affects SMS_RECEIVED_ACTION broadcasts
        // - Xposed hooks may still receive the delayed broadcast
        // - Test on Android 17 to verify hook behavior
        if (action != Telephony.Sms.Intents.SMS_DELIVER_ACTION &&
            action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION
        ) {
            return null
        }
        // Dedup across DELIVER / RECEIVED for the same SMS: whichever action arrives
        // first gets processed; the other is silently skipped.
        val pduKey = buildPduFingerprintKey(intent)
        if (pduKey != null && recentActionDedup.shouldDrop(pduKey)) {
            XLog.i(
                message = "SmsForwardHook: skip redundant action=%s (same SMS already handled via other action)",
                action,
            )
            emitRelay(
                result = "skip",
                reason = "redundant_action",
                stage = "dedupe_action",
                eventId = XpDispatchCoordinator.ensureIncomingEventId(intent),
            )
            return null
        }
        val eventId = XpDispatchCoordinator.ensureIncomingEventId(intent)
        if (SmsForwardConvergence.wasParsedSmsForwardDispatched(intent)) {
            XLog.i(
                message = "SmsForwardHook skipped: parsed sms forward already dispatched. event_id=%s",
                eventId,
            )
            emitRelay(
                result = "skip",
                reason = "parsed_forwarded",
                stage = "forward_hook",
                eventId = eventId,
                eventIdPresent = true,
            )
            return null
        }
        val runtime = runtimeSession.recordHeartbeat("sms_forward_dispatch") ?: run {
            XLog.e(
                "SmsForwardHook: Context is null, skip. pluginContext=%s phoneContext=%s",
                null,
                null,
            )
            emitRelay(
                result = "error",
                reason = "context_null",
                stage = "forward_hook",
                eventId = eventId,
                eventIdPresent = true,
                statusOk = false,
            )
            return null
        }
        HookTargetDiagnostics.logInboundSmsRuntimeHitAtInfo(
            source = "SmsForwardHook#dispatchIntent",
            packageName = runtime.phoneContext.packageName,
            processName = runtime.phoneContext.applicationInfo?.processName ?: runtime.phoneContext.packageName,
            detail = "event_id=$eventId action=$action",
        )
        val hadSimRouting = SmsForwardSimRoutingResolver.readFromIntent(intent).hasValue()
        val resolvedRouting = SmsForwardSimRoutingResolver.ensureSimRoutingExtras(
            intent = intent,
            handler = param.thisObject,
            args = param.args,
        )
        if (!hadSimRouting && resolvedRouting?.hasValue() == true) {
            XLog.i(
                message = "SmsForwardHook inferred sim routing: event_id=%s sim_slot=%s sub_id=%s",
                eventId,
                resolvedRouting.simSlot?.toString() ?: "<none>",
                resolvedRouting.subId?.toString() ?: "<none>",
            )
        } else if (!hadSimRouting) {
            XLog.w(
                message = "SmsForwardHook sim routing unresolved: event_id=%s detail=%s",
                eventId,
                SmsForwardSimRoutingResolver.debugSnapshot(param.thisObject, param.args),
            )
        }
        return IncomingSmsDispatch(
            intent = intent,
            action = action,
            eventId = eventId,
            pluginContext = runtime.pluginContext,
            phoneContext = runtime.phoneContext,
        )
    }

    private fun shouldSkipDispatch(dispatch: IncomingSmsDispatch): Boolean {
        if (SmsIntentHookSupport.markDispatchHandled(dispatch.intent, dispatch.action, DISPATCH_HANDLER_KEY)) {
            XLog.w(
                message = "SmsForwardHook duplicate sms suppressed: event_id=%s action=%s source=intent_extra",
                dispatch.eventId,
                dispatch.action,
            )
            emitRelay(
                result = "skip",
                reason = "intent_extra_dedupe",
                stage = "dedupe_intent",
                eventId = dispatch.eventId,
                eventIdPresent = true,
            )
            return true
        }

        return when (
            SmsHookDispatchGate.evaluate(
                moduleEnabled = XpPrefs.isEnabled(dispatch.pluginContext),
                relayFeatureRequired = false,
                relayFeaturesEnabled = true,
                suppressedByRelay = ModuleConflictArbiter.shouldSuppressByRelay(
                    dispatch.phoneContext,
                    "SmsForwardHook#dispatchIntent",
                ),
            ).reason
        ) {
            SmsHookDispatchGate.BlockReason.MODULE_DISABLED -> {
                XLog.w(message = "SmsForwardHook: module disabled, skip forward. event_id=%s", dispatch.eventId)
                emitRelay(
                    result = "skip",
                    reason = "module_disabled",
                    stage = "forward_hook",
                    eventId = dispatch.eventId,
                    eventIdPresent = true,
                )
                true
            }

            SmsHookDispatchGate.BlockReason.RELAY_DISABLED -> {
                XLog.w(message = "SmsForwardHook: relay disabled, skip forward. event_id=%s", dispatch.eventId)
                emitRelay(
                    result = "skip",
                    reason = "relay_disabled",
                    stage = "forward_hook",
                    eventId = dispatch.eventId,
                    eventIdPresent = true,
                )
                true
            }

            SmsHookDispatchGate.BlockReason.CONFLICT_SUPPRESSED -> {
                logSuppressedOnce("dispatchIntent")
                SmsCodeConflictNoticeHelper.notifyConflictOnSms(
                    dispatch.pluginContext,
                    dispatch.phoneContext,
                    dispatch.eventId,
                    "SmsForwardHook#dispatchIntent",
                )
                emitRelay(
                    result = "skip",
                    reason = "conflict_suppressed",
                    stage = "forward_hook",
                    eventId = dispatch.eventId,
                    eventIdPresent = true,
                )
                true
            }

            else -> false
        }
    }

    private fun prepareForwardDispatch(dispatch: IncomingSmsDispatch): PreparedForwardDispatch? {
        val smsMsg = XpDispatchCoordinator.parseIncomingSms(dispatch.intent) ?: run {
            XLog.w(message = "SmsForwardHook: parse sms failed, skip. event_id=%s", dispatch.eventId)
            emitRelay(
                result = "skip",
                reason = "parse_failed",
                stage = "forward_hook",
                eventId = dispatch.eventId,
                eventIdPresent = true,
            )
            return null
        }
        if (smsMsg.sender.isNullOrBlank() || smsMsg.body.isNullOrBlank()) {
            XLog.w(message = "SmsForwardHook: empty sender/body, skip. event_id=%s", dispatch.eventId)
            emitRelay(
                result = "skip",
                reason = "empty_sender_or_body",
                stage = "forward_hook",
                eventId = dispatch.eventId,
                eventIdPresent = true,
            )
            return null
        }

        val prepared = runBlocking {
            XpDispatchCoordinator.prepareIngressSms(
                pluginContext = dispatch.pluginContext,
                phoneContext = dispatch.phoneContext,
                smsMsg = smsMsg,
                sourceIntent = dispatch.intent,
                eventId = dispatch.eventId,
            )
        } ?: run {
            XLog.w(
                message = "SmsForwardHook: empty sender/body after ingress adapter, skip. event_id=%s",
                dispatch.eventId,
            )
            emitRelay(
                result = "skip",
                reason = "ingress_prepare_null",
                stage = "forward_hook",
                eventId = dispatch.eventId,
                eventIdPresent = true,
            )
            return null
        }
        val messageType = prepared.messageType ?: run {
            XLog.w(message = "SmsForwardHook: ingress message type missing, skip. event_id=%s", dispatch.eventId)
            emitRelay(
                result = "skip",
                reason = "message_type_missing",
                stage = "forward_hook",
                eventId = dispatch.eventId,
                eventIdPresent = true,
            )
            return null
        }
        if (!XpPrefs.isMessageTypeEnabled(dispatch.pluginContext, messageType)) {
            XLog.w(
                message = "SmsForwardHook: message type disabled, skip. event_id=%s type=%s",
                dispatch.eventId,
                messageType.name.lowercase(),
            )
            emitRelay(
                result = "skip",
                reason = "message_type_disabled",
                stage = "forward_hook",
                eventId = dispatch.eventId,
                eventIdPresent = true,
                msgType = messageType.name.lowercase(),
            )
            return null
        }

        val resolvedSmsMsg = prepared.smsMsg
        return PreparedForwardDispatch(
            dispatch = dispatch,
            dedupKey = buildSmsDispatchDedupKey(
                sender = resolvedSmsMsg.sender,
                body = resolvedSmsMsg.body,
                timestamp = resolvedSmsMsg.date,
            ),
            prepared = prepared,
        )
    }

    private fun shouldSuppressDuplicateDispatch(preparedDispatch: PreparedForwardDispatch): Boolean {
        val dispatch = preparedDispatch.dispatch
        val sharedDedupClaim = XpSharedRuntimeGate.claimWithinWindow(
            context = dispatch.pluginContext,
            fileName = DISPATCH_DEDUP_FILE_NAME,
            key = preparedDispatch.dedupKey,
            windowMs = SMS_FORWARD_DEDUP_WINDOW_MS,
            maxEntries = MAX_DISPATCH_DEDUP_ENTRIES,
        )
        if (!sharedDedupClaim.claimed) {
            XLog.w(
                message = "SmsForwardHook duplicate sms suppressed: event_id=%s action=%s key=%s source=shared_store ageMs=%d",
                dispatch.eventId,
                dispatch.action,
                preparedDispatch.dedupKey,
                sharedDedupClaim.ageMs ?: -1L,
            )
            emitRelay(
                result = "skip",
                reason = "shared_store_dedupe",
                stage = "dedupe_shared",
                eventId = dispatch.eventId,
                eventIdPresent = true,
            )
            return true
        }
        if (recentSmsForward.shouldDrop(preparedDispatch.dedupKey)) {
            XLog.w(
                message = "SmsForwardHook duplicate sms suppressed: event_id=%s action=%s key=%s source=memory",
                dispatch.eventId,
                dispatch.action,
                preparedDispatch.dedupKey,
            )
            emitRelay(
                result = "skip",
                reason = "memory_dedupe",
                stage = "dedupe_memory",
                eventId = dispatch.eventId,
                eventIdPresent = true,
            )
            return true
        }
        return false
    }

    private fun dispatchPreparedForward(preparedDispatch: PreparedForwardDispatch) {
        val dispatch = preparedDispatch.dispatch
        val dispatchResult = XpDispatchCoordinator.dispatchPreparedSms(
            context = dispatch.pluginContext,
            prepared = preparedDispatch.prepared,
            sentFromUid = Process.myUid(),
        )
        val codePresent = preparedDispatch.prepared.smsMsg.smsCode?.isNotBlank() == true
        if (!dispatchResult.dispatched) {
            XLog.e(
                message = "SmsForwardHook: IPC token empty, skip forward. event_id=%s",
                dispatch.eventId,
            )
            emitRelay(
                result = "error",
                reason = "ipc_token_empty",
                stage = "forward_hook",
                eventId = dispatch.eventId,
                eventIdPresent = true,
                codePresent = codePresent,
                statusOk = false,
            )
            return
        }
        if (dispatchResult.bypassUsed) {
            XLog.w(
                message = "SmsForwardHook: IPC token empty, continue with receiver-side bypass. event_id=%s uid=%d",
                dispatch.eventId,
                Process.myUid(),
            )
        }
        XLog.i(
            message = "SmsForwardHook forwarded: event_id=%s code_present=%s tokenPresent=%s",
            dispatch.eventId,
            codePresent,
            dispatchResult.tokenPresent,
        )
        emitRelay(
            result = "ok",
            reason = if (dispatchResult.bypassUsed) "dispatched_bypass" else "dispatched",
            stage = "forward_hook",
            eventId = dispatch.eventId,
            eventIdPresent = true,
            codePresent = codePresent,
        )
    }

    private fun scheduleBlacklistDelete(pluginContext: Context, phoneContext: Context, smsMsg: SmsMsg) {
        smsOperationExecutor.execute {
            XLog.withRoute(LogRoute.FORWARD.id) {
                runCatching {
                    OperateSmsAction(
                        pluginContext,
                        phoneContext,
                        smsMsg,
                        OperateSmsAction.OP_DELETE,
                    ).call()
                }.onFailure {
                    XLog.w(message = "SmsForwardHook blacklist delete task failed: %s", it.message ?: "unknown")
                }
            }
        }
    }

    override fun onHotReloading() {
        blockedSmsRecovery.close()
        smsOperationExecutor.shutdownNow()
        runtimeSession.reset()
    }

    private fun buildSmsDispatchDedupKey(
        sender: String?,
        body: String?,
        timestamp: Long,
    ): String {
        return CapturedEventDedupKeyFactory.build(
            CapturedEventDedupSpec(
                eventId = "",
                sender = sender,
                body = body,
                timestamp = timestamp,
                msgType = SMS_MSG_TYPE,
                source = SMS_HOOK_SOURCE,
            ),
        )
    }


    private fun emitRelay(
        result: String,
        reason: String,
        stage: String,
        eventIdPresent: Boolean = false,
        codePresent: Boolean? = null,
        msgType: String? = null,
        statusOk: Boolean = true,
        errorClass: String? = null,
        eventId: String? = null,
    ) {
        val attrs = mutableMapOf(
            "result" to result,
            "duration_ms" to "0",
            "process" to "hook",
            "stage" to stage,
            "reason" to reason,
            "source" to SMS_HOOK_SOURCE,
            "msg_type" to SMS_MSG_TYPE,
        )
        if (eventIdPresent) {
            attrs["event_id_present"] = "true"
        }
        if (codePresent != null) {
            attrs["code_present"] = codePresent.toString()
        }
        if (!msgType.isNullOrBlank()) {
            attrs["msg_type"] = msgType
        }
        if (!errorClass.isNullOrBlank()) {
            attrs["error_class"] = errorClass
        }
        StageEventEmitter.emit(
            name = "sms.relay",
            result = attrs.getValue("result"),
            stage = attrs.getValue("stage"),
            reason = attrs.getValue("reason"),
            source = attrs.getValue("source"),
            msgType = attrs["msg_type"],
            eventId = eventId,
            eventIdPresent = eventIdPresent,
            statusOk = statusOk,
            extra = attrs.filterKeys { it !in setOf("result", "duration_ms", "process", "stage", "reason", "source", "msg_type", "event_id_present") },
        )
    }

    private fun logSuppressedOnce(stage: String) {
        if (suppressionLogged) return
        synchronized(this) {
            if (suppressionLogged) return
            XLog.w(
                message = "SmsForwardHook suppressed: reason=%s stage=%s package=%s",
                ModuleConflictArbiter.SUPPRESSION_REASON,
                stage,
                ModuleConflictArbiter.TARGET_RELAY_PACKAGE,
            )
            suppressionLogged = true
        }
    }

    /**
     * Build a fingerprint key from the raw SMS PDU bytes carried in the intent.
     * Two dispatchIntent calls (DELIVER + RECEIVED) for the same SMS carry
     * identical PDU payloads, so the key will match.
     */
    private fun buildPduFingerprintKey(intent: Intent): String? {
        val extras = intent.extras ?: return null
        val pdus = BundleCompat.getSerializable(extras, "pdus", Array<ByteArray>::class.java) ?: return null
        if (pdus.isEmpty()) return null
        var hash = INITIAL_PDU_FINGERPRINT_HASH
        for (pdu in pdus) {
            hash = PDU_FINGERPRINT_HASH_MULTIPLIER * hash + pdu.contentHashCode()
        }
        return "pdu:$hash"
    }

    companion object {
        private const val TELEPHONY_PACKAGE = "com.android.internal.telephony"
        private const val SMS_HANDLER_CLASS = "$TELEPHONY_PACKAGE.InboundSmsHandler"
        private const val DISPATCH_HANDLER_KEY = "sms_forward"
        private val SMSCODE_PACKAGE = BuildConfig.APPLICATION_ID
        private const val DISPATCH_INTENT_METHOD = "dispatchIntent"
        private const val SMS_MSG_TYPE = "sms"
        private const val SMS_HOOK_SOURCE = "sms_hook"
        private const val SMS_FORWARD_DEDUP_WINDOW_MS = 60_000L
        private const val DISPATCH_DEDUP_FILE_NAME = "sms_forward_dispatch_dedup"
        private const val MAX_DISPATCH_DEDUP_ENTRIES = 256
        private const val INITIAL_PDU_FINGERPRINT_HASH = 17
        private const val PDU_FINGERPRINT_HASH_MULTIPLIER = 31
        private val recentSmsForward = RecentEventDeduplicator(windowMs = SMS_FORWARD_DEDUP_WINDOW_MS)
        private val recentActionDedup = RecentEventDeduplicator(windowMs = SMS_FORWARD_DEDUP_WINDOW_MS)
    }
}

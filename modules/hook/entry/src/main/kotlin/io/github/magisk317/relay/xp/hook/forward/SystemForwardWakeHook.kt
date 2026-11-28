package io.github.magisk317.relay.xp.hook.forward

import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.UserHandle
import io.github.magisk317.forward.capture.SystemResurrectionCoordinator
import io.github.magisk317.forward.contract.ForwardBroadcastContract
import io.github.magisk317.relay.hookentry.BuildConfig
import io.github.magisk317.relay.xp.HookTargetDiagnostics
import io.github.magisk317.relay.xp.notification.RelayForwardDispatchConfig
import io.github.magisk317.xposed.BaseHook
import io.github.magisk317.xposed.HookHelpers
import io.github.magisk317.xposed.HookEnv
import io.github.magisk317.xposed.LoadParam
import io.github.magisk317.xposed.MethodHook
import io.github.magisk317.xposed.MethodHookParam
import io.github.magisk317.xposed.capability.runtime.CoreRuntime
import io.github.magisk317.xposed.logging.XLog

/**
 * Clears the module STOPPED bit before the SMS forward broadcast enters AMS dispatch.
 *
 * SmsForwardHook runs in the phone process and cannot call PackageManager's privileged
 * stopped-state API. This hook runs in system_server, so it performs the one privileged
 * operation at the broadcast queue boundary and then lets the original broadcast continue.
 */
class SystemForwardWakeHook : BaseHook() {
    private var hooked = false

    override fun deferUntilPackageReady(): Boolean = false

    override fun onLoadPackage(param: LoadParam) {
        if (param.packageName != ANDROID_PACKAGE || param.processName !in SYSTEM_PROCESSES) return
        if (hooked) return
        val queueClass = runCatching {
            HookHelpers.findClass("com.android.server.am.BroadcastQueueImpl", param.classLoader)
        }.getOrNull() ?: runCatching {
            HookHelpers.findClass("com.android.server.am.BroadcastQueue", param.classLoader)
        }.getOrNull() ?: run {
            XLog.w("SystemForwardWakeHook: broadcast queue class missing")
            return
        }
        val methods = queueClass.declaredMethods.filter { it.name == "enqueueBroadcastLocked" }
        if (methods.isEmpty()) {
            XLog.w("SystemForwardWakeHook: enqueueBroadcastLocked missing")
            return
        }
        methods.forEach { method ->
            HookEnv.api.hookMethod(
                method,
                object : MethodHook() {
                    override val stableId: String = "system_forward_wake.broadcast_enqueue"

                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val record = param.args.firstOrNull() ?: return
                        val intent = extractIntent(record) ?: return
                        if (!isTargetForward(intent)) return
                        wakeBeforeDispatch(intent, HookTargetDiagnostics.resolveProcessContext())
                    }
                },
            )
        }
        hooked = true
        XLog.w("SystemForwardWakeHook: hooked SMS forward broadcast enqueue")
    }

    private fun isTargetForward(intent: Intent): Boolean {
        if (intent.action != ForwardBroadcastContract.forwardAction(CoreRuntime.access.actionNamespace)) {
            return false
        }
        return intent.component?.packageName == BuildConfig.APPLICATION_ID
    }

    private fun wakeBeforeDispatch(intent: Intent, context: Context?) {
        val systemContext = context ?: return
        val eventId = intent.getStringExtra(ForwardBroadcastContract.EXTRA_EVENT_ID).orEmpty()
        val reason = "sms_forward_enqueue"
        val packageName = BuildConfig.APPLICATION_ID
        val user = runCatching {
            HookHelpers.callStaticMethod(UserHandle::class.java, "of", 0) as? UserHandle
        }.getOrNull() ?: return
        val stopped = SystemResurrectionCoordinator.isPackageStopped(systemContext, packageName, 0)
        if (!stopped) return
        val startedAt = System.nanoTime()
        val unstopped = SystemResurrectionCoordinator.clearPackageStoppedState(systemContext, packageName, 0)
        val warmed = SystemResurrectionCoordinator.wakeRecoveryService(
            systemContext = systemContext,
            modulePackage = packageName,
            serviceClassName = RelayForwardDispatchConfig.RECOVERY_SERVICE_CLASS,
            userHandle = user,
            reason = reason,
            eventId = eventId,
            token = RelayForwardDispatchConfig.dispatcher.readIpcToken(),
        )
        XLog.w(
            message = "SystemForwardWakeHook: sms forward recovery event=%s stopped=%s unstopped=%s warmed=%s elapsedMs=%d callerUid=%d",
            eventId,
            stopped,
            unstopped,
            warmed,
            (System.nanoTime() - startedAt) / NANOSECONDS_PER_MILLISECOND,
            Process.myUid(),
        )
    }

    private fun extractIntent(record: Any): Intent? {
        if (record is Intent) return record
        return runCatching { HookHelpers.getObjectField(record, "intent") as? Intent }.getOrNull()
            ?: runCatching { HookHelpers.callMethod(record, "getIntent") as? Intent }.getOrNull()
    }

    private companion object {
        const val ANDROID_PACKAGE = "android"
        const val NANOSECONDS_PER_MILLISECOND = 1_000_000L
        val SYSTEM_PROCESSES = setOf("system", "system_server", "android")
    }
}

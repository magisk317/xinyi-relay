package io.github.magisk317.relay.service

import io.github.magisk317.relay.android.platform.compat.PlatformCompat
import io.github.magisk317.smscode.runtime.common.prefs.AppPreferencesDataStore
import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.smscode.runtime.verification.AutoInputExecutionOrchestrator
import io.github.magisk317.relay.receiver.AutoInputActions
import io.github.magisk317.relay.contract.constant.RelayPrefConst
import io.github.magisk317.xposed.runtime.contract.autoinput.AutoInputFallbackPolicy
import io.github.magisk317.smscode.runtime.verification.AutoInputAccessibilityNodeHelper
import io.github.magisk317.smscode.runtime.verification.AutoInputAccessibilityNodeHelper.Result as AutoInputResult
import io.github.magisk317.smscode.runtime.verification.AutoInputAccessibilityRequestHandler
import io.github.magisk317.xposed.logging.MagiskOtel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class AutoInputAccessibilityService : AccessibilityService() {

    private var receiverRegistered = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private val autoInputReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            AutoInputAccessibilityRequestHandler.handle(
                serviceContext = this@AutoInputAccessibilityService,
                receiver = this,
                intent = intent,
                expectedAction = AutoInputActions.requestAction,
                resultAction = AutoInputActions.resultAction,
                packageName = packageName,
                performAutoInput = { request -> handleAutoInput(request.code, request.autoEnter) },
            )
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        registerAutoInputReceiver()
        XLog.w("Accessibility auto input service connected")
        emitA11y(stage = "connected")
    }

    override fun onDestroy() {
        unregisterAutoInputReceiver()
        serviceScope.cancel()
        XLog.w("Accessibility auto input service destroyed")
        emitA11y(stage = "destroy")
        super.onDestroy()
    }

    private fun registerAutoInputReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(AutoInputActions.requestAction).apply {
            priority = RECEIVER_PRIORITY_ACCESSIBILITY
        }
        ContextCompat.registerReceiver(this, autoInputReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    private fun unregisterAutoInputReceiver() {
        if (!receiverRegistered) return
        try {
            unregisterReceiver(autoInputReceiver)
        } catch (t: IllegalArgumentException) {
            XLog.w("Failed to unregister auto input receiver: " + t.message)
        }
        receiverRegistered = false
    }

    private val autoInputOrchestrator =
        AutoInputExecutionOrchestrator(
            maxAttempts = MAX_WINDOW_SETTLE_ATTEMPTS,
            retryDelayMs = WINDOW_SETTLE_RETRY_DELAY_MS,
            sleeper = SystemClock::sleep,
        )

    private fun handleAutoInput(code: String, autoEnter: Boolean): AutoInputResult {
        val homePackages = resolveHomePackages()
        val targetPackageHint = resolveTargetPackageHint()
        return autoInputOrchestrator.execute(
            perform = { attempt ->
                val result = performAutoInput(code, autoEnter)
                val shouldRetryAccessibility = AutoInputFallbackPolicy.shouldRetryAccessibilityResult(
                    success = result.success,
                    reason = result.reason,
                    windowPackage = result.windowPackage,
                    modulePackage = packageName,
                    homePackages = homePackages,
                )
                if (attempt < MAX_WINDOW_SETTLE_ATTEMPTS - 1 && shouldRetryAccessibility) {
                    XLog.w(
                        message = "Accessibility auto input retry: attempt=%d reason=%s windowPkg=%s targetPkg=%s",
                        attempt + 2,
                        result.reason,
                        result.windowPackage.ifBlank { "<none>" },
                        targetPackageHint.orEmpty().ifBlank { "<none>" },
                    )
                }
                result
            },
            shouldRetry = { result ->
                shouldWaitForTargetWindow(result, targetPackageHint) || AutoInputFallbackPolicy.shouldRetryAccessibilityResult(
                    success = result.success,
                    reason = result.reason,
                    windowPackage = result.windowPackage,
                    modulePackage = packageName,
                    homePackages = homePackages,
                )
            },
        )
    }

    private fun performAutoInput(
        code: String,
        autoEnter: Boolean,
    ): AutoInputResult {
        return AutoInputAccessibilityNodeHelper.performAutoInput(rootInActiveWindow, code, autoEnter)
    }
    private fun shouldWaitForTargetWindow(
        result: AutoInputResult,
        targetPackageHint: String?,
    ): Boolean {
        if (result.success) return false
        val target = targetPackageHint.orEmpty()
        if (target.isBlank()) return false
        val current = result.windowPackage
        if (current.isBlank()) return false
        if (current == target) return false
        return current == packageName
    }

    private fun resolveTargetPackageHint(): String? {
        return runCatching {
            packageManager.getLaunchIntentForPackage(packageName)
            val recents = getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            recents?.runningAppProcesses
                ?.firstOrNull { it.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND }
                ?.pkgList
                ?.firstOrNull { it.isNotBlank() && it != packageName }
        }.getOrNull()
    }

    private fun resolveHomePackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return runCatching {
            val infos = PlatformCompat.queryIntentActivities(
                packageManager,
                intent,
                PackageManager.MATCH_DEFAULT_ONLY,
            )
            infos.mapNotNull { it.activityInfo?.packageName?.takeIf(String::isNotBlank) }.toSet()
        }.getOrDefault(emptySet())
    }


    private fun emitA11y(stage: String, result: String = "ok", statusOk: Boolean = true) {
        MagiskOtel.event(
            name = "a11y.service",
            attributes = mapOf(
                "result" to result,
                "duration_ms" to "0",
                "process" to "app",
                "stage" to stage,
            ),
            statusOk = statusOk,
        )
    }

    private companion object {
        private const val RECEIVER_PRIORITY_ACCESSIBILITY = -500
        private const val MAX_WINDOW_SETTLE_ATTEMPTS = 6
        private const val WINDOW_SETTLE_RETRY_DELAY_MS = 200L
    }
}

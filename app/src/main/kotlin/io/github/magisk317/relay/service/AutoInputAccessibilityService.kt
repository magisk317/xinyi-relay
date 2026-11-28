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

    private val autoInputReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!isMobileAutomationAllowed()) {
                XLog.i("Mobile entitlement gate skipped accessibility auto-input")
                return
            }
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private fun registerAutoInputReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(AutoInputActions.requestAction).apply {
            priority = RECEIVER_PRIORITY_ACCESSIBILITY
        }
        ContextCompat.registerReceiver(
            this,
            autoInputReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun unregisterAutoInputReceiver() {
        if (!receiverRegistered) return
        runCatching { unregisterReceiver(autoInputReceiver) }
            .onFailure { error ->
                // Unregistering a receiver that the system already dropped is not fatal, but it is
                // worth a line of log: the flag below is cleared either way.
                XLog.w(message = "unregistering the auto-input receiver failed: ${error.message}", error)
            }
        receiverRegistered = false
    }

    private fun handleAutoInput(
        code: String,
        autoEnter: Boolean,
    ): AutoInputResult {
        if (!isMobileAutomationAllowed()) {
            XLog.i("Mobile entitlement gate skipped accessibility execution")
            return AutoInputResult(false, "none", "mobile_entitlement", packageName)
        }
        val homePackages = resolveHomePackages()
        val targetPackageHint = resolveTargetPackageHint()
        return autoInputOrchestrator.execute(
            perform = { attempt ->
                val result = performAutoInput(code, autoEnter)
                if (attempt < MAX_WINDOW_SETTLE_ATTEMPTS - 1 &&
                    AutoInputFallbackPolicy.shouldRetryAccessibilityResult(
                        success = result.success,
                        reason = result.reason,
                        windowPackage = result.windowPackage,
                        modulePackage = packageName,
                        homePackages = homePackages,
                    )
                ) {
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
                shouldWaitForTargetWindow(
                    result = result,
                    targetPackageHint = targetPackageHint,
                ) ||
                AutoInputFallbackPolicy.shouldRetryAccessibilityResult(
                    success = result.success,
                    reason = result.reason,
                    windowPackage = result.windowPackage,
                    modulePackage = packageName,
                    homePackages = homePackages,
                )
            },
        )
    }

    private val autoInputOrchestrator =
        AutoInputExecutionOrchestrator(
            maxAttempts = MAX_WINDOW_SETTLE_ATTEMPTS,
            retryDelayMs = WINDOW_SETTLE_RETRY_DELAY_MS,
            sleeper = SystemClock::sleep,
        )

    private fun performAutoInput(
        code: String,
        autoEnter: Boolean,
    ): AutoInputResult {
        return AutoInputAccessibilityNodeHelper.performAutoInput(rootInActiveWindow, code, autoEnter)
    }

    private fun isMobileAutomationAllowed(): Boolean =
        io.github.magisk317.uikit.entitlement.MobileGate.isAutomationAllowed(
            io.github.magisk317.relay.BuildConfig.ENABLE_MOBILE_ENTITLEMENT,
        ) {
            AppPreferencesDataStore.getBoolean(
                applicationContext,
                RelayPrefConst.KEY_MOBILE_ENTITLEMENT_AUTOMATION_ALLOWED,
                RelayPrefConst.DEFAULT_MOBILE_ENTITLEMENT_AUTOMATION_ALLOWED,
            )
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

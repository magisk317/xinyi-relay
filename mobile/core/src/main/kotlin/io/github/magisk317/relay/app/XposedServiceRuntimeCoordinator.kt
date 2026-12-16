package io.github.magisk317.relay.app

import android.app.Application
import android.content.SharedPreferences
import io.github.magisk317.relay.android.common.utils.RelayLogger
import io.github.magisk317.xposed.runtime.state.FrameworkRead
import io.github.magisk317.xposed.runtime.state.RuntimeStateStore
import io.github.magisk317.smscode.runtime.common.prefs.AppPreferencesDataStore
import io.github.magisk317.relay.android.prefs.HookPreferenceMirror
import io.github.magisk317.relay.contract.constant.RelayPrefConst as PrefConst
import io.github.magisk317.relay.feature.mode.XposedRuntimeState
import io.github.magisk317.xposed.runtime.contract.logging.LogRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.magisk317.xposed.logging.MagiskLogPolicy
import io.github.magisk317.xposed.logging.MagiskOtel

object XposedServiceRuntimeCoordinator {
    private const val REMOTE_PREFS_MAX_BIND_PUBLISH_ATTEMPTS = 3
    private const val REMOTE_PREFS_RETRY_BASE_DELAY_MS = 250L

    fun handleServiceBound(
        application: Application,
        applicationScope: CoroutineScope,
        remotePrefsProvider: (() -> SharedPreferences?)?,
        frameworkName: String?,
        frameworkVersion: String?,
        frameworkRead: FrameworkRead,
    ): Boolean {
        AppPreferencesDataStore.setRemotePrefsProvider(remotePrefsProvider)
        val pending = AppPreferencesDataStore.hasPendingRemotePrefsPublish()
        applicationScope.launch {
            var published = false
            for (attempt in 0 until REMOTE_PREFS_MAX_BIND_PUBLISH_ATTEMPTS) {
                published = HookPreferenceMirror.publish(application)
                if (published) break
                if (attempt < REMOTE_PREFS_MAX_BIND_PUBLISH_ATTEMPTS - 1) {
                    delay(REMOTE_PREFS_RETRY_BASE_DELAY_MS * (attempt + 1))
                }
            }
            if (published) {
                if (pending) {
                    RelayLogger.i(LogRoute.APP, "RemotePrefs sync pending before bind; published after bind")
                }
            } else {
                RelayLogger.w(
                    LogRoute.APP,
                    "RemotePrefs sync failed after bind retries=%d",
                    REMOTE_PREFS_MAX_BIND_PUBLISH_ATTEMPTS,
                )
            }
        }
        val verboseLogEnabled = readVerboseLogMode(application)
        RuntimeStateStore.setRuntimeConnected(true)
        RuntimeStateStore.recordServiceBind(
            context = application,
            frameworkName = frameworkName ?: "unknown",
            frameworkVersion = frameworkVersion ?: "unknown",
            verboseLogging = verboseLogEnabled,
        )
        RelayLogger.i(
            LogRoute.APP,
            "Xposed service connected: framework=%s version=%s",
            frameworkName ?: "unknown",
            frameworkVersion ?: "unknown",
        )
        MagiskOtel.event(
            name = "hook.service",
            attributes = mapOf(
                "result" to "ok",
                "duration_ms" to "0",
                "process" to "app",
                "stage" to "bound",
                "reason" to (frameworkName ?: "unknown"),
            ),
            statusOk = true,
        )
        return XposedRuntimeState.refresh(application, frameworkRead)
    }

    fun handleServiceDied(application: Application, frameworkRead: FrameworkRead): Boolean {
        AppPreferencesDataStore.setRemotePrefsProvider(null)
        RuntimeStateStore.setRuntimeConnected(false)
        RuntimeStateStore.recordServiceDied(
            context = application,
            verboseLogging = readVerboseLogMode(application),
        )
        RelayLogger.w(LogRoute.APP, "Xposed service disconnected")
        MagiskOtel.event(
            name = "hook.service",
            attributes = mapOf(
                "result" to "ok",
                "duration_ms" to "0",
                "process" to "app",
                "stage" to "died",
            ),
            statusOk = true,
        )
        return XposedRuntimeState.refresh(application, frameworkRead)
    }

    fun logRegistrationFailure(throwable: Throwable) {
        RelayLogger.w(LogRoute.APP, "Failed to register Xposed service listener: %s", throwable.message ?: "unknown")
        val attrs = mutableMapOf(
            "result" to "error",
            "duration_ms" to "0",
            "process" to "app",
            "stage" to "register",
            "reason" to "register_failed",
            "error_class" to throwable.javaClass.simpleName,
        )
        MagiskOtel.event(name = "hook.service", attributes = attrs, statusOk = false)
    }

    private fun readVerboseLogMode(application: Application): Boolean =
        MagiskLogPolicy.current().verboseLogging

}

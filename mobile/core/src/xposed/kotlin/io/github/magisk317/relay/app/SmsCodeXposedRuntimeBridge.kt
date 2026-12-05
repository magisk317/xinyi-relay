package io.github.magisk317.relay.app

import io.github.magisk317.relay.android.diagnostics.RuntimeDiagnosticsBridge
import android.content.Context
import android.os.Build
import io.github.magisk317.relay.android.common.utils.SensitiveLogPolicy
import io.github.magisk317.smscode.runtime.common.diagnostics.RuntimeLogStore
import io.github.magisk317.relay.receiver.AutoInputActions
import io.github.magisk317.xposed.capability.runtime.CoreHookPolicy
import io.github.magisk317.xposed.capability.runtime.CoreHookPolicyHolder
import io.github.magisk317.xposed.capability.runtime.CoreLogSink
import io.github.magisk317.xposed.capability.runtime.CoreLogSinkHolder
import io.github.magisk317.xposed.capability.runtime.CoreRuntime
import io.github.magisk317.xposed.capability.runtime.CoreRuntimeAccess
import io.github.magisk317.relay.android.otel.MagiskOtelBootstrap
import io.github.magisk317.xposed.logging.MagiskOtel
import io.github.magisk317.xposed.logging.MagiskLogPolicy
import io.github.magisk317.xposed.logging.AnonymousInstallationId

object SmsCodeXposedRuntimeBridge {
    fun install(
        shouldSuppressSystemHooks: (Context?, String) -> Boolean,
    ) {
        // Hook process: default ON (release pref default true). Prefer prefs when readable.
        val hookContext = runCatching {
            Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication")
                .invoke(null) as? Context
        }.getOrNull()
        val otelEnabled = if (hookContext != null) {
            MagiskOtelBootstrap.isEnabled(hookContext)
        } else {
            MagiskOtelBootstrap.isEffectivelyEnabled(userPrefEnabled = true)
        }
        MagiskOtel.configureIfAbsent(
            MagiskOtel.Config(
                enabled = otelEnabled,
                serviceName = "xinyi-relay",
                serviceVersion = io.github.magisk317.relay.mobile.core.BuildConfig.VERSION_NAME,
                serviceCommit = io.github.magisk317.relay.mobile.core.BuildConfig.COMMIT_HASH,
                projectId = "84113188",
                projectName = "xinyi-relay",
                environment = if (io.github.magisk317.relay.runtime.BuildConfig.DEBUG) "debug"
        else if (io.github.magisk317.relay.runtime.BuildConfig.IS_CI_BUILD) "ci" else "release",
                serviceInstanceId = hookContext?.let {
                    io.github.magisk317.relay.android.prefs.PrefsReader.installationId(it)
                }.orEmpty(),
                suppressedResultValues = MagiskOtelBootstrap.SUPPRESSED_RESULT_VALUES,
                deviceAttributes =
                    mapOf(
                        "device.manufacturer" to Build.MANUFACTURER,
                        "device.model" to Build.MODEL,
                        "os.name" to "android",
                        "os.version" to Build.VERSION.RELEASE,
                        "os.api_level" to Build.VERSION.SDK_INT.toString(),
                        // Lets the cloud side split play from sideload installs,
                        // which share version and commit.
                        "distribution.channel" to if (io.github.magisk317.relay.mobile.core.BuildConfig.HAS_BILLING) "play" else "sideload",
                    ),
            ),
        )
        CoreRuntime.install(object : CoreRuntimeAccess {
            override val logTag: String = io.github.magisk317.relay.runtime.BuildConfig.LOG_TAG
            override val logLevel: Int = io.github.magisk317.relay.runtime.BuildConfig.LOG_LEVEL
            override val logToXposed: Boolean = io.github.magisk317.relay.runtime.BuildConfig.LOG_TO_XPOSED
            override val debug: Boolean = io.github.magisk317.relay.runtime.BuildConfig.DEBUG
            override val applicationId: String = io.github.magisk317.relay.runtime.BuildConfig.APPLICATION_ID
            override val actionNamespace: String = AutoInputActions.ACTION_NAMESPACE
        })
        if (MagiskLogPolicy.current().loggingEnabled) {
            CoreLogSinkHolder.install(object : CoreLogSink {
                override fun append(
                    priority: Int,
                    tag: String,
                    message: String,
                    force: Boolean,
                    route: String?,
                    sensitive: Boolean,
                    throwableText: String?,
                ) {
                    val safeMessage = if (sensitive) SensitiveLogPolicy.sanitizeLogMessage(message) else message
                    RuntimeDiagnosticsBridge.ensureInstalled()
                    RuntimeLogStore.append(priority, tag, safeMessage, force, route, throwableText)
                }
            })
        }
        CoreHookPolicyHolder.install(object : CoreHookPolicy {
            override fun shouldSuppressSystemHooks(context: Context?, source: String): Boolean {
                return shouldSuppressSystemHooks(context, source)
            }
        })
    }
}

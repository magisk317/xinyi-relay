package io.github.magisk317.relay.app

import io.github.magisk317.relay.android.diagnostics.RuntimeDiagnosticsBridge
import io.github.magisk317.relay.android.common.utils.SensitiveLogPolicy
import android.app.Application
import android.content.Context
import io.github.magisk317.relay.analytics.AnalyticsTracker
import io.github.magisk317.smscode.runtime.common.diagnostics.RuntimeLogStore
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.xposed.logging.MagiskLogPolicy
import io.github.magisk317.relay.android.platform.sender.SenderLogBridge
import io.github.magisk317.relay.android.platform.sender.SenderRuntimeBridge
import io.github.magisk317.relay.bootstrap.RuntimeDependencies
import io.github.magisk317.relay.di.RuntimeDependenciesImpl
import org.koin.core.context.GlobalContext
import timber.log.Timber
import io.github.magisk317.forward.runtime.ingress.ForwardIngressEnvironment
import io.github.magisk317.relay.platform.ipc.RelayForwardIngressEnvironment
import io.github.magisk317.relay.platform.ipc.ForwardDatabaseBootstrapper
import io.github.magisk317.relay.platform.messageplane.MessagePlaneRealtimeBootstrap
import io.github.magisk317.relay.platform.messageplane.MessagePlaneRuntimeBootstrap
import io.github.magisk317.relay.platform.messageplane.MessagePluginLoader
import io.github.magisk317.relay.platform.plugin.RelayMarketCatalogSource
import io.github.magisk317.relay.platform.plugin.RelayPluginAdapters

object AppInfrastructureCoordinator {
    fun initialize(
        application: Application,
        shouldSuppressSystemHooks: (Context?, String) -> Boolean,
    ) {
        // Bridge Koin singletons into :runtime via the RuntimeDependencies interface,
        // so :runtime callers can resolve dependencies without importing Koin directly.
        RuntimeDependencies.register(RuntimeDependenciesImpl(GlobalContext.get()))
        ForwardIngressEnvironment.register(RelayForwardIngressEnvironment(application))
        ForwardDatabaseBootstrapper.scheduleLegacyImport(application)
        AnalyticsTracker.init(application)
        SenderRuntimeBridge.install(application)
        // Message-plane capability bundle: the manifest-registered UnifiedPush
        // receiver resolves everything through MessagePlaneBridge.
        MessagePlaneRuntimeBootstrap.install(application)
        // Load a previously downloaded message-plane plugin, if any (never
        // downloads on its own; installs are user-triggered from settings).
        MessagePluginLoader.init(application)
        // Publish the plugin-center catalog on top of the loader faces that are
        // already resident; adapters resolve their face per snapshot, so later
        // flavor-specific registrations are still picked up.
        RelayPluginAdapters.install()
        // Hosted plugin marketplace: a background fetch publishes sanitized
        // listings on RelayMarketBridge; failures keep the catalog empty and the
        // loaders on their compile-time pins.
        RelayMarketCatalogSource.install()
        // A-leg realtime loop: idle-polls until a backend URL and device token
        // exist, so starting unconditionally is harmless.
        MessagePlaneRealtimeBootstrap.start(application)
        val logPolicy = MagiskLogPolicy.current()
        RuntimeDiagnosticsBridge.ensureInstalled()
        if (logPolicy.loggingEnabled) {
            RuntimeLogStore.initialize(application, enableDetailedLogs = logPolicy.verboseLogging)
            SenderLogBridge.install()
            io.github.magisk317.xposed.logging.XLog.configure(
                tag = io.github.magisk317.relay.android.BuildConfig.LOG_TAG,
                logLevel = io.github.magisk317.relay.android.BuildConfig.LOG_LEVEL,
                logToXposed = io.github.magisk317.relay.android.BuildConfig.LOG_TO_XPOSED,
            )
            installVerificationLogSink()
        }
        SmsCodeXposedRuntimeBridge.install(shouldSuppressSystemHooks)
        if (io.github.magisk317.relay.runtime.BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
    }

    private fun installVerificationLogSink() {
        io.github.magisk317.xposed.logging.XLog.install(
            io.github.magisk317.xposed.logging.LogSink { event ->
                val safeMessage = if (event.sensitive) {
                    SensitiveLogPolicy.sanitizeLogMessage(event.message)
                } else {
                    event.message
                }
                RuntimeDiagnosticsBridge.ensureInstalled()
                RuntimeLogStore.append(event.priority, event.tag, safeMessage, event.force, event.route)
            },
        )
    }
}

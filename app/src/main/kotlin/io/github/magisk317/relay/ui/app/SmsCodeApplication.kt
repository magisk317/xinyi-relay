package io.github.magisk317.relay.ui.app

import io.github.magisk317.smscode.runtime.common.diagnostics.RuntimeCrashLogs
import io.github.magisk317.smscode.runtime.common.prefs.AppPreferencesDataStore
import io.github.magisk317.relay.android.prefs.RelayPreferenceHooks
import io.github.magisk317.xposed.logging.MagiskLogPolicy
import android.app.Application
import io.github.magisk317.relay.BuildConfig
import io.github.magisk317.relay.app.AppInitializer
import io.github.magisk317.relay.app.InfrastructureInitializer
import io.github.magisk317.relay.di.appDependencyModule
import io.github.magisk317.relay.di.billingModule
import io.github.magisk317.relay.di.coreModule
import io.github.magisk317.relay.di.uiModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.android.getKoin
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin

class SmsCodeApplication : Application() {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Before anything logs or crashes: the policy decides both redaction and how much a
        // bundle collects, and the crash writer has to be in place to catch the rest of startup.
        MagiskLogPolicy.install(
            // -PminifyDebug makes the debug variant non-debuggable, which clears
            // BuildConfig.DEBUG; the build type still identifies the capture channel.
            isDiagnosticBuild = BuildConfig.DEBUG || BuildConfig.IS_CI_BUILD || BuildConfig.BUILD_TYPE == "debug",
        )
        RuntimeCrashLogs.install(this)
        AppPreferencesDataStore.install(RelayPreferenceHooks)

        startKoin {
            if (MagiskLogPolicy.current().loggingEnabled) androidLogger()
            androidContext(this@SmsCodeApplication)
            modules(coreModule, billingModule, uiModule, appDependencyModule)
        }

        val koin = getKoin()
        // Register the Xposed listener first so the work mode can settle before the remaining initializers run.
        XposedServiceBridge.initialize(this, applicationScope)
        koin.get<InfrastructureInitializer>().init(this)
        val initializers = koin.getAll<AppInitializer>().filterNot { it is InfrastructureInitializer }
        initializers.forEach { it.init(this) }
    }
}

package io.github.magisk317.relay.app

import io.github.magisk317.relay.android.platform.compat.PlatformCompat
import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import io.github.magisk317.relay.android.common.utils.RelayLogger
import io.github.magisk317.relay.bootstrap.RuntimeGraph
import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.SenderSubscription
import io.github.magisk317.forward.engine.service.AppConfigRepository
import io.github.magisk317.xposed.runtime.contract.logging.LogRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ConfigDiagnosticsInitializer : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun init(application: Application) {
        AppInitExecution.runWhenUserUnlocked(application, scope, "ConfigDiagnosticsInitializer") {
            val runtimeGraph = RuntimeGraph.from(application)
            logInstallSnapshot(application)
            logLocalConfigSummary(runtimeGraph.configRepository, runtimeGraph)
        }
    }

    private suspend fun logLocalConfigSummary(
        configRepository: AppConfigRepository,
        runtimeGraph: RuntimeGraph,
    ) {
        val senders = configRepository.getAllSenders()
        val rules = configRepository.getAllRules()
        val smsRules = configRepository.getAllSmsCodeRules()
        val forwardingApps = configRepository.getAllAppInfo().count { it.sourceMode == AppSourceMode.ENABLED }
        val notifyRoutes = runtimeGraph.forwardDatabase.forwardRouteRuleDao().all().size
        val forwardFilters = runtimeGraph.forwardDatabase.forwardFilterRuleDao().all().size
        val enabledSenders = senders.count { it.status == 1 }
        val appNotifyEnabledSenders = senders.count {
            it.status == 1 && SenderSubscription.APP_NOTIFY in it.subscriptions
        }

        RelayLogger.i(
            LogRoute.APP,
            "Local config summary: senders=%d enabledSenders=%d " +
                "appNotifyEnabledSenders=%d legacyRules=%d smsRules=%d " +
                "notifyRoutes=%d forwardFilters=%d forwardingApps=%d",
            senders.size,
            enabledSenders,
            appNotifyEnabledSenders,
            rules.size,
            smsRules.size,
            notifyRoutes,
            forwardFilters,
            forwardingApps,
        )
    }

    private fun logInstallSnapshot(application: Application) {
        val packageInfo = runCatching { getSelfPackageInfo(application) }.getOrNull() ?: return
        RelayLogger.i(
            LogRoute.APP,
            "Install snapshot: package=%s firstInstall=%d lastUpdate=%d sourceDir=%s",
            application.packageName,
            packageInfo.firstInstallTime,
            packageInfo.lastUpdateTime,
            application.applicationInfo.sourceDir,
        )
    }

    private fun getSelfPackageInfo(application: Application): PackageInfo =
        PlatformCompat.getPackageInfo(application.packageManager, application.packageName)
}

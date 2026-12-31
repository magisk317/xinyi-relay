package io.github.magisk317.relay.app

import io.github.magisk317.relay.android.diagnostics.RuntimeDiagnosticsBridge
import android.app.Application
import io.github.magisk317.relay.android.common.utils.RelayLogger
import io.github.magisk317.relay.bootstrap.RuntimeGraph
import io.github.magisk317.relay.contract.constant.RelayPrefConst as PrefConst
import io.github.magisk317.smscode.runtime.common.diagnostics.RuntimeLogStore
import io.github.magisk317.relay.android.prefs.HookPreferenceMirror
import io.github.magisk317.xposed.runtime.contract.logging.LogRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.magisk317.xposed.logging.MagiskLogPolicy

class DataStoreSyncInitializer : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun init(application: Application) {
        AppInitExecution.runWhenUserUnlocked(application, scope, "DataStoreSyncInitializer") {
            val preferenceDataSource = RuntimeGraph.from(application).preferenceDataSource
            LegacyShortCodeBypassMigration.migrate(application, preferenceDataSource)
            HookPreferenceMirror.publish(application)

            val policy = MagiskLogPolicy.current()
            val logRetentionDays = MagiskLogPolicy.retentionDays(
                preferenceDataSource.getInt(
                    PrefConst.KEY_RUNTIME_LOG_RETENTION_DAYS,
                    PrefConst.RUNTIME_LOG_RETENTION_DAYS_DEFAULT,
                ),
            )
            RuntimeDiagnosticsBridge.ensureInstalled()
            RuntimeLogStore.setEnabled(policy.verboseLogging)
            RuntimeLogStore.setRetentionDays(logRetentionDays)
            RelayLogger.w(
                LogRoute.APP,
                "Diag runtime log config: verbose=%s sanitized=%s retentionDays=%d",
                policy.verboseLogging,
                policy.sanitizesText,
                logRetentionDays,
            )
        }
    }
}

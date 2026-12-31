package io.github.magisk317.relay.receiver

import android.content.Context
import android.content.Intent
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.relay.bootstrap.RuntimeGraph
import io.github.magisk317.relay.contract.constant.RelayPrefConst as PrefConst
import io.github.magisk317.relay.domain.system.RuntimeSettingsCache
import io.github.magisk317.smscode.runtime.common.autoinput.AutoInputResultProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object AutoInputResultHandler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val action: String
        get() = AutoInputActions.resultAction

    fun handle(context: Context, intent: Intent, onComplete: () -> Unit = {}) {
        scope.launch {
            try {
                handleOnWorker(context, intent)
            } finally {
                onComplete()
            }
        }
    }

    private suspend fun handleOnWorker(context: Context, intent: Intent) {
        val deps = RuntimeGraph.from(context)
        val result = when (
            val validation = AutoInputResultProcessor.validate(
                intent = intent,
                expectedAction = action,
            ) {
                RuntimeSettingsCache.getString(
                    key = PrefConst.KEY_IPC_TOKEN,
                    defaultValue = "",
                ) { key, defaultValue ->
                    deps.preferenceDataSource.getString(key, defaultValue)
                }
            }
        ) {
            AutoInputResultProcessor.ValidationResult.Ignored -> {
                return
            }
            AutoInputResultProcessor.ValidationResult.MissingAttemptId -> {
                return
            }
            is AutoInputResultProcessor.ValidationResult.RejectedToken -> {
                XLog.w(
                    message = "Diag AutoInputResultReceiver rejected token: expectedEmpty=%s receivedEmpty=%s",
                    validation.expectedTokenEmpty,
                    validation.receivedTokenEmpty,
                )
                return
            }
            is AutoInputResultProcessor.ValidationResult.Accepted -> validation.result
        }
        val attemptId = result.attemptId
        val success = result.success
        val reason = result.reason
        XLog.w(
            message = "Diag AutoInputResultReceiver onReceive: attemptId=%d success=%s reason=%s",
            attemptId,
            success,
            reason ?: "<none>",
        )
        runCatching {
            val runtimeRecordFacade = deps.runtimeRecordFacade
            when (
                AutoInputResultProcessor.persist(
                    result = result,
                    update = {
                        runtimeRecordFacade.updateAutoInputResult(
                            it.attemptId,
                            it.success,
                            it.reason,
                        ).toLong()
                    },
                    upsert = {
                        runtimeRecordFacade.upsertAutoInputResult(
                            it.attemptId,
                            it.success,
                            it.reason,
                        )
                    },
                )
            ) {
                AutoInputResultProcessor.PersistenceOutcome.UPDATED -> Unit
                AutoInputResultProcessor.PersistenceOutcome.UPSERTED -> {
                    XLog.i(
                        message = "Diag AutoInputResultReceiver recovered stale result via upsert: attemptId=%d success=%s",
                        attemptId,
                        success,
                    )
                }
                AutoInputResultProcessor.PersistenceOutcome.STALE -> {
                    XLog.w(
                        message = "Diag AutoInputResultReceiver skipped stale result: attemptId=%d success=%s reason=%s",
                        attemptId,
                        success,
                        reason ?: "<none>",
                    )
                    return@runCatching
                }
            }
        }.onFailure { error ->
            XLog.w(
                message = "AutoInput result persist failed: %s",
                error.message ?: error.javaClass.simpleName,
            )
        }
    }
}

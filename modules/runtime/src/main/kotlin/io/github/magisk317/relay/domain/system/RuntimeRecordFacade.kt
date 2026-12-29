package io.github.magisk317.relay.domain.system

import io.github.magisk317.xposed.logging.MagiskOtel
import android.content.Context
import android.os.Build
import android.telephony.SubscriptionManager
import io.github.magisk317.relay.contract.xpbridge.XpSmsBlacklistHitRecord
import io.github.magisk317.relay.contract.messageplane.MessagePlaneRecord
import io.github.magisk317.relay.android.data.db.AppDatabase
import io.github.magisk317.forward.db.ForwardDatabase
import io.github.magisk317.forward.db.ForwardEventEntity
import io.github.magisk317.smscode.db.entity.AutoInputEvent
import io.github.magisk317.relay.android.data.db.entity.SmsBlacklistHit
import io.github.magisk317.relay.android.data.db.legacy.entity.LegacySmsMsg as SmsMsg
import io.github.magisk317.relay.android.data.datasource.PreferenceDataSourceImpl
import io.github.magisk317.relay.data.repository.ForwardRoomRecordRepository
import io.github.magisk317.forward.engine.service.MessageRecordRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import io.github.magisk317.relay.android.data.mapper.toForwardEventEntity

/**
 * Runtime-only persistence facade for lightweight hook / receiver writebacks.
 */
class RuntimeRecordFacade(
    context: Context,
    private val db: AppDatabase = AppDatabase.getInstance(context),
    private val forwardDb: ForwardDatabase = ForwardDatabase.build(context.applicationContext ?: context),
    relayRecordRepository: MessageRecordRepository? = null,
    private val recordInserter: (suspend (SmsMsg, Boolean) -> Long?)? = null,
    private val smsBlacklistHitInserter: (suspend (SmsBlacklistHit) -> Long?)? = null,
) {
    private val appContext = context.applicationContext ?: context
    private val relayRecordRepository: MessageRecordRepository by lazy {
        relayRecordRepository ?: ForwardRoomRecordRepository(
            context = appContext,
            db = db,
            preferenceDataSource = PreferenceDataSourceImpl(appContext),
        )
    }

    suspend fun isDuplicateSms(
        sender: String?,
        body: String?,
        date: Long,
        msgType: Int = SmsMsg.MSG_TYPE_SMS,
    ): Boolean = withContext(Dispatchers.IO) {
        val duplicate = forwardDb.forwardEventDao().getByFingerprint(sender, body, date, msgType) != null
        MagiskOtel.event(
            name = "sms.record",
            attributes = mapOf(
                "result" to if (duplicate) "skip" else "ok",
                "duration_ms" to "0",
                "process" to "main",
                "stage" to "duplicate_check",
                "reason" to if (duplicate) "duplicate" else "unique",
            ),
            statusOk = true,
        )
        duplicate
    }

    suspend fun findSmsRecordIdByFingerprint(
        sender: String?,
        body: String?,
        date: Long,
        msgType: Int = SmsMsg.MSG_TYPE_SMS,
    ): Long? = withContext(Dispatchers.IO) {
        forwardDb.forwardEventDao().getByFingerprint(sender, body, date, msgType)?.id
    }

    suspend fun insertAutoInputAttempt(
        recordId: Long?,
        packageName: String?,
        codeLength: Int,
        attemptAt: Long = System.currentTimeMillis(),
    ): Long = withContext(Dispatchers.IO) {
        db.autoInputEventDao().insert(
            AutoInputEvent(
                recordId = recordId,
                packageName = packageName,
                codeLength = codeLength,
                attemptAt = attemptAt,
            ),
        )
    }

    suspend fun updateAutoInputResult(
        attemptId: Long,
        success: Boolean,
        reason: String?,
    ): Int = withContext(Dispatchers.IO) {
        val updated = db.autoInputEventDao().updateResult(attemptId, success, reason)
        MagiskOtel.event(
            name = "auto.input",
            attributes = mapOf(
                "result" to if (success) "ok" else "error",
                "duration_ms" to "0",
                "process" to "main",
                "stage" to "result_persist",
                "reason" to (reason?.take(MAX_OTEL_REASON_LENGTH)?.ifBlank { "empty" } ?: "none"),
            ),
            statusOk = success,
        )
        updated
    }

    suspend fun upsertAutoInputResult(
        attemptId: Long,
        success: Boolean,
        reason: String?,
    ): Long = withContext(Dispatchers.IO) {
        db.autoInputEventDao().upsertResult(
            id = attemptId,
            codeLength = 0,
            success = success,
            reason = reason,
        )
    }

    suspend fun hasSmsDuplicateInRange(
        sender: String?,
        body: String?,
        dateFrom: Long,
        dateTo: Long,
        msgType: Int = SmsMsg.MSG_TYPE_SMS,
    ): Boolean = withContext(Dispatchers.IO) {
        forwardDb.forwardEventDao()
            .getByFingerprintInRange(sender.orEmpty(), body.orEmpty(), msgType, dateFrom, dateTo) != null
    }

    suspend fun hasSmsCodeDuplicateByPackageInRange(
        smsCode: String?,
        packageName: String?,
        dateFrom: Long,
        dateTo: Long,
        msgType: Int = SmsMsg.MSG_TYPE_SMS,
    ): Boolean = withContext(Dispatchers.IO) {
        forwardDb.forwardEventDao()
            .getByCodeAndPackageInRange(smsCode.orEmpty(), packageName.orEmpty(), msgType, dateFrom, dateTo) != null
    }

    suspend fun hasSmsCodeDuplicateByCompanyInRange(
        smsCode: String?,
        company: String?,
        dateFrom: Long,
        dateTo: Long,
        msgType: Int = SmsMsg.MSG_TYPE_SMS,
    ): Boolean = withContext(Dispatchers.IO) {
        forwardDb.forwardEventDao()
            .getByCodeAndCompanyInRange(smsCode.orEmpty(), company.orEmpty(), msgType, dateFrom, dateTo) != null
    }

    suspend fun querySmsRecordsByCodeInRange(
        smsCode: String?,
        dateFrom: Long,
        dateTo: Long,
        msgType: Int = SmsMsg.MSG_TYPE_SMS,
    ): List<ForwardEventEntity> = withContext(Dispatchers.IO) {
        forwardDb.forwardEventDao().getByCodeInRange(smsCode.orEmpty(), msgType, dateFrom, dateTo)
    }

    suspend fun persistSmsForwardResult(
        smsMsg: SmsMsg,
        success: Boolean,
        target: String?,
        message: String,
        maxMessageLength: Int = 300,
    ) = withContext(Dispatchers.IO) {
        val dao = forwardDb.forwardEventDao()
        val timestamp = smsMsg.date.takeIf { it > 0L } ?: System.currentTimeMillis()
        val processedTime = smsMsg.processedTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val existing = dao.getByFingerprint(
            sender = smsMsg.sender,
            body = smsMsg.body,
            date = timestamp,
            msgType = smsMsg.msgType,
        )
        val updated = (existing ?: smsMsg.toForwardEventEntity().copy(date = timestamp, processedTime = processedTime)).copy(
            forwardStatus = if (success) ForwardEventEntity.FORWARD_STATUS_SUCCESS else ForwardEventEntity.FORWARD_STATUS_FAILED,
            forwardTarget = target,
            forwardMessage = message.take(maxMessageLength),
            forwardTime = System.currentTimeMillis(),
        )
        if (existing != null) {
            dao.update(updated)
        } else {
            dao.insert(updated)
        }
        MagiskOtel.event(
            name = "sms.record",
            attributes = mapOf(
                "result" to if (success) "ok" else "error",
                "duration_ms" to "0",
                "process" to "main",
                "stage" to "forward_result",
                "reason" to if (success) "forward_success" else "forward_failed",
                "sender_type" to (target?.take(32) ?: "unknown"),
            ),
            statusOk = success,
        )
    }

    suspend fun persistSmsHookDispatchFailure(
        smsMsg: SmsMsg,
        message: String,
        target: String = SMS_HOOK_TARGET,
        maxMessageLength: Int = SMS_HOOK_MAX_MESSAGE_LENGTH,
    ) {
        persistSmsForwardResult(
            smsMsg = smsMsg,
            success = false,
            target = target,
            message = message,
            maxMessageLength = maxMessageLength,
        )
    }

    suspend fun insertSmsRecord(
        smsMsg: SmsMsg,
        isCodeSms: Boolean,
    ): Long? = withContext(Dispatchers.IO) {
        val id = recordInserter?.invoke(smsMsg, isCodeSms)
            // Safe cast: the lazy field always creates ForwardRoomRecordRepository when
            // no explicit inserter lambda was provided (non-Koin call sites).
            ?: (relayRecordRepository as ForwardRoomRecordRepository).insertRecord(
                smsMsg = smsMsg.toForwardEventEntity(),
                isCodeSms = isCodeSms,
            )
        MagiskOtel.event(
            name = "sms.record",
            attributes = mapOf(
                "result" to if (id != null) "ok" else "error",
                "duration_ms" to "0",
                "process" to "main",
                "stage" to "insert",
                "reason" to if (isCodeSms) "code_sms" else "plain_sms",
                "code_present" to isCodeSms.toString(),
            ),
            statusOk = id != null,
        )
        id
    }

    /**
     * Record-plane row for one message-plane (B leg) push delivery. These
     * rows have no forwarding pipeline and no SIM provenance, so they bypass
     * [insertSmsRecord] and its SMS-specific telemetry.
     */
    suspend fun insertMessagePlaneRecord(
        instance: String,
        bodyText: String,
        sender: String?,
        receivedAtMs: Long = System.currentTimeMillis(),
    ): Long? = withContext(Dispatchers.IO) {
        // Content dedup: message-plane rows carry no upstream event id at the
        // record layer, so deliveries from the same sender holding an identical
        // body inside a short window count as one message. Reuses the exact
        // sender+body+type window query the code-record path already relies on.
        val senderColumn = sender?.takeIf { it.isNotBlank() } ?: instance
        val duplicate = forwardDb.forwardEventDao().getByFingerprintInRange(
            sender = senderColumn,
            body = bodyText,
            msgType = MessagePlaneRecord.MSG_TYPE,
            dateFrom = (receivedAtMs - MESSAGE_PLANE_DEDUP_WINDOW_MS).coerceAtLeast(0L),
            dateTo = receivedAtMs + MESSAGE_PLANE_DEDUP_WINDOW_MS,
        ) != null
        if (duplicate) {
            MagiskOtel.event(
                name = "message_plane.record",
                attributes = mapOf(
                    "result" to "duplicate",
                    "duration_ms" to "0",
                    "process" to "main",
                    "stage" to "dedup",
                    "reason" to "message_plane",
                    "code_present" to "false",
                ),
                statusOk = true,
            )
            return@withContext null
        }
        val id = (relayRecordRepository as ForwardRoomRecordRepository).insertRecord(
            smsMsg = ForwardEventEntity(
                msgType = MessagePlaneRecord.MSG_TYPE,
                sender = senderColumn,
                body = bodyText,
                date = receivedAtMs,
            ),
            isCodeSms = false,
        )
        MagiskOtel.event(
            name = "message_plane.record",
            attributes = mapOf(
                "result" to if (id != null) "ok" else "error",
                "duration_ms" to "0",
                "process" to "main",
                "stage" to "insert",
                "reason" to "message_plane",
                "code_present" to "false",
            ),
            statusOk = id != null,
        )
        id
    }

    suspend fun insertSmsBlacklistHit(hit: XpSmsBlacklistHitRecord): Long? = withContext(Dispatchers.IO) {
        val runtimeHit = hit.toRuntimeHit()
        smsBlacklistHitInserter?.invoke(runtimeHit)
            // Safe cast: the lazy field always creates ForwardRoomRecordRepository when
            // no explicit inserter lambda was provided (non-Koin call sites).
            ?: (relayRecordRepository as ForwardRoomRecordRepository).insertSmsBlacklistHit(runtimeHit)
    }

    suspend fun backfillSmsRouting(
        sender: String?,
        body: String?,
        date: Long,
        simSlot: Int,
        subId: Int,
        msgType: Int = SmsMsg.MSG_TYPE_SMS,
        windowMs: Long = ROUTING_BACKFILL_WINDOW_MS,
    ): Boolean = withContext(Dispatchers.IO) {
        val resolvedSimSlot = resolveBackfillSimSlot(simSlot, subId)
        val resolvedSubId = subId.takeIf { it > 0 } ?: 0
        if (resolvedSimSlot < 0 && resolvedSubId <= 0) {
            return@withContext false
        }

        val timestamp = date.takeIf { it > 0L } ?: System.currentTimeMillis()
        val candidates = forwardDb.forwardEventDao()
            .getAll()
            .asSequence()
            .filter { it.msgType == msgType }
            .map { it to abs(it.date - timestamp) }
            .filter { (_, deltaMs) -> deltaMs <= windowMs }
            .toList()
        val exactMatch = candidates
            .filter { (record, _) -> record.sender == sender && record.body == body }
            .minByOrNull { (_, deltaMs) -> deltaMs }
            ?.first
        val fallbackMatches = candidates
            .map { (record, _) -> record }
            .filter { it.simSlot < 0 || it.subId <= 0 }
        val existing = exactMatch ?: fallbackMatches.singleOrNull() ?: return@withContext false

        val newSimSlot = if (existing.simSlot < 0 && resolvedSimSlot >= 0) {
            resolvedSimSlot
        } else {
            existing.simSlot
        }
        val newSubId = if (existing.subId <= 0 && resolvedSubId > 0) {
            resolvedSubId
        } else {
            existing.subId
        }
        if (newSimSlot == existing.simSlot && newSubId == existing.subId) {
            return@withContext false
        }
        forwardDb.forwardEventDao().update(existing.copy(simSlot = newSimSlot, subId = newSubId))
        true
    }

    private fun resolveBackfillSimSlot(simSlot: Int, subId: Int): Int {
        if (simSlot >= 0) return simSlot
        if (subId <= 0) return -1
        val platformSlot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { SubscriptionManager.getSlotIndex(subId) }.getOrDefault(-1)
        } else {
            -1
        }
        if (platformSlot >= 0) return platformSlot
        return when (subId) {
            1 -> 0
            2 -> 1
            else -> -1
        }
    }

    private companion object {
        private const val SMS_HOOK_TARGET = "SmsCode Engine"
        private const val SMS_HOOK_MAX_MESSAGE_LENGTH = 300
        private const val ROUTING_BACKFILL_WINDOW_MS = 30 * 60 * 1000L
        private const val MESSAGE_PLANE_DEDUP_WINDOW_MS = 10 * 60 * 1000L
        private const val MAX_OTEL_REASON_LENGTH = 48
    }
}

private fun XpSmsBlacklistHitRecord.toRuntimeHit(): SmsBlacklistHit {
    return SmsBlacklistHit(
        eventId = eventId,
        source = source,
        sender = sender,
        body = body,
        smsDate = smsDate,
        matchType = matchType,
        pattern = pattern,
        actionDelete = actionDelete,
        actionBlock = actionBlock,
        blockReason = blockReason,
        createdAt = createdAt,
    )
}

package io.github.magisk317.relay.android.data.db

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import androidx.room.withTransaction
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.forward.db.ForwardEventDao
import io.github.magisk317.forward.db.ForwardAppInfoEntity
import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.db.ForwardDatabase
import io.github.magisk317.smscode.db.entity.SmsCodeRule
import io.github.magisk317.smscode.db.entity.AutoInputEvent
import io.github.magisk317.forward.db.ForwardEventEntity
import io.github.magisk317.relay.android.data.mapper.mergeForwardEventForInsert
import io.github.magisk317.smscode.runtime.common.record.CodeRecordChannel
import io.github.magisk317.smscode.runtime.common.record.CodeRecordTrimPolicy
import io.github.magisk317.smscode.runtime.common.prefs.AppPreferencesDataStore
import io.github.magisk317.relay.android.platform.ipc.ProviderCallerPolicy
import io.github.magisk317.smscode.common.utils.ProviderIpcTokenCodec
import io.github.magisk317.smscode.runtime.common.provider.HookFingerprintQuery
import io.github.magisk317.relay.contract.constant.RelayPrefConst
import io.github.magisk317.relay.contract.messageplane.MessagePlaneRecord
import io.github.magisk317.xposed.runtime.state.RuntimeStateStore
import io.github.magisk317.smscode.runtime.common.diagnostics.RuntimeLogStore
import io.github.magisk317.xposed.runtime.RuntimeStateProviderAddress
import io.github.magisk317.xposed.runtime.RuntimeStateProviderContract
import io.github.magisk317.relay.android.BuildConfig
import io.github.magisk317.smscode.runtime.contract.record.SmsMsgCursorContract
import io.github.magisk317.smscode.runtime.common.utils.SharedRuntimeGate
import io.github.magisk317.smscode.runtime.common.utils.RuntimeStateCallHandlers
import io.github.magisk317.xposed.contract.util.CodeRecordSimilarityUtils
import kotlinx.coroutines.runBlocking

class DBProvider : ContentProvider() {
    private var mDatabase: AppDatabase? = null
    private var mForwardDatabase: ForwardDatabase? = null
    private lateinit var uriMatcher: UriMatcher
    private lateinit var providerAuthority: String

    override fun onCreate(): Boolean {
        context?.let {
            mDatabase = AppDatabase.getInstance(it)
            mForwardDatabase = ForwardDatabase.build(it)
            ProviderCallerPolicy.updateLiveScope(readCachedXposedScope(it))
            providerAuthority = authority()
            uriMatcher = UriMatcher(UriMatcher.NO_MATCH).apply {
                addURI(providerAuthority, PATH_SMS_MSG, SMS_MSG_DIR)
                addURI(providerAuthority, "$PATH_SMS_MSG/#", SMS_MSG_ID)
                addURI(providerAuthority, PATH_SMS_CODE_RULE, SMS_CODE_RULE_DIR)
                addURI(providerAuthority, "$PATH_SMS_CODE_RULE/#", SMS_CODE_RULE_ID)
                addURI(providerAuthority, PATH_APP_INFO, APP_INFO_DIR)
                addURI(providerAuthority, "$PATH_APP_INFO/*", APP_INFO_ITEM)
                addURI(providerAuthority, PATH_AUTO_INPUT_EVENT, AUTO_INPUT_EVENT_DIR)
            }
        }
        return true
    }

    override fun getType(uri: Uri): String? = null

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (!isCallerAllowedForRuntimeState(ctx) && !isIpcTokenAllowedByExtras(extras)) {
            XLog.w(message = "DBProvider: deny call uid=%d method=%s", Binder.getCallingUid(), method)
            return null
        }
        return when (method) {
            RuntimeStateProviderContract.METHOD_CLAIM_RUNTIME_GATE ->
                RuntimeStateCallHandlers.claimRuntimeGate(
                    ctx = ctx,
                    fileName = arg,
                    extras = extras,
                    failOpen = false,
                    maxEntriesCap = MAX_RUNTIME_GATE_ENTRIES,
                )
            RuntimeStateProviderContract.METHOD_RECORD_HOOK_HEARTBEAT ->
                RuntimeStateCallHandlers.recordHookHeartbeat(ctx, extras, defaultRoute = RuntimeLogStore.ROUTE_SMS_HOOK)
            RuntimeStateProviderContract.METHOD_RECORD_CALL_NOTIFICATION_SOURCE ->
                recordCallNotificationSource(ctx, extras)
            RuntimeStateProviderContract.METHOD_RECORD_HOOK_INSTALL -> recordHookInstall(ctx, extras)
            RuntimeStateProviderContract.METHOD_RECORD_NOTIFY_EVENT -> recordNotifyEvent(ctx, extras)
            RuntimeStateProviderContract.METHOD_GET_RETENTION_DAYS -> getRetentionDays(ctx)
            else -> super.call(method, arg, extras)
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val ctx = context ?: return null
        val uriType = uriMatcher.match(uri)
        if (!isCallerAllowedForInsert(ctx, uriType) && !isIpcTokenAllowedByUri(uri)) {
            XLog.w(message = "DBProvider: deny insert uid=%d uri=%s", Binder.getCallingUid(), uri)
            return null
        }
        when (uriType) {
            SMS_MSG_DIR -> {
                val msg = ForwardEventEntity(
                    sender = values?.getAsString("sender"),
                    body = values?.getAsString("body"),
                    date = values?.getAsLong("date") ?: 0L,
                    processedTime = values?.getAsLong("processed_time") ?: System.currentTimeMillis(),
                    company = values?.getAsString("company"),
                    smsCode = values?.getAsString("sms_code"),
                    packageName = values?.getAsString("package_name"),
                    notifyChannelId = values?.getAsString("notify_channel_id").orEmpty(),
                    simSlot = values?.getAsInteger("sim_slot") ?: -1,
                    subId = values?.getAsInteger("sub_id") ?: 0,
                    contactName = values?.getAsString("contact_name").orEmpty(),
                    phoneArea = values?.getAsString("phone_area").orEmpty(),
                    msgType = values?.getAsInteger("msg_type") ?: ForwardEventEntity.MSG_TYPE_SMS,
                    callType = values?.getAsInteger("call_type") ?: 0,
                    sessionKey = values?.getAsString("session_key").orEmpty(),
                    forwardStatus = values?.getAsInteger("forward_status")
                        ?: ForwardEventEntity.FORWARD_STATUS_NONE,
                    forwardTarget = values?.getAsString("forward_target"),
                    forwardMessage = values?.getAsString("forward_message"),
                    forwardTime = values?.getAsLong("forward_time") ?: 0L,
                )
                val forwardDatabase = mForwardDatabase ?: return null
                val outcome = runBlocking {
                    forwardDatabase.withTransaction {
                        val result = insertSmsMsgOrGetExisting(
                            dao = forwardDatabase.forwardEventDao(),
                            incoming = msg,
                            deduplicate = parseBooleanValue(values, KEY_DEDUPLICATE, true),
                        )
                        trimOldRecordsIfNeeded(ctx, forwardDatabase.forwardEventDao(), msg)
                        result
                    }
                }
                // Strip the request query (e.g. the ipc_token auth parameter) so the token
                // cannot leak through the returned uri into logs or telemetry.
                val responseBaseUri = uri.buildUpon().clearQuery().build()
                val resultUri = ContentUris.withAppendedId(responseBaseUri, outcome.id)
                    .buildUpon()
                    .apply {
                        if (outcome.duplicate) appendQueryParameter(QUERY_DUPLICATE, "true")
                    }
                    .build()
                // This is also the app-owned signal used by RemoteAgentInitializer to restore
                // ForwardRoomRecordRepository's record-upload scheduling after hook writes moved to
                // the provider process. Notify accepted duplicates too, matching the old
                // repository path which scheduled after duplicate resolution.
                context?.contentResolver?.notifyChange(resultUri, null)
                return resultUri
            }

            AUTO_INPUT_EVENT_DIR -> {
                val id = addAutoInputEvent(values)
                val responseBaseUri = uri.buildUpon().clearQuery().build()
                return ContentUris.withAppendedId(responseBaseUri, id)
            }

            else -> throw IllegalArgumentException("Unsupported URI: $uri")
        }
    }

    private fun addAutoInputEvent(values: ContentValues?): Long {
        val database = mDatabase ?: return 0L
        val id = values?.getAsLong("id")?.takeIf { it > 0L } ?: 0L
        val recordId = values?.getAsLong("record_id")
        val packageName = values?.getAsString("package_name")?.take(255)
        val codeLength = (values?.getAsInteger("code_length") ?: 0).coerceAtLeast(0)
        val attemptAt = values?.getAsLong("attempt_at")?.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        return runBlocking {
            database.autoInputEventDao().insert(
                AutoInputEvent(
                    id = id,
                    recordId = recordId,
                    packageName = packageName,
                    codeLength = codeLength,
                    attemptAt = attemptAt,
                ),
            )
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? {
        val ctx = context ?: return null
        val uriType = uriMatcher.match(uri)
        if (!isCallerAllowedForQuery(ctx, uriType) && !isIpcTokenAllowedByUri(uri)) {
            XLog.w(message = "DBProvider: deny query uid=%d uri=%s", Binder.getCallingUid(), uri)
            return null
        }
        return when (uriType) {
            SMS_CODE_RULE_DIR -> querySmsCodeRules(projection)
            SMS_CODE_RULE_ID -> querySmsCodeRuleById(projection, uri)
            SMS_MSG_DIR -> querySmsMsgs(projection, selection, selectionArgs, sortOrder)
            SMS_MSG_ID -> querySmsMsgById(projection, uri)
            APP_INFO_DIR -> queryAppInfo(projection, selection, selectionArgs)
            APP_INFO_ITEM -> queryAppInfoByPackageName(projection, uri)
            else -> throw IllegalArgumentException("Unsupported URI: $uri")
        }
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
        val ctx = context ?: return 0
        val uriType = uriMatcher.match(uri)
        if (!isCallerAllowedForMutation(ctx) && !isIpcTokenAllowedByUri(uri)) {
            XLog.w(message = "DBProvider: deny delete uid=%d uri=%s", Binder.getCallingUid(), uri)
            return 0
        }
        val rowsDeleted: Int = when (uriType) {
            SMS_MSG_DIR -> deleteSmsMsg(selection, selectionArgs)
            SMS_MSG_ID -> uri.lastPathSegment?.toLongOrNull()?.let { deleteSmsMsgById(it) } ?: 0
            APP_INFO_ITEM -> deleteAppInfoByPackageName(uri)
            else -> throw IllegalArgumentException("Unsupported URI: $uri")
        }
        if (rowsDeleted > 0) {
            context?.contentResolver?.notifyChange(uri, null)
        }
        return rowsDeleted
    }

    private fun deleteSmsMsg(selection: String?, selectionArgs: Array<String>?): Int {
        if (selection == null || selectionArgs.isNullOrEmpty()) {
            return 0
        }
        val normalized = selection.replace("`", "").trim().lowercase()
        if (normalized == "_id = ?" || normalized == "id = ?") {
            val id = selectionArgs.firstOrNull()?.toLongOrNull() ?: return 0
            return deleteSmsMsgById(id)
        }
        throw IllegalArgumentException("Unsupported delete selection: $selection")
    }

    private fun deleteSmsMsgById(id: Long): Int = runBlocking {
        val dao = mForwardDatabase!!.forwardEventDao()
        val msg = dao.byId(id) ?: return@runBlocking 0
        dao.delete(msg)
        1
    }

    private suspend fun insertSmsMsgOrGetExisting(
        dao: ForwardEventDao,
        incoming: ForwardEventEntity,
        deduplicate: Boolean,
    ): SmsMsgInsertOutcome {
        dao.getByFingerprint(
            sender = incoming.sender,
            body = incoming.body,
            date = incoming.date,
            msgType = incoming.msgType,
        )?.let { existing ->
            dao.update(mergeForwardEventForInsert(existing, incoming))
            return SmsMsgInsertOutcome(id = existing.id, duplicate = true)
        }

        if (deduplicate) {
            findWindowDuplicate(dao, incoming)?.let { existing ->
                return SmsMsgInsertOutcome(id = existing.id, duplicate = true)
            }
        }

        // forward_event carries no unique fingerprint index, so the conflict is resolved by
        // re-reading inside the same transaction and merging into the row that won the race.
        val insertedId = runCatching { dao.insert(incoming) }.getOrElse { -1L }
        if (insertedId > 0L) {
            return SmsMsgInsertOutcome(id = insertedId, duplicate = false)
        }

        val raced = dao.getByFingerprint(
            sender = incoming.sender,
            body = incoming.body,
            date = incoming.date,
            msgType = incoming.msgType,
        ) ?: error("SMS fingerprint conflict without an existing row")
        dao.update(mergeForwardEventForInsert(raced, incoming))
        return SmsMsgInsertOutcome(id = raced.id, duplicate = true)
    }

    private suspend fun findWindowDuplicate(
        dao: ForwardEventDao,
        incoming: ForwardEventEntity,
    ): ForwardEventEntity? {
        val timestamp = incoming.date.takeIf { it > 0L } ?: System.currentTimeMillis()
        val from = (timestamp - CodeRecordSimilarityUtils.DEFAULT_WINDOW_MS).coerceAtLeast(0L)
        val to = timestamp + CodeRecordSimilarityUtils.DEFAULT_WINDOW_MS
        val code = incoming.smsCode
        if (!code.isNullOrBlank()) {
            dao.getByCodeInRange(code, incoming.msgType, from, to)
                .firstOrNull { existing ->
                    CodeRecordSimilarityUtils.crossSourceMatchScore(
                        existingCode = existing.smsCode,
                        existingBody = existing.body,
                        existingCompany = existing.company,
                        existingSender = existing.sender,
                        incomingCode = incoming.smsCode,
                        incomingBody = incoming.body,
                        incomingCompany = incoming.company,
                        incomingSender = incoming.sender,
                    ) > 0
                }
                ?.let { return it }

            incoming.packageName?.takeIf(String::isNotBlank)?.let { packageName ->
                dao.getByCodeAndPackageInRange(code, packageName, incoming.msgType, from, to)
                    ?.let { return it }
            }
            incoming.company?.takeIf(String::isNotBlank)?.let { company ->
                dao.getByCodeAndCompanyInRange(code, company, incoming.msgType, from, to)
                    ?.let { return it }
            }
        }

        val sender = incoming.sender
        val body = incoming.body
        if (!sender.isNullOrBlank() && !body.isNullOrBlank()) {
            dao.getByFingerprintInRange(sender, body, incoming.msgType, from, to)
                ?.let { return it }
        }
        return null
    }

    private fun querySmsCodeRules(projection: Array<String>?): Cursor = runBlocking {
        val rules = mDatabase!!.smsCodeRuleDao().getAll()
        val columns = projection ?: arrayOf("company", "code_keyword", "code_regex", "_id")
        val cursor = MatrixCursor(columns)
        rules.forEach { rule ->
            cursor.addRow(buildRow(columns) { column -> valueFromSmsCodeRule(rule, column) })
        }
        return@runBlocking cursor
    }

    private fun querySmsMsgs(
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor = runBlocking {
        val args = selectionArgs
        val rows = if (selection == HookFingerprintQuery.FINGERPRINT_SELECTION && args?.size == 4) {
            val msgType = args[0].toIntOrNull()
            val date = args[3].toLongOrNull()
            if (date == null || msgType == null) {
                emptyList()
            } else {
                listOfNotNull(
                    mForwardDatabase!!.forwardEventDao().getByFingerprint(
                        sender = args[1],
                        body = args[2],
                        date = date,
                        msgType = msgType,
                    ),
                )
            }
        } else {
            mForwardDatabase!!.forwardEventDao().getAll().let { list ->
                when (sortOrder?.trim()?.lowercase()) {
                    "date asc" -> list.sortedBy { it.date }
                    "date desc", null, "" -> list.sortedByDescending { it.date }
                    else -> list
                }
            }
        }
        val columns = projection ?: SmsMsgCursorContract.defaultColumns
        val cursor = MatrixCursor(columns)
        rows.forEach { event ->
            cursor.addRow(buildRow(columns) { column -> valueFromForwardEvent(event, column) })
        }
        return@runBlocking cursor
    }

    private fun querySmsMsgById(projection: Array<String>?, uri: Uri): Cursor = runBlocking {
        val id = uri.lastPathSegment?.toLongOrNull() ?: throw IllegalArgumentException("Invalid URI: $uri")
        val columns = projection ?: SmsMsgCursorContract.defaultColumns
        val cursor = MatrixCursor(columns)
        val event = mForwardDatabase!!.forwardEventDao().byId(id)
        if (event != null) {
            cursor.addRow(buildRow(columns) { column -> valueFromForwardEvent(event, column) })
        }
        return@runBlocking cursor
    }

    private fun querySmsCodeRuleById(projection: Array<String>?, uri: Uri): Cursor = runBlocking {
        val id = uri.lastPathSegment?.toLongOrNull() ?: throw IllegalArgumentException("Invalid URI: $uri")
        val columns = projection ?: arrayOf("company", "code_keyword", "code_regex", "_id")
        val cursor = MatrixCursor(columns)
        val rule = mDatabase!!.smsCodeRuleDao().getById(id)
        if (rule != null) {
            cursor.addRow(buildRow(columns) { column -> valueFromSmsCodeRule(rule, column) })
        }
        return@runBlocking cursor
    }

    private fun queryAppInfo(
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Cursor = runBlocking {
        var rows = mForwardDatabase!!.forwardAppInfoDao().all()
        if (!selection.isNullOrBlank()) {
            val normalized = selection.replace("`", "").trim().lowercase()
            if (normalized == "blocked = ?" && !selectionArgs.isNullOrEmpty()) {
                val blocked = selectionArgs[0] == "1" || selectionArgs[0].equals("true", ignoreCase = true)
                rows = rows.filter { it.blocked == blocked }
            } else if (normalized == "forwarding = ?" && !selectionArgs.isNullOrEmpty()) {
                val forwarding = selectionArgs[0] == "1" || selectionArgs[0].equals("true", ignoreCase = true)
                rows = rows.filter { (it.sourceMode == AppSourceMode.ENABLED.name) == forwarding }
            }
        }
        val columns = projection ?: arrayOf("package_name", "label", "blocked", "forwarding", "notify_template")
        val cursor = MatrixCursor(columns)
        rows.forEach { app: ForwardAppInfoEntity ->
            cursor.addRow(buildRow(columns) { column -> valueFromAppInfo(app, column) })
        }
        return@runBlocking cursor
    }

    private fun queryAppInfoByPackageName(projection: Array<String>?, uri: Uri): Cursor = runBlocking {
        val packageName = uri.lastPathSegment.orEmpty()
        val columns = projection ?: arrayOf("package_name", "label", "blocked", "forwarding", "notify_template")
        val cursor = MatrixCursor(columns)
        if (packageName.isBlank()) {
            return@runBlocking cursor
        }
        val app = mForwardDatabase!!.forwardAppInfoDao().byPackage(packageName)
        if (app != null) {
            cursor.addRow(buildRow(columns) { column -> valueFromAppInfo(app, column) })
        }
        return@runBlocking cursor
    }

    private fun buildRow(columns: Array<String>, resolver: (String) -> Any?): Array<Any?> =
        Array(columns.size) { idx -> resolver(columns[idx]) }

    private fun valueFromSmsCodeRule(rule: SmsCodeRule, column: String): Any? =
        when (column) {
            "_id", "id" -> rule.id
            "company" -> rule.company
            "code_keyword" -> rule.codeKeyword
            "code_regex" -> rule.codeRegex
            else -> null
        }

    private fun valueFromForwardEvent(event: ForwardEventEntity, column: String): Any? =
        when (column.lowercase()) {
            "_id", "id" -> event.id
            "sender" -> event.sender
            "body" -> event.body
            "date" -> event.date
            "processed_time" -> event.processedTime
            "company" -> event.company
            "sms_code" -> event.smsCode
            "package_name" -> event.packageName
            "notify_channel_id" -> event.notifyChannelId
            "sim_slot" -> event.simSlot
            "sub_id" -> event.subId
            "msg_type" -> event.msgType
            "call_type" -> event.callType
            "contact_name" -> event.contactName
            "phone_area" -> event.phoneArea
            "session_key" -> event.sessionKey
            "forward_status" -> event.forwardStatus
            "forward_target" -> event.forwardTarget
            "forward_message" -> event.forwardMessage
            "forward_time" -> event.forwardTime
            else -> null
        }

    private fun valueFromAppInfo(app: ForwardAppInfoEntity, column: String): Any? =
        when (column) {
            "package_name" -> app.packageName
            "label" -> app.label
            "blocked" -> if (app.blocked) 1 else 0
            "forwarding" -> if (app.sourceMode == AppSourceMode.ENABLED.name) 1 else 0
            "forwarding_configured" -> if (app.sourceMode != AppSourceMode.UNCONFIGURED.name) 1 else 0
            "notify_template" -> app.notifyTemplate
            else -> null
        }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
        val ctx = context ?: return 0
        val uriType = uriMatcher.match(uri)
        if (!isCallerAllowedForMutation(ctx) && !isIpcTokenAllowedByUri(uri)) {
            XLog.w(message = "DBProvider: deny update uid=%d uri=%s", Binder.getCallingUid(), uri)
            return 0
        }
        val rowsUpdated = when (uriType) {
            SMS_MSG_DIR -> updateSmsMsg(values, selection, selectionArgs)
            SMS_MSG_ID -> updateSmsMsgByUriId(uri, values)
            APP_INFO_DIR -> updateAppInfo(values, selection, selectionArgs)
            APP_INFO_ITEM -> updateAppInfoByUri(uri, values)
            else -> 0
        }
        if (rowsUpdated > 0) {
            context?.contentResolver?.notifyChange(uri, null)
        }
        return rowsUpdated
    }

    private fun isIpcTokenAllowedByUri(uri: Uri?): Boolean =
        ProviderIpcTokenCodec.allowedByUri(
            context,
            uri,
            io.github.magisk317.relay.contract.constant.RelayPrefConst.KEY_IPC_TOKEN,
        )

    private fun isIpcTokenAllowedByExtras(extras: Bundle?): Boolean =
        ProviderIpcTokenCodec.allowedByExtras(
            context,
            extras,
            io.github.magisk317.relay.contract.constant.RelayPrefConst.KEY_IPC_TOKEN,
        )

    private fun isCallerAllowedForQuery(ctx: Context, uriType: Int): Boolean {
        if (ProviderCallerPolicy.isSelf(ctx)) return true
        if (!ProviderCallerPolicy.isSelfOrSystemScope(ctx)) return false
        return when (uriType) {
            SMS_MSG_DIR, SMS_CODE_RULE_DIR, SMS_CODE_RULE_ID, APP_INFO_DIR, APP_INFO_ITEM -> true
            else -> false
        }
    }

    private fun isCallerAllowedForMutation(ctx: Context): Boolean =
        ProviderCallerPolicy.isSelf(ctx)

    private fun readCachedXposedScope(ctx: Context): List<String> {
        val raw = runCatching {
            runBlocking {
                AppPreferencesDataStore.getString(
                    ctx.applicationContext ?: ctx,
                    RelayPrefConst.KEY_XPOSED_SCOPE_CACHE,
                    "",
                )
            }
        }.getOrDefault("")
        return raw.split(',').map { it.trim() }.filter { it.isNotBlank() }
    }

    private fun isCallerAllowedForInsert(ctx: Context, uriType: Int): Boolean =
        when (uriType) {
            SMS_MSG_DIR, AUTO_INPUT_EVENT_DIR -> ProviderCallerPolicy.isSelf(ctx) || ProviderCallerPolicy.isSelfOrSystemScope(ctx)
            else -> ProviderCallerPolicy.isSelf(ctx)
        }

    private fun isCallerAllowedForRuntimeState(ctx: Context): Boolean =
        ProviderCallerPolicy.isSelf(ctx) || ProviderCallerPolicy.isSelfOrSystemScope(ctx)

    private fun recordCallNotificationSource(ctx: Context, extras: Bundle?): Bundle? {
        val packageName = extras
            ?.getString(RuntimeStateProviderContract.EXTRA_PACKAGE_NAME)
            ?.toRuntimeStateValue()
            .orEmpty()
        val channelId = extras
            ?.getString(RuntimeStateProviderContract.EXTRA_CHANNEL_ID)
            ?.toRuntimeStateValue()
            .orEmpty()
        val category = extras
            ?.getString(RuntimeStateProviderContract.EXTRA_CATEGORY)
            ?.toRuntimeStateValue()
            .orEmpty()
        if (packageName.isBlank()) return null

        val ok = runCatching {
            RuntimeStateStore.recordCallNotificationSource(
                context = ctx.applicationContext ?: ctx,
                packageName = packageName,
                channelId = channelId,
                category = category,
            )
        }.onFailure { error ->
            XLog.w(
                message = "DBProvider: call notify source failed pkg=%s err=%s",
                packageName,
                error.message ?: error.javaClass.simpleName,
            )
        }.isSuccess
        return Bundle().apply { putBoolean(RuntimeStateProviderContract.RESULT_OK, ok) }
    }

    private fun recordHookInstall(ctx: Context, extras: Bundle?): Bundle? {
        val hook = extras?.getString(RuntimeStateProviderContract.EXTRA_HOOK).toRuntimeStateValue()
        val status = extras?.getString(RuntimeStateProviderContract.EXTRA_HOOK_STATUS).toRuntimeStateValue()
        if (hook.isBlank() || status.isBlank()) return null
        val packageName = extras
            ?.getString(RuntimeStateProviderContract.EXTRA_PACKAGE_NAME)
            .toRuntimeStateValue()
        val processName = extras
            ?.getString(RuntimeStateProviderContract.EXTRA_PROCESS_NAME)
            .toRuntimeStateValue()
        val detail = extras
            ?.getString(RuntimeStateProviderContract.EXTRA_HOOK_DETAIL)
            .toRuntimeStateValue()
        val ok = runCatching {
            RuntimeStateStore.recordHookInstall(
                context = ctx.applicationContext ?: ctx,
                hook = hook,
                status = status,
                packageName = packageName,
                processName = processName,
                detail = detail,
            )
        }.onFailure { error ->
            XLog.w(
                message = "DBProvider: hook install report failed hook=%s err=%s",
                hook,
                error.message ?: error.javaClass.simpleName,
            )
        }.isSuccess
        return Bundle().apply { putBoolean(RuntimeStateProviderContract.RESULT_OK, ok) }
    }

    private fun recordNotifyEvent(ctx: Context, extras: Bundle?): Bundle? {
        val packageName = extras
            ?.getString(RuntimeStateProviderContract.EXTRA_PACKAGE_NAME)
            .toRuntimeStateValue()
        if (packageName.isBlank()) return null
        val ok = runCatching {
            RuntimeStateStore.recordNotifyEvent(
                context = ctx.applicationContext ?: ctx,
                source = extras
                    ?.getString(RuntimeStateProviderContract.EXTRA_NOTIFY_SOURCE)
                    .toRuntimeStateValue(),
                packageName = packageName,
                channelId = extras
                    ?.getString(RuntimeStateProviderContract.EXTRA_CHANNEL_ID)
                    .toRuntimeStateValue(),
                msgType = extras
                    ?.getString(RuntimeStateProviderContract.EXTRA_MSG_TYPE)
                    .toRuntimeStateValue(),
                skipReason = extras
                    ?.getString(RuntimeStateProviderContract.EXTRA_SKIP_REASON)
                    .toRuntimeStateValue(),
            )
        }.onFailure { error ->
            XLog.w(
                message = "DBProvider: notify event report failed pkg=%s err=%s",
                packageName,
                error.message ?: error.javaClass.simpleName,
            )
        }.isSuccess
        return Bundle().apply { putBoolean(RuntimeStateProviderContract.RESULT_OK, ok) }
    }

    private fun String?.toRuntimeStateValue(): String = RuntimeStateCallHandlers.sanitized(this)

    private fun updateSmsMsgByUriId(uri: Uri, values: ContentValues?): Int {
        val id = uri.lastPathSegment?.toLongOrNull() ?: return 0
        return updateSmsMsgById(id, values)
    }

    private fun updateSmsMsg(values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
        if (selection.isNullOrBlank() || selectionArgs.isNullOrEmpty()) {
            return 0
        }
        val normalized = selection.replace("`", "").trim().lowercase()
        if (normalized == "_id = ?" || normalized == "id = ?") {
            val id = selectionArgs.firstOrNull()?.toLongOrNull() ?: return 0
            return updateSmsMsgById(id, values)
        }
        return 0
    }

    private fun updateSmsMsgById(id: Long, values: ContentValues?): Int = runBlocking {
        val dao = mForwardDatabase!!.forwardEventDao()
        val existing = dao.byId(id) ?: return@runBlocking 0
        val updated = existing.copy(
            sender = values?.getAsString("sender") ?: existing.sender,
            body = values?.getAsString("body") ?: existing.body,
            date = values?.getAsLong("date") ?: existing.date,
            processedTime = if (values?.containsKey("processed_time") == true) {
                values.getAsLong("processed_time") ?: 0L
            } else {
                existing.processedTime
            },
            company = values?.getAsString("company") ?: existing.company,
            smsCode = values?.getAsString("sms_code") ?: existing.smsCode,
            packageName = values?.getAsString("package_name") ?: existing.packageName,
            notifyChannelId = values?.getAsString("notify_channel_id") ?: existing.notifyChannelId,
            simSlot = values?.getAsInteger("sim_slot") ?: existing.simSlot,
            subId = values?.getAsInteger("sub_id") ?: existing.subId,
            contactName = values?.getAsString("contact_name") ?: existing.contactName,
            phoneArea = values?.getAsString("phone_area") ?: existing.phoneArea,
            msgType = values?.getAsInteger("msg_type") ?: existing.msgType,
            callType = values?.getAsInteger("call_type") ?: existing.callType,
            forwardStatus = values?.getAsInteger("forward_status") ?: existing.forwardStatus,
            forwardTarget = values?.getAsString("forward_target") ?: existing.forwardTarget,
            forwardMessage = values?.getAsString("forward_message") ?: existing.forwardMessage,
            forwardTime = values?.getAsLong("forward_time") ?: existing.forwardTime,
        )
        dao.update(updated)
        1
    }

    private fun updateAppInfo(values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
        if (selection.isNullOrBlank() || selectionArgs.isNullOrEmpty()) {
            return 0
        }
        val normalized = selection.replace("`", "").trim().lowercase()
        if (normalized != "package_name = ?") {
            return 0
        }
        val packageName = selectionArgs.firstOrNull().orEmpty()
        if (packageName.isBlank()) {
            return 0
        }
        return updateAppInfoByPackageName(packageName, values)
    }

    private fun updateAppInfoByUri(uri: Uri, values: ContentValues?): Int {
        val packageName = uri.lastPathSegment.orEmpty()
        if (packageName.isBlank()) {
            return 0
        }
        return updateAppInfoByPackageName(packageName, values)
    }

    private fun updateAppInfoByPackageName(packageName: String, values: ContentValues?): Int {
        val dao = mForwardDatabase!!.forwardAppInfoDao()
        val existing = runBlocking {
            dao.byPackage(packageName)
        } ?: ForwardAppInfoEntity(packageName = packageName)
        val blocked = parseBooleanValue(values, "blocked", existing.blocked)
        val sourceMode = when {
            values?.containsKey("source_mode") == true -> values.getAsString("source_mode")
            values?.containsKey("forwarding") == true -> {
                val forwarding = parseBooleanValue(values, "forwarding", existing.sourceMode == AppSourceMode.ENABLED.name)
                if (forwarding) AppSourceMode.ENABLED.name else AppSourceMode.DISABLED.name
            }
            values?.containsKey("forwarding_configured") == true -> {
                val configured = parseBooleanValue(values, "forwarding_configured", existing.sourceMode != AppSourceMode.UNCONFIGURED.name)
                if (configured) AppSourceMode.DISABLED.name else AppSourceMode.UNCONFIGURED.name
            }
            else -> existing.sourceMode
        }
        val label = when {
            values?.containsKey("label") == true -> values.getAsString("label")
            else -> existing.label
        }
        val notifyTemplate = when {
            values?.containsKey("notify_template") == true -> values.getAsString("notify_template").orEmpty()
            else -> existing.notifyTemplate
        }
        runBlocking {
            dao.upsert(
                existing.copy(
                    label = label,
                    blocked = blocked,
                    sourceMode = sourceMode,
                    notifyTemplate = notifyTemplate,
                ),
            )
        }
        return 1
    }

    private fun parseBooleanValue(values: ContentValues?, key: String, defaultValue: Boolean): Boolean {
        if (values?.containsKey(key) != true) return defaultValue
        val raw = values.get(key)
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> raw == "1" || raw.equals("true", ignoreCase = true)
            else -> defaultValue
        }
    }

    private fun deleteAppInfoByPackageName(uri: Uri): Int = runBlocking {
        val packageName = uri.lastPathSegment.orEmpty()
        if (packageName.isBlank()) {
            return@runBlocking 0
        }
        val dao = mForwardDatabase!!.forwardAppInfoDao()
        val app = dao.byPackage(packageName) ?: return@runBlocking 0
        dao.delete(app)
        1
    }

    private fun getRetentionDays(ctx: Context): Bundle? {
        val days = runBlocking {
            AppPreferencesDataStore.getInt(
                ctx,
                RelayPrefConst.KEY_RUNTIME_LOG_RETENTION_DAYS,
                RelayPrefConst.RUNTIME_LOG_RETENTION_DAYS_DEFAULT,
            )
        }.coerceAtLeast(RelayPrefConst.RUNTIME_LOG_RETENTION_DAYS_MIN)
        return Bundle().apply {
            putInt(RuntimeStateProviderContract.RESULT_RETENTION_DAYS, days)
        }
    }

    private suspend fun trimOldRecordsIfNeeded(ctx: Context, dao: ForwardEventDao, msg: ForwardEventEntity) {
        if (msg.msgType == MessagePlaneRecord.MSG_TYPE) {
            trimMessagePlaneRecordsIfNeeded(ctx, dao)
            return
        }
        val channel = channelOf(msg)
        val limit = CodeRecordTrimPolicy.resolveLimit(
            readString = { key, default -> AppPreferencesDataStore.getString(ctx, key, default) },
            limitKey = CodeRecordTrimPolicy.limitKeyFor(channel, limitKeys),
            defaultLimitKey = RelayPrefConst.KEY_HISTORY_LIMIT,
        )
        val outdated = CodeRecordTrimPolicy.selectOutdated(
            // Message-plane rows must not join a kit channel bucket: the kit
            // enum is frozen at four channels and [channelOf]'s else arm would
            // otherwise trim them on the SMS_CODE limit.
            records = dao.getAll().filterNot { it.msgType == MessagePlaneRecord.MSG_TYPE },
            incomingChannel = channel,
            limit = limit,
            channelOf = ::channelOf,
            dateOf = { it.date },
        )
        if (outdated.isNotEmpty()) dao.deleteInTx(outdated)
    }

    /**
     * Host-local trim bucket for [MessagePlaneRecord.MSG_TYPE] rows, keeping
     * the same "reserve newest N" semantics as [CodeRecordTrimPolicy].
     */
    private suspend fun trimMessagePlaneRecordsIfNeeded(ctx: Context, dao: ForwardEventDao) {
        val limit = CodeRecordTrimPolicy.resolveLimit(
            readString = { key, default -> AppPreferencesDataStore.getString(ctx, key, default) },
            limitKey = RelayPrefConst.KEY_HISTORY_LIMIT_MESSAGE_PLANE,
            defaultLimitKey = RelayPrefConst.KEY_HISTORY_LIMIT,
        )
        if (limit <= 0) return
        val matching = dao.getAll()
            .filter { it.msgType == MessagePlaneRecord.MSG_TYPE }
            .sortedBy { it.date }
        if (matching.size < limit) return
        dao.deleteInTx(matching.take(matching.size - limit + 1))
    }

    private fun channelOf(record: ForwardEventEntity): CodeRecordChannel = when (record.msgType) {
        ForwardEventEntity.MSG_TYPE_APP_NOTIFY -> CodeRecordChannel.APP_NOTIFY
        ForwardEventEntity.MSG_TYPE_CALL_NOTIFY -> CodeRecordChannel.CALL_NOTIFY
        ForwardEventEntity.MSG_TYPE_SMS -> if (!record.smsCode.isNullOrBlank()) CodeRecordChannel.SMS_CODE else CodeRecordChannel.SMS_PLAIN
        else -> CodeRecordChannel.SMS_CODE
    }

    private val limitKeys = CodeRecordTrimPolicy.LimitKeys(
        appNotify = RelayPrefConst.KEY_HISTORY_LIMIT_APP_NOTIFY,
        callNotify = RelayPrefConst.KEY_HISTORY_LIMIT_CALL_NOTIFY,
        codeSms = RelayPrefConst.KEY_HISTORY_LIMIT_CODE,
        plainSms = RelayPrefConst.KEY_HISTORY_LIMIT_PLAIN_SMS,
    )

    companion object {
        private const val PATH_SMS_MSG = "sms_msg"
        private const val PATH_SMS_CODE_RULE = "sms_code_rule"
        private const val PATH_APP_INFO = "app_info"
        private const val PATH_AUTO_INPUT_EVENT = "auto_input_event"
        private const val KEY_DEDUPLICATE = "deduplicate"
        private const val QUERY_DUPLICATE = "duplicate"

        private const val SMS_MSG_DIR = 0
        private const val SMS_MSG_ID = 1
        private const val SMS_CODE_RULE_DIR = 2
        private const val SMS_CODE_RULE_ID = 3
        private const val APP_INFO_DIR = 4
        private const val APP_INFO_ITEM = 5
        private const val AUTO_INPUT_EVENT_DIR = 6
        private const val MAX_RUNTIME_GATE_ENTRIES = 4_096
        private const val MAX_RUNTIME_STATE_VALUE_LENGTH = 256

        // The authority must come from the MODULE id, never from the ambient package name: inside
        // a hook process the ambient package is the hooked app (com.android.phone etc.), so an
        // authority derived from it addresses a provider that does not exist and silently no-ops.
        fun authority(): String = RuntimeStateProviderAddress.authorityOf(BuildConfig.APPLICATION_ID)

        fun authority(@Suppress("UNUSED_PARAMETER") context: Context): String = authority()

        fun smsMsgContentUri(@Suppress("UNUSED_PARAMETER") context: Context): Uri =
            Uri.parse("content://${authority()}/$PATH_SMS_MSG")

        fun smsCodeRuleContentUri(@Suppress("UNUSED_PARAMETER") context: Context): Uri =
            Uri.parse("content://${authority()}/$PATH_SMS_CODE_RULE")

        fun appInfoContentUri(@Suppress("UNUSED_PARAMETER") context: Context): Uri =
            Uri.parse("content://${authority()}/$PATH_APP_INFO")

        fun autoInputEventContentUri(@Suppress("UNUSED_PARAMETER") context: Context): Uri =
            Uri.parse("content://${authority()}/$PATH_AUTO_INPUT_EVENT")
    }

    private data class SmsMsgInsertOutcome(
        val id: Long,
        val duplicate: Boolean,
    )
}

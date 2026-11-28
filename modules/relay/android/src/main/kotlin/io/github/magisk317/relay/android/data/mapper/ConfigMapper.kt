package io.github.magisk317.relay.android.data.mapper

import io.github.magisk317.relay.android.data.db.legacy.entity.LegacyAppInfo as AppInfo
import io.github.magisk317.relay.android.data.db.legacy.entity.LegacyForwardFilterRule as ForwardFilterRule
import io.github.magisk317.relay.android.data.db.legacy.entity.LegacyRule as Rule
import io.github.magisk317.relay.android.data.db.legacy.entity.LegacySender as Sender
import io.github.magisk317.relay.android.data.db.legacy.entity.LegacySmsMsg as SmsMsg
import io.github.magisk317.smscode.runtime.contract.record.SmsMsgRecordData
import io.github.magisk317.smscode.db.entity.SmsCodeRule
import io.github.magisk317.relay.android.data.db.legacy.entity.LegacyNotifyRouteRule as NotifyRouteRule
import io.github.magisk317.forward.engine.model.AppInfoData
import io.github.magisk317.forward.engine.model.AppInfoImpl
import io.github.magisk317.forward.engine.model.AppCodeRuleData
import io.github.magisk317.forward.engine.model.AppCodeRuleImpl
import io.github.magisk317.forward.engine.model.NotifyRouteRuleData
import io.github.magisk317.forward.engine.model.ReadRecordData
import io.github.magisk317.forward.engine.model.ReadRecordDataImpl
import io.github.magisk317.forward.engine.model.NotifyRouteRuleImpl
import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.SenderSubscription
import io.github.magisk317.forward.engine.sender.SenderActiveSchedule
import io.github.magisk317.forward.engine.sender.SenderActiveScheduleEvaluator
import io.github.magisk317.forward.contract.json.RelayJson

object ConfigMapper {
    fun Rule.toDomain(): io.github.magisk317.forward.engine.model.Rule = io.github.magisk317.forward.engine.model.Rule(
        id = id,
        type = type,
        filed = filed,
        check = check,
        value = value,
        senderId = senderId,
        smsTemplate = smsTemplate,
        regexReplace = regexReplace,
        simSlot = simSlot,
        status = status,
        time = time,
        senderList = senderList.map { it.toDomain() },
        senderLogic = senderLogic,
        silentPeriodStart = silentPeriodStart,
        silentPeriodEnd = silentPeriodEnd,
        silentDayOfWeek = silentDayOfWeek,
        title = title
    )

    fun io.github.magisk317.forward.engine.model.Rule.toEntity(): Rule = Rule(
        id = id,
        type = type,
        filed = filed,
        check = check,
        value = value,
        senderId = senderId,
        smsTemplate = smsTemplate,
        regexReplace = regexReplace,
        simSlot = simSlot,
        status = status,
        time = time,
        senderList = senderList.map { it.toEntity() },
        senderLogic = senderLogic,
        silentPeriodStart = silentPeriodStart,
        silentPeriodEnd = silentPeriodEnd,
        silentDayOfWeek = silentDayOfWeek,
        title = title
    )

    fun Sender.toDomain(): io.github.magisk317.forward.engine.model.Sender = io.github.magisk317.forward.engine.model.Sender(
        id = id,
        type = type,
        name = name,
        jsonSetting = jsonSetting,
        status = status,
        time = time,
        subscriptions = buildSet {
            if (receiveCode == 1) add(SenderSubscription.SMS_CODE)
            if (receiveNonCode == 1) add(SenderSubscription.SMS_PLAIN)
            if (receiveAppNotify == 1) add(SenderSubscription.APP_NOTIFY)
            if (receiveCallNotify == 1) add(SenderSubscription.CALL_NOTIFY)
        },
        activeSchedule = parseActiveSchedule(activeScheduleJson),
        priority = priority,
        customTemplate = customTemplate,
    )

    fun io.github.magisk317.forward.engine.model.Sender.toEntity(): Sender = Sender(
        id = id,
        type = type,
        name = name,
        jsonSetting = jsonSetting,
        status = status,
        time = time,
        receiveCode = if (SenderSubscription.SMS_CODE in subscriptions) 1 else 0,
        receiveNonCode = if (SenderSubscription.SMS_PLAIN in subscriptions) 1 else 0,
        receiveAppNotify = if (SenderSubscription.APP_NOTIFY in subscriptions) 1 else 0,
        receiveCallNotify = if (SenderSubscription.CALL_NOTIFY in subscriptions) 1 else 0,
        activeScheduleJson = RelayJson.encode(
            SenderActiveSchedule.serializer(),
            SenderActiveScheduleEvaluator.sanitize(activeSchedule),
        ),
        priority = priority,
        customTemplate = customTemplate,
    )

    fun AppInfoData.toEntity(): AppInfo = AppInfo(
        packageName = packageName,
        label = label,
        blocked = blocked,
        forwarding = sourceMode == AppSourceMode.ENABLED,
        forwardingConfigured = sourceMode != AppSourceMode.UNCONFIGURED,
        notifyTemplate = notifyTemplate,
    )

    fun AppInfo.toDomain(): AppInfoData = AppInfoImpl(
        packageName = packageName,
        label = label,
        blocked = blocked,
        sourceMode = when {
            forwarding -> AppSourceMode.ENABLED
            forwardingConfigured -> AppSourceMode.DISABLED
            else -> AppSourceMode.UNCONFIGURED
        },
        notifyTemplate = notifyTemplate,
    )

    fun AppCodeRuleData.toEntity(): SmsCodeRule = SmsCodeRule(
        company = company,
        codeKeyword = codeKeyword,
        codeRegex = codeRegex,
        id = id,
    )

    fun SmsCodeRule.toDomain(): AppCodeRuleData = AppCodeRuleImpl(
        id = id ?: 0L,
        company = company,
        codeKeyword = codeKeyword,
        codeRegex = codeRegex,
    )

    fun NotifyRouteRuleData.toEntity(): NotifyRouteRule = NotifyRouteRule(
        id = id,
        scope = scope,
        packageName = packageName,
        senderId = senderId,
        updateTime = updateTime,
    )

    fun NotifyRouteRule.toDomain(): NotifyRouteRuleData = NotifyRouteRuleImpl(
        id = id,
        scope = scope,
        packageName = packageName,
        senderId = senderId,
        updateTime = updateTime,
    )

    fun ReadRecordData.toSmsMsgEntity(): SmsMsg = SmsMsg(
        id = id,
        sender = sender,
        body = body,
        date = date,
        processedTime = processedTime,
        company = company,
        smsCode = smsCode,
        packageName = packageName,
        notifyChannelId = notifyChannelId,
        simSlot = simSlot,
        subId = subId,
        contactName = contactName,
        phoneArea = phoneArea,
        forwardStatus = forwardStatus,
        forwardTarget = forwardTarget,
        forwardMessage = forwardMessage,
        forwardTime = forwardTime,
        msgType = msgType,
        callType = callType,
        sessionKey = sessionKey,
    )

    fun SmsMsg.toRecordData(): ReadRecordData = ReadRecordDataImpl(
        id = id ?: 0L,
        sender = sender,
        body = body,
        date = date,
        processedTime = processedTime,
        company = company,
        smsCode = smsCode,
        packageName = packageName,
        notifyChannelId = notifyChannelId,
        simSlot = simSlot,
        subId = subId,
        contactName = contactName,
        phoneArea = phoneArea,
        forwardStatus = forwardStatus,
        forwardTarget = forwardTarget,
        forwardMessage = forwardMessage,
        forwardTime = forwardTime,
        msgType = msgType,
        callType = callType,
        sessionKey = sessionKey,
    )

    fun SmsMsgRecordData.toRecordData(): ReadRecordData = ReadRecordDataImpl(
        id = id ?: 0L,
        sender = sender,
        body = body,
        date = date,
        processedTime = processedTime,
        company = company,
        smsCode = smsCode,
        packageName = packageName,
        notifyChannelId = notifyChannelId,
        simSlot = simSlot,
        subId = subId,
        contactName = contactName,
        phoneArea = phoneArea,
        forwardStatus = 0,
        forwardTarget = null,
        forwardMessage = null,
        forwardTime = 0L,
        msgType = msgType,
        callType = callType,
        sessionKey = sessionKey,
    )

    fun ForwardFilterRule.toDomain(): io.github.magisk317.forward.engine.model.ForwardFilterRule = io.github.magisk317.forward.engine.model.ForwardFilterRule(
        id = id,
        msgType = msgType,
        scopeType = scopeType,
        scopeKey = scopeKey,
        senderId = senderId,
        policy = policy,
        matchMode = matchMode,
        pattern = pattern,
        enabled = enabled,
        updateTime = updateTime
    )

    fun io.github.magisk317.forward.engine.model.ForwardFilterRule.toEntity(): ForwardFilterRule = ForwardFilterRule(
        id = id,
        msgType = msgType,
        scopeType = scopeType,
        scopeKey = scopeKey,
        senderId = senderId,
        policy = policy,
        matchMode = matchMode,
        pattern = pattern,
        enabled = enabled,
        updateTime = updateTime
    )

    private fun parseActiveSchedule(json: String): SenderActiveSchedule {
        if (json.isBlank()) return SenderActiveSchedule()
        val parsed = runCatching { RelayJson.decode(SenderActiveSchedule.serializer(), json) }.getOrNull()
        return SenderActiveScheduleEvaluator.sanitize(parsed)
    }
}

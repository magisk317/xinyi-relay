package io.github.magisk317.relay.contract.model
import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.SenderSubscription
import io.github.magisk317.forward.contract.model.ForwardCommonConfig
import io.github.magisk317.forward.contract.model.SenderActiveSchedule

import io.github.magisk317.relay.contract.settings.AdvancedSettingsSnapshot
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.DiagnosticsSettingsSnapshot
import io.github.magisk317.relay.contract.settings.OverviewSettingsSnapshot
import io.github.magisk317.relay.contract.settings.RecordSettingsSnapshot
import io.github.magisk317.relay.contract.settings.SimRemarkSettingsSnapshot
import io.github.magisk317.relay.contract.settings.SmsBlacklistSettingsSnapshot
import io.github.magisk317.relay.contract.settings.SpecialAlertSettingsSnapshot
import kotlinx.serialization.Serializable

@Serializable
data class LocalConfigMirrorPayload(
    val controlPlane: ControlPlaneConfigSnapshot,
    val general: MirrorGeneralSettings,
    val verification: MirrorVerificationSettings,
    val relay: MirrorRelaySettings,
    val diagnostics: DiagnosticsSettingsSnapshot,
    val advanced: AdvancedSettingsSnapshot,
    val specialAlerts: SpecialAlertSettingsSnapshot,
    val records: RecordSettingsSnapshot,
    val smsBlacklist: SmsBlacklistSettingsSnapshot,
    val simRemarks: SimRemarkSettingsSnapshot,
    val forwardCommon: ForwardCommonConfig,
    val appNotifyTemplate: String,
    val callNotifyTemplate: String,
    val overview: OverviewSettingsSnapshot,
    val senders: List<SnapshotSender>,
    val rules: List<SnapshotRule>,
    val smsCodeRules: List<SnapshotSmsCodeRule>,
    val deviceAppInfos: Map<String, List<SnapshotAppInfo>>? = null,
    val notifyRoutes: List<SnapshotNotifyRouteRule>,
    val forwardFilters: List<SnapshotForwardFilterRule>,
    val scheduledTasks: List<SnapshotScheduledTask>? = null,
)

@Serializable
data class MirrorGeneralSettings(
    val accordionMode: Boolean,
)

@Serializable
data class MirrorVerificationSettings(
    val copyToClipboard: Boolean,
    val showToast: Boolean,
    val showCodeNotification: Boolean,
    val autoCancelNotification: Boolean,
    val notificationRetentionTime: String,
    val autoInputEnabled: Boolean,
    val autoEnterEnabled: Boolean,
    val autoInputDelay: String,
    val autoInputInterval: String,
    val relayKeywords: String,
    val blockSmsEnabled: Boolean,
    val markAsReadEnabled: Boolean,
    val deleteSmsEnabled: Boolean,
)

@Serializable
data class MirrorRelaySettings(
    val forwardContentMaskEnabled: Boolean,
    val smsForwardDedupWindowSec: Int,
)

@Serializable
data class SnapshotScheduledTask(
    val syncId: String = "",
    val name: String = "",
    val taskType: String = "sms",
    val cronExpression: String = "",
    val simSlot: Int = 0,
    val mobiles: String = "",
    val content: String = "",
    val status: Int = 1,
    val createdAt: Long = 0L,
    val conflictId: String? = null,
    val conflictSide: String = "",
    val conflictPreviousStatus: Int? = null,
    val syncDeleted: Boolean = false,
)

@Serializable
data class SnapshotSender(
    val id: Long = 0L,
    val type: Int = 1,
    val name: String = "",
    val jsonSetting: String = "",
    val status: Int = 1,
    val time: Long = 0L,
    val subscriptions: List<SenderSubscription>,
    val activeSchedule: SenderActiveSchedule = SenderActiveSchedule(),
    val priority: Int = 0,
    val customTemplate: String = "",
)

@Serializable
data class SnapshotRule(
    val id: Long = 0L,
    val type: String = "sms",
    val filed: String = "transpond_all",
    val check: String = "is",
    val value: String = "",
    val senderId: Long = 0L,
    val smsTemplate: String = "",
    val regexReplace: String = "",
    val simSlot: String = "",
    val status: Int = 1,
    val time: Long = 0L,
    val senderList: List<SnapshotSender> = emptyList(),
    val senderLogic: String = "ALL",
    val silentPeriodStart: Int = 0,
    val silentPeriodEnd: Int = 0,
    val silentDayOfWeek: String = "",
    val title: String = "",
)

@Serializable
data class SnapshotAppInfo(
    val packageName: String = "",
    val label: String? = null,
    val blocked: Boolean = false,
    val sourceMode: AppSourceMode = AppSourceMode.UNCONFIGURED,
    val notifyTemplate: String = "",
)

@Serializable
data class SnapshotSmsCodeRule(
    val company: String? = null,
    val codeKeyword: String = "",
    val codeRegex: String = "",
    val id: Long = 0L,
)

@Serializable
data class SnapshotNotifyRouteRule(
    val id: Long = 0L,
    val scope: Int,
    val packageName: String,
    val senderId: Long,
    val updateTime: Long = 0L,
)

@Serializable
data class SnapshotForwardFilterRule(
    val id: Long = 0L,
    val msgType: String,
    val scopeType: String,
    val scopeKey: String = "",
    val senderId: Long = 0L,
    val policy: String,
    val matchMode: String,
    val pattern: String,
    val enabled: Int = 1,
    val updateTime: Long = 0L,
)
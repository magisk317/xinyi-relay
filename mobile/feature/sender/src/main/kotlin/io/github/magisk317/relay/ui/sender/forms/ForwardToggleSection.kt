package io.github.magisk317.relay.ui.sender.forms

import io.github.magisk317.uikit.common.showLatestSnackbar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.forward.engine.sender.SenderActiveSchedule
import io.github.magisk317.forward.contract.constant.SenderSubscription
import io.github.magisk317.uikit.foundation.LocalSnackbarHostState
import io.github.magisk317.relay.ui.sender.SenderCustomTemplateDialog
import io.github.magisk317.uikit.preference.AppSwitch
import io.github.magisk317.uikit.surface.AppCard
import io.github.magisk317.uikit.surface.AppIcon
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.theme.AppColorRole
import io.github.magisk317.uikit.theme.appColor
import kotlinx.coroutines.launch

data class SenderNotifyScopeEntry(
    val senderId: Long,
    val summary: String,
    val onClick: (Long) -> Unit,
)

data class SenderForwardFilterEntry(
    val senderId: Long,
    val summary: String,
    val onClick: (Long) -> Unit,
)

data class SenderActiveScheduleEntry(
    val schedule: SenderActiveSchedule,
    val onChange: (SenderActiveSchedule) -> Unit,
)

val LocalSenderNotifyScopeEntry = staticCompositionLocalOf<SenderNotifyScopeEntry?> { null }
val LocalSenderForwardFilterEntry = staticCompositionLocalOf<SenderForwardFilterEntry?> { null }
val LocalSenderActiveScheduleEntry = staticCompositionLocalOf<SenderActiveScheduleEntry?> { null }

@Composable
fun ForwardToggleSection(
    subscriptions: Set<SenderSubscription>,
    onSubscriptionsChange: (Set<SenderSubscription>) -> Unit,
    customTemplate: String,
    onCustomTemplateChange: (String) -> Unit,
    activeSchedule: SenderActiveSchedule,
    onActiveScheduleChange: (SenderActiveSchedule) -> Unit,
) {
    val notifyScopeEntry = LocalSenderNotifyScopeEntry.current
    val forwardFilterEntry = LocalSenderForwardFilterEntry.current
    val context = LocalContext.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    var showActiveScheduleDialog by remember { mutableStateOf(false) }
    var showCustomTemplateDialog by remember { mutableStateOf(false) }
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, appColor(AppColorRole.Outline)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppText(stringResource(R.string.sender_subscriptions_title), role = AppTextRole.Subtitle)
            AppText(
                text = stringResource(R.string.sender_subscriptions_summary),
                role = AppTextRole.BodySmall,
                color = appColor(AppColorRole.OnSurfaceVariant),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SenderSubscriptionItem(
                    modifier = Modifier.weight(1f),
                    title = stringResource(R.string.sender_subscription_sms_code),
                    checked = SenderSubscription.SMS_CODE in subscriptions,
                    onCheckedChange = { checked ->
                        onSubscriptionsChange(subscriptions.withSubscription(SenderSubscription.SMS_CODE, checked))
                    },
                )
                SenderSubscriptionItem(
                    modifier = Modifier.weight(1f),
                    title = stringResource(R.string.sender_subscription_sms_plain),
                    checked = SenderSubscription.SMS_PLAIN in subscriptions,
                    onCheckedChange = { checked ->
                        onSubscriptionsChange(subscriptions.withSubscription(SenderSubscription.SMS_PLAIN, checked))
                    },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SenderSubscriptionItem(
                    modifier = Modifier.weight(1f),
                    title = stringResource(R.string.sender_subscription_app_notify),
                    checked = SenderSubscription.APP_NOTIFY in subscriptions,
                    onCheckedChange = { checked ->
                        onSubscriptionsChange(subscriptions.withSubscription(SenderSubscription.APP_NOTIFY, checked))
                    },
                )
                SenderSubscriptionItem(
                    modifier = Modifier.weight(1f),
                    title = stringResource(R.string.sender_subscription_call_notify),
                    checked = SenderSubscription.CALL_NOTIFY in subscriptions,
                    onCheckedChange = { checked ->
                        onSubscriptionsChange(subscriptions.withSubscription(SenderSubscription.CALL_NOTIFY, checked))
                    },
                )
            }
            ForwardConfigActionItem(
                title = stringResource(R.string.sender_active_schedule_title),
                summary = buildSenderActiveScheduleSummary(activeSchedule, context),
                onClick = { showActiveScheduleDialog = true },
            )
            ForwardConfigActionItem(
                title = stringResource(R.string.sender_custom_template_title),
                summary = if (customTemplate.isBlank()) {
                    stringResource(R.string.sender_custom_template_summary_default)
                } else {
                    stringResource(R.string.sender_custom_template_summary_configured)
                },
                onClick = { showCustomTemplateDialog = true },
            )
            if (notifyScopeEntry != null && notifyScopeEntry.senderId > 0L) {
                ForwardConfigActionItem(
                    title = stringResource(R.string.title_notification_rules),
                    summary = notifyScopeEntry.summary,
                    onClick = { notifyScopeEntry.onClick(notifyScopeEntry.senderId) },
                )
            }
            if (forwardFilterEntry != null && forwardFilterEntry.senderId > 0L) {
                ForwardConfigActionItem(
                    title = stringResource(R.string.forward_filter_sender_title),
                    summary = forwardFilterEntry.summary,
                    onClick = { forwardFilterEntry.onClick(forwardFilterEntry.senderId) },
                )
            }
        }
    }
    if (showActiveScheduleDialog) {
        SenderActiveScheduleDialog(
            schedule = activeSchedule,
            onDismiss = { showActiveScheduleDialog = false },
            onConfirm = { nextSchedule ->
                onActiveScheduleChange(nextSchedule)
                scope.launch {
                    snackbarHostState.showLatestSnackbar(context.getString(R.string.pref_sync_snackbar))
                }
                showActiveScheduleDialog = false
            },
        )
    }
    if (showCustomTemplateDialog) {
        SenderCustomTemplateDialog(
            template = customTemplate,
            onDismiss = { showCustomTemplateDialog = false },
            onSave = { nextTemplate ->
                onCustomTemplateChange(nextTemplate)
                showCustomTemplateDialog = false
            },
        )
    }
}

@Composable
private fun SenderSubscriptionItem(
    modifier: Modifier,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            AppText(title, role = AppTextRole.Body)
        }
        AppSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun Set<SenderSubscription>.withSubscription(
    subscription: SenderSubscription,
    enabled: Boolean,
): Set<SenderSubscription> = buildSet {
    addAll(this@withSubscription)
    if (enabled) add(subscription) else remove(subscription)
}

@Composable
private fun ForwardConfigActionItem(
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            AppText(title, role = AppTextRole.Body)
            AppText(
                text = summary,
                role = AppTextRole.BodySmall,
                color = appColor(AppColorRole.OnSurfaceVariant),
            )
        }
        AppIcon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = appColor(AppColorRole.OnSurfaceVariant),
        )
    }
}

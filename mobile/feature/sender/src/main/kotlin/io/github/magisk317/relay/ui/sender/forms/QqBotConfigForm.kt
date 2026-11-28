package io.github.magisk317.relay.ui.sender.forms

import androidx.compose.runtime.Composable
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.forward.engine.sender.SenderType
import io.github.magisk317.forward.sender.SenderSettingDraft
import io.github.magisk317.relay.ui.sender.SenderViewModel

private val QqBotTargetTypeOptionLabels = mapOf(
    "group" to R.string.sender_segment_qq_group,
    "user" to R.string.sender_segment_qq_user,
)

private val QqBotVisibleFields = listOf(
    SchemaSenderFormFieldSpec(
        name = "appId",
        labelRes = R.string.sender_form_label_app_id,
    ),
    SchemaSenderFormFieldSpec(
        name = "appSecret",
        labelRes = R.string.sender_form_label_app_secret,
        isSecret = true,
    ),
    SchemaSenderFormFieldSpec(
        name = "targetType",
        labelRes = R.string.sender_form_label_qq_target_type,
        optionLabelRes = QqBotTargetTypeOptionLabels,
    ),
    SchemaSenderFormFieldSpec(
        name = "targetId",
        labelRes = R.string.sender_form_label_qq_target_id_required,
        supportingTextRes = R.string.sender_form_label_qq_target_id_hint,
    ),
    SchemaSenderFormFieldSpec(
        name = "msgType",
        labelRes = R.string.sender_form_label_message_type,
        optionLabelRes = MessageTypeOptionLabels,
    ),
    SchemaSenderFormFieldSpec(
        name = "titleTemplate",
        labelRes = R.string.sender_form_title_template_label,
        placeholderRes = R.string.sender_form_title_template_placeholder,
    ),
)

@Composable
fun QqBotConfigForm(senderId: Long, onBack: () -> Unit, viewModel: SenderViewModel) {
    SchemaSenderConfigForm(
        senderId = senderId,
        senderType = SenderType.QQ_BOT,
        channel = "QQBot",
        fields = QqBotVisibleFields,
        onBack = onBack,
        viewModel = viewModel,
        normalizeDraft = ::qqBotVisibleDraft,
    )
}

private fun qqBotVisibleDraft(draft: SenderSettingDraft): SenderSettingDraft {
    return draft.keepOnlyFields(QqBotVisibleFields.map { it.name })
}

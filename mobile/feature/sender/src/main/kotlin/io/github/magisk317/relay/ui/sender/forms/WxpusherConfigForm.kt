package io.github.magisk317.relay.ui.sender.forms

import androidx.compose.runtime.Composable
import io.github.magisk317.forward.engine.sender.SenderType
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.relay.ui.sender.SenderViewModel

private val WxpusherVisibleFields = listOf(
    SchemaSenderFormFieldSpec("appToken", R.string.sender_form_label_wxpusher_app_token, isSecret = true),
    SchemaSenderFormFieldSpec("uids", R.string.sender_form_label_wxpusher_uids),
    SchemaSenderFormFieldSpec("topicIds", R.string.sender_form_label_wxpusher_topic_ids),
    SchemaSenderFormFieldSpec("spt", R.string.sender_form_label_wxpusher_spt, isSecret = true),
    SchemaSenderFormFieldSpec("contentType", R.string.sender_form_label_wxpusher_content_type),
    SchemaSenderFormFieldSpec("summary", R.string.sender_form_label_wxpusher_summary),
    SchemaSenderFormFieldSpec(
        name = "channelRegex",
        labelRes = R.string.sender_form_label_channel_regex_optional,
        supportingTextRes = R.string.sender_form_channel_regex_hint,
        minLines = 3,
    ),
    SchemaSenderFormFieldSpec("titleTemplate", R.string.sender_form_title_template_label, R.string.sender_form_title_template_placeholder),
)

@Composable
fun WxpusherConfigForm(senderId: Long, onBack: () -> Unit, viewModel: SenderViewModel) {
    SchemaSenderConfigForm(senderId, SenderType.WXPUSHER, "WxPusher", WxpusherVisibleFields, onBack, viewModel)
}

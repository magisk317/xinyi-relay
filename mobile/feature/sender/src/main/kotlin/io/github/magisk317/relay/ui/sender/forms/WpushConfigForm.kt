package io.github.magisk317.relay.ui.sender.forms

import androidx.compose.runtime.Composable
import io.github.magisk317.forward.engine.sender.SenderType
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.relay.ui.sender.SenderViewModel

private val WpushVisibleFields = listOf(
    SchemaSenderFormFieldSpec("apiKey", R.string.sender_form_label_wpush_api_key, isSecret = true),
    SchemaSenderFormFieldSpec("channel", R.string.sender_form_label_delivery_channel),
    SchemaSenderFormFieldSpec("topicCode", R.string.sender_form_label_topic_code_optional),
    SchemaSenderFormFieldSpec("titleTemplate", R.string.sender_form_title_template_label, R.string.sender_form_title_template_placeholder),
)

@Composable
fun WpushConfigForm(senderId: Long, onBack: () -> Unit, viewModel: SenderViewModel) {
    SchemaSenderConfigForm(senderId, SenderType.WPUSH, "WPUSH", WpushVisibleFields, onBack, viewModel)
}

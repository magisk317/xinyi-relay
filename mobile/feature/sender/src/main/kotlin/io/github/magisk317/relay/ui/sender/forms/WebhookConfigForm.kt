package io.github.magisk317.relay.ui.sender.forms

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.forward.engine.sender.SenderType
import io.github.magisk317.relay.mobilefeature.sender.BuildConfig
import io.github.magisk317.forward.sender.SenderSettingDraft
import io.github.magisk317.relay.ui.sender.SenderViewModel

private val WebhookVisibleFields = listOf(
    SchemaSenderFormFieldSpec(
        name = "webServer",
        labelRes = R.string.sender_form_label_full_webhook_url_required,
        supportingTextRes = if (BuildConfig.ALLOW_HTTP_WEBHOOK) {
            R.string.sender_form_webhook_hint_http_https
        } else {
            R.string.sender_form_webhook_hint_https_only
        },
    ),
    SchemaSenderFormFieldSpec(
        name = "secret",
        labelRes = R.string.sender_form_label_signature_secret_optional,
    ),
    SchemaSenderFormFieldSpec(
        name = "method",
        labelRes = R.string.sender_form_label_method,
        optionLabelRes = mapOf(
            "GET" to R.string.sender_segment_get,
            "POST" to R.string.sender_segment_post,
        ),
    ),
    SchemaSenderFormFieldSpec(
        name = "webParams",
        labelRes = R.string.sender_form_label_custom_webparams_optional,
        minLines = 3,
    ),
    SchemaSenderFormFieldSpec(
        name = "headers",
        labelRes = R.string.sender_form_label_custom_headers_json_optional,
        supportingTextRes = R.string.sender_form_label_custom_headers_json_example,
        minLines = 2,
    ),
    SchemaSenderFormFieldSpec(
        name = "channelRegex",
        labelRes = R.string.sender_form_label_channel_regex_optional,
        supportingTextRes = R.string.sender_form_channel_regex_hint,
        minLines = 3,
    ),
    SchemaSenderFormFieldSpec(
        name = "clientCert",
        labelRes = R.string.sender_form_label_client_cert_optional,
        supportingTextRes = R.string.sender_form_client_cert_example,
        minLines = 4,
    ),
    SchemaSenderFormFieldSpec(
        name = "clientCertPassword",
        labelRes = R.string.sender_form_label_client_cert_password,
        visible = { it.string("clientCert").isNotBlank() },
        isSecret = true,
    ),
    SchemaSenderFormFieldSpec(
        name = "caCert",
        labelRes = R.string.sender_form_label_ca_cert_optional,
        supportingTextRes = R.string.sender_form_ca_cert_example,
        minLines = 3,
    ),
)

@Composable
fun WebhookConfigForm(senderId: Long, onBack: () -> Unit, viewModel: SenderViewModel) {
    val context = LocalContext.current
    SchemaSenderConfigForm(
        senderId = senderId,
        senderType = SenderType.WEBHOOK,
        channel = "Webhook",
        fields = WebhookVisibleFields,
        onBack = onBack,
        viewModel = viewModel,
        normalizeDraft = ::webhookVisibleDraft,
        validateDraft = { draft, status ->
            val webServer = draft.string("webServer").trim()
            if (status != 0 && !BuildConfig.ALLOW_HTTP_WEBHOOK && webServer.startsWith("http://", ignoreCase = true)) {
                context.getString(R.string.sender_form_https_only_webhook)
            } else {
                null
            }
        },
    )
}

private fun webhookVisibleDraft(draft: SenderSettingDraft): SenderSettingDraft {
    return draft
        .withString("proxyType", "DIRECT")
        .keepOnlyFields(WebhookVisibleFields.map { it.name } + "proxyType")
}

package io.github.magisk317.relay.ui.sender.forms

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.forward.engine.sender.SenderType
import io.github.magisk317.forward.sender.SenderSettingDraft
import io.github.magisk317.forward.sender.WechatClawBotQrAction
import io.github.magisk317.forward.sender.WechatClawBotBindingProvider
import io.github.magisk317.relay.ui.sender.SenderViewModel
import io.github.magisk317.uikit.common.showLatestSnackbar
import io.github.magisk317.uikit.foundation.LocalSnackbarHostState
import io.github.magisk317.uikit.surface.AppCard
import io.github.magisk317.uikit.surface.AppPrimaryButton
import io.github.magisk317.uikit.surface.AppSecondaryButton
import io.github.magisk317.uikit.surface.AppTextField
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.theme.AppColorRole
import io.github.magisk317.uikit.theme.appColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val WECHAT_BIND_QR_SIZE = 480
private const val WECHAT_BIND_POLL_INTERVAL_MS = 2_000L
private const val WECHAT_DEFAULT_API_BASE_URL = "https://ilinkai.weixin.qq.com"

private val WechatClawBotVisibleFields = listOf(
    SchemaSenderFormFieldSpec(
        name = "botToken",
        labelRes = R.string.sender_form_label_wechat_bot_token,
        isSecret = true,
    ),
    SchemaSenderFormFieldSpec(
        name = "ilinkUserId",
        labelRes = R.string.sender_form_label_wechat_ilink_user_id,
        supportingTextRes = R.string.sender_form_label_wechat_ilink_user_id_hint,
    ),
    SchemaSenderFormFieldSpec(
        name = "titleTemplate",
        labelRes = R.string.sender_form_title_template_label,
        placeholderRes = R.string.sender_form_title_template_placeholder,
    ),
)

@Composable
fun WechatClawBotConfigForm(senderId: Long, onBack: () -> Unit, viewModel: SenderViewModel) {
    SchemaSenderConfigForm(
        senderId = senderId,
        senderType = SenderType.WECHAT_CLAWBOT,
        channel = "WechatClawBot",
        fields = WechatClawBotVisibleFields,
        onBack = onBack,
        viewModel = viewModel,
        normalizeDraft = ::wechatClawBotVisibleDraft,
        extraContent = { draft, updateDraft ->
            WechatClawBotBindingSection(draft = draft, updateDraft = updateDraft)
        },
    )
}

private fun wechatClawBotVisibleDraft(draft: SenderSettingDraft): SenderSettingDraft {
    return draft.keepOnlyFields(WechatClawBotVisibleFields.map { it.name } + "apiBaseUrl")
}

/**
 * QR binding flow for the WeChat ClawBot channel. The protocol is per-account: the user
 * scans a QR inside 我 > 设置 > 插件 > 微信ClawBot (gray release only), the status
 * long-poll then yields the bot token plus the bound iLink user id. A phone-PIN
 * verification step may appear between "scanned" and "confirmed"; when it does, the
 * loop pauses and the entered code is re-submitted with the next poll.
 */
@Composable
private fun WechatClawBotBindingSection(
    draft: SenderSettingDraft,
    updateDraft: (SenderSettingDraft) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current
    val unboundText = stringResource(R.string.sender_form_wechat_status_unbound)
    val expiredText = stringResource(R.string.sender_form_wechat_status_expired)
    val errorPrefix = stringResource(R.string.sender_form_wechat_status_failed)
    val pinBlockedText = stringResource(R.string.sender_form_wechat_status_pin_blocked)
    val alreadyBoundText = stringResource(R.string.sender_form_wechat_status_already_bound)
    val latestDraft = rememberUpdatedState(draft)
    val latestUpdateDraft = rememberUpdatedState(updateDraft)

    var qrUrl by remember { mutableStateOf("") }
    var qrcodeId by remember { mutableStateOf("") }
    var verifyCode by remember { mutableStateOf("") }
    var needPin by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }
    var polling by remember { mutableStateOf(false) }
    var qrBaseUrl by remember { mutableStateOf(WECHAT_DEFAULT_API_BASE_URL) }

    val isBound = draft.string("botToken").isNotBlank() && draft.string("ilinkUserId").isNotBlank()

    fun applyRedirect(result: io.github.magisk317.forward.sender.WechatClawBotQrResult) {
        if (result.redirectHost.isNotBlank()) {
            qrBaseUrl = if (result.redirectHost.startsWith("https://")) {
                result.redirectHost
            } else {
                "https://${result.redirectHost}"
            }
        }
    }

    fun saveBinding(result: io.github.magisk317.forward.sender.WechatClawBotQrResult) {
        val token = result.botToken
        val userId = result.ilinkUserId
        if (token.isBlank() || userId.isBlank()) {
            errorText = errorPrefix + "confirmed response missing credentials"
            polling = false
            return
        }
        latestUpdateDraft.value(
            latestDraft.value.withString("botToken", token)
                .withString("ilinkUserId", userId)
                .withString("apiBaseUrl", result.baseUrl.ifBlank { qrBaseUrl }),
        )
        needPin = false
        verifyCode = ""
        qrUrl = ""
        qrcodeId = ""
        polling = false
    }

    fun startBinding() {
        scope.launch {
            errorText = ""
            polling = false
            qrcodeId = ""
            qrUrl = ""
            needPin = false
            verifyCode = ""
            qrBaseUrl = draft.string("apiBaseUrl").ifBlank { WECHAT_DEFAULT_API_BASE_URL }
            try {
                val currentToken = draft.string("botToken")
                val qr = WechatClawBotBindingProvider.get().fetchQrCode(currentToken, qrBaseUrl)
                qrcodeId = qr.qrcode
                qrUrl = qr.qrcodeImgContent
                polling = true
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                polling = false
                errorText = "$errorPrefix${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun submitVerifyCode() {
        scope.launch {
            errorText = ""
            try {
                val result = WechatClawBotBindingProvider.get().pollQrStatus(qrcodeId, verifyCode, qrBaseUrl)
                applyRedirect(result)
                when (result.action) {
                    WechatClawBotQrAction.RESUME_POLLING,
                    WechatClawBotQrAction.REDIRECT -> {
                        verifyCode = ""
                        needPin = false
                    }
                    WechatClawBotQrAction.COMPLETE -> saveBinding(result)
                    WechatClawBotQrAction.EXPIRED -> {
                        errorText = errorPrefix + expiredText
                        polling = false
                        needPin = false
                    }
                    WechatClawBotQrAction.PIN_BLOCKED -> {
                        errorText = errorPrefix + pinBlockedText
                        polling = false
                        needPin = false
                    }
                    WechatClawBotQrAction.ALREADY_BOUND -> {
                        errorText = errorPrefix + alreadyBoundText
                        polling = false
                        needPin = false
                    }
                    WechatClawBotQrAction.REQUEST_PIN,
                    WechatClawBotQrAction.WAIT -> needPin = true
                }
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                errorText = "$errorPrefix${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    // Status long-poll loop; pauses while a phone PIN is being entered.
    LaunchedEffect(qrcodeId, needPin, qrBaseUrl) {
        while (isActive && polling && qrcodeId.isNotBlank() && !needPin) {
            try {
                val result = WechatClawBotBindingProvider.get().pollQrStatus(qrcodeId, null, qrBaseUrl)
                applyRedirect(result)
                when (result.action) {
                    WechatClawBotQrAction.WAIT,
                    WechatClawBotQrAction.RESUME_POLLING,
                    WechatClawBotQrAction.REDIRECT -> Unit
                    WechatClawBotQrAction.REQUEST_PIN -> needPin = true
                    WechatClawBotQrAction.COMPLETE -> saveBinding(result)
                    WechatClawBotQrAction.EXPIRED -> {
                        errorText = errorPrefix + expiredText
                        polling = false
                    }
                    WechatClawBotQrAction.PIN_BLOCKED -> {
                        errorText = errorPrefix + pinBlockedText
                        polling = false
                    }
                    WechatClawBotQrAction.ALREADY_BOUND -> {
                        errorText = errorPrefix + alreadyBoundText
                        polling = false
                    }
                }
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                errorText = "$errorPrefix${e.message ?: e.javaClass.simpleName}"
                polling = false
            }
            if (polling && qrcodeId.isNotBlank() && !needPin) {
                delay(WECHAT_BIND_POLL_INTERVAL_MS)
            }
        }
    }

    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            AppText(
                text = stringResource(R.string.sender_form_wechat_bind_title),
                role = AppTextRole.Body,
            )
            Spacer(modifier = Modifier.height(4.dp))
            AppText(
                text = stringResource(R.string.sender_form_wechat_bind_hint),
                role = AppTextRole.Footnote,
                color = appColor(AppColorRole.OnSurfaceVariant),
            )
            Spacer(modifier = Modifier.height(12.dp))

            val qrBitmap = remember(qrUrl) {
                if (qrUrl.isBlank()) {
                    null
                } else {
                    runCatching { renderQrBitmap(qrUrl) }.getOrNull()
                }
            }
            if (qrBitmap != null) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.sender_form_wechat_bind_button),
                        modifier = Modifier.size(220.dp),
                        contentScale = ContentScale.Fit,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                AppText(
                    text = stringResource(
                        if (needPin) {
                            R.string.sender_form_wechat_status_need_pin
                        } else {
                            R.string.sender_form_wechat_status_waiting
                        },
                    ),
                    role = AppTextRole.Footnote,
                )
            }

            if (needPin) {
                Spacer(modifier = Modifier.height(8.dp))
                AppTextField(
                    value = verifyCode,
                    onValueChange = { verifyCode = it },
                    label = stringResource(R.string.sender_form_wechat_pin_label),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                AppPrimaryButton(
                    text = stringResource(R.string.sender_form_wechat_pin_confirm),
                    onClick = { submitVerifyCode() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (errorText.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                AppText(text = errorText, role = AppTextRole.Footnote, color = Color.Red)
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppPrimaryButton(
                    text = stringResource(
                        if (isBound) {
                            R.string.sender_form_wechat_rebind_button
                        } else {
                            R.string.sender_form_wechat_bind_button
                        },
                    ),
                    onClick = { startBinding() },
                    modifier = Modifier.weight(1f),
                )
                if (isBound) {
                    AppSecondaryButton(
                        text = stringResource(R.string.sender_form_wechat_unbind_button),
                        onClick = {
                            updateDraft(
                                draft.withString("botToken", "").withString("ilinkUserId", ""),
                            )
                            qrUrl = ""
                            qrcodeId = ""
                            polling = false
                            needPin = false
                            scope.launch {
                                snackbarHostState.showLatestSnackbar(unboundText)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private fun renderQrBitmap(content: String): android.graphics.Bitmap {
    val matrix = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, WECHAT_BIND_QR_SIZE, WECHAT_BIND_QR_SIZE)
    return android.graphics.Bitmap.createBitmap(
        WECHAT_BIND_QR_SIZE,
        WECHAT_BIND_QR_SIZE,
        android.graphics.Bitmap.Config.RGB_565,
    ).also { bitmap ->
        for (x in 0 until WECHAT_BIND_QR_SIZE) {
            for (y in 0 until WECHAT_BIND_QR_SIZE) {
                bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
    }
}

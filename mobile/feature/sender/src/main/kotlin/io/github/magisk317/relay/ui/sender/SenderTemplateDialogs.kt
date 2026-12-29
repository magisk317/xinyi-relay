package io.github.magisk317.relay.ui.sender

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.magisk317.forward.contract.constant.MessageType
import io.github.magisk317.forward.contract.model.ForwardCommonConfig
import io.github.magisk317.relay.contract.settings.SimRemarkSettingsSnapshot
import io.github.magisk317.relay.mobile.core.R
import io.github.magisk317.uikit.surface.AppAlertDialog
import io.github.magisk317.uikit.surface.AppHorizontalDivider
import io.github.magisk317.uikit.surface.AppSecondaryButton
import io.github.magisk317.uikit.surface.AppTextField
import io.github.magisk317.uikit.surface.AppTextButton
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import kotlinx.coroutines.delay

private const val DIALOG_WIDTH_FRACTION = 0.92f
private const val FULL_TEMPLATE_LONG_PRESS_MS = 10_000L

@Composable
internal fun ForwardCommonConfigDialog(
    currentConfig: ForwardCommonConfig,
    simRemarkSettings: SimRemarkSettingsSnapshot,
    onDismiss: () -> Unit,
    onSave: (ForwardCommonConfig) -> Unit,
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val fillTemplateInteractionSource = remember { MutableInteractionSource() }
    val isFillTemplatePressed by fillTemplateInteractionSource.collectIsPressedAsState()
    var suppressNextClick by remember { mutableStateOf(false) }
    val templateState = rememberSenderTemplateEditorState(
        currentConfig.messageTemplate,
        currentConfig.deviceName,
    ) { templateText ->
        val previewConfig = currentConfig.copy(messageTemplate = templateText)
        ForwardCommonConfigStore.applyToMessage(
            context = context,
            messageType = MessageType.SMS_PLAIN,
            msgInfo = buildSmsPreviewMessage(context),
            config = previewConfig,
            simRemarkSnapshot = simRemarkSettings,
        ).content
    }

    LaunchedEffect(isFillTemplatePressed) {
        if (isFillTemplatePressed) {
            delay(FULL_TEMPLATE_LONG_PRESS_MS)
            if (isFillTemplatePressed) {
                suppressNextClick = true
                val fullTemplate = ForwardCommonConfigStore.fullInfoTemplate()
                templateState.replaceTemplate(fullTemplate)
            }
        }
    }

    AppAlertDialog(
        modifier = Modifier.fillMaxWidth(DIALOG_WIDTH_FRACTION),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        title = { AppText(text = stringResource(R.string.sender_sms_config_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppTextField(
                    state = templateState.state,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp)
                        .onFocusChanged { focusState ->
                            templateState.onFocusChanged(focusState.isFocused)
                        },
                    label = stringResource(R.string.sender_template_sms_label),
                    placeholderText = stringResource(R.string.sender_template_placeholder),
                    supportingText = {
                        AppText(
                            text = stringResource(R.string.sender_template_supporting),
                            role = AppTextRole.BodySmall,
                        )
                    },
                    inputTransformation = templateState.inputTransformation,
                )
                AppText(
                    text = stringResource(R.string.sender_template_preview, templateState.preview),
                    role = AppTextRole.BodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    AppTextButton(
                        text = stringResource(R.string.sender_template_fill_default),
                        onClick = {
                            if (suppressNextClick) {
                                suppressNextClick = false
                                return@AppTextButton
                            }
                            val defaultTemplate = ForwardCommonConfigStore.defaultTemplate()
                            templateState.replaceTemplate(defaultTemplate)
                        },
                        interactionSource = fillTemplateInteractionSource,
                    )
                }
                AppHorizontalDivider()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(forwardTemplateVariables.size) { index ->
                        val variable = forwardTemplateVariables[index]
                        AppSecondaryButton(
                            onClick = { templateState.insertToken(variable.token) },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            AppText(
                                text = stringResource(variable.labelRes),
                                role = AppTextRole.Footnote,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.save),
                onClick = {
                    onSave(
                        currentConfig.copy(
                            messageTemplate = templateState.text,
                        ),
                    )
                },
            )
        },
        dismissButton = {
            AppTextButton(text = stringResource(R.string.cancel), onClick = onDismiss)
        },
    )
}

@Composable
internal fun AppNotifyTemplateDialog(
    currentTemplate: String,
    currentCommonConfig: ForwardCommonConfig,
    simRemarkSettings: SimRemarkSettingsSnapshot,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val fillTemplateInteractionSource = remember { MutableInteractionSource() }
    val isFillTemplatePressed by fillTemplateInteractionSource.collectIsPressedAsState()
    var suppressNextClick by remember { mutableStateOf(false) }
    val templateState = rememberSenderTemplateEditorState(
        currentTemplate,
        currentCommonConfig.deviceName,
    ) { templateText ->
        val previewConfig = currentCommonConfig.copy(messageTemplate = templateText)
        ForwardCommonConfigStore.applyToMessage(
            context = context,
            messageType = MessageType.APP_NOTIFY,
            msgInfo = buildAppNotifyPreviewMessage(context),
            config = previewConfig,
            simRemarkSnapshot = simRemarkSettings,
        ).content
    }

    LaunchedEffect(isFillTemplatePressed) {
        if (isFillTemplatePressed) {
            delay(FULL_TEMPLATE_LONG_PRESS_MS)
            if (isFillTemplatePressed) {
                suppressNextClick = true
                val fullTemplate = appNotifyFullTemplate()
                templateState.replaceTemplate(fullTemplate)
            }
        }
    }

    AppAlertDialog(
        modifier = Modifier.fillMaxWidth(DIALOG_WIDTH_FRACTION),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        title = { AppText(text = stringResource(R.string.sender_app_config_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppTextField(
                    state = templateState.state,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp)
                        .onFocusChanged { focusState ->
                            templateState.onFocusChanged(focusState.isFocused)
                        },
                    label = stringResource(R.string.sender_template_app_label),
                    placeholderText = stringResource(R.string.sender_template_placeholder),
                    supportingText = {
                        AppText(
                            text = stringResource(R.string.sender_template_supporting),
                            role = AppTextRole.BodySmall,
                        )
                    },
                    inputTransformation = templateState.inputTransformation,
                )
                AppText(
                    text = stringResource(R.string.sender_template_preview, templateState.preview),
                    role = AppTextRole.BodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    AppTextButton(
                        text = stringResource(R.string.sender_template_fill_default),
                        onClick = {
                            if (suppressNextClick) {
                                suppressNextClick = false
                                return@AppTextButton
                            }
                            val defaultTemplate = appNotifyDefaultTemplate()
                            templateState.replaceTemplate(defaultTemplate)
                        },
                        interactionSource = fillTemplateInteractionSource,
                    )
                }
                AppHorizontalDivider()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(appNotifyTemplateVariables.size) { index ->
                        val variable = appNotifyTemplateVariables[index]
                        AppSecondaryButton(
                            onClick = { templateState.insertToken(variable.token) },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            AppText(
                                text = stringResource(variable.labelRes),
                                role = AppTextRole.Footnote,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.save),
                onClick = { onSave(templateState.text) },
            )
        },
        dismissButton = {
            AppTextButton(text = stringResource(R.string.cancel), onClick = onDismiss)
        },
    )
}

@Composable
internal fun CallNotifyTemplateDialog(
    currentTemplate: String,
    currentCommonConfig: ForwardCommonConfig,
    simRemarkSettings: SimRemarkSettingsSnapshot,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val fillTemplateInteractionSource = remember { MutableInteractionSource() }
    val isFillTemplatePressed by fillTemplateInteractionSource.collectIsPressedAsState()
    var suppressNextClick by remember { mutableStateOf(false) }
    val templateState = rememberSenderTemplateEditorState(
        currentTemplate,
        currentCommonConfig.deviceName,
    ) { templateText ->
        val previewConfig = currentCommonConfig.copy(messageTemplate = templateText)
        ForwardCommonConfigStore.applyToMessage(
            context = context,
            messageType = MessageType.CALL_NOTIFY,
            msgInfo = buildCallNotifyPreviewMessage(context),
            config = previewConfig,
            simRemarkSnapshot = simRemarkSettings,
        ).content
    }

    LaunchedEffect(isFillTemplatePressed) {
        if (isFillTemplatePressed) {
            delay(FULL_TEMPLATE_LONG_PRESS_MS)
            if (isFillTemplatePressed) {
                suppressNextClick = true
                val fullTemplate = callNotifyFullTemplate()
                templateState.replaceTemplate(fullTemplate)
            }
        }
    }

    AppAlertDialog(
        modifier = Modifier.fillMaxWidth(DIALOG_WIDTH_FRACTION),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        title = { AppText(text = stringResource(R.string.sender_call_config_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppTextField(
                    state = templateState.state,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp)
                        .onFocusChanged { focusState ->
                            templateState.onFocusChanged(focusState.isFocused)
                        },
                    label = stringResource(R.string.sender_template_call_label),
                    placeholderText = stringResource(R.string.sender_template_placeholder),
                    supportingText = {
                        AppText(
                            text = stringResource(R.string.sender_template_supporting),
                            role = AppTextRole.BodySmall,
                        )
                    },
                    inputTransformation = templateState.inputTransformation,
                )
                AppText(
                    text = stringResource(R.string.sender_template_preview, templateState.preview),
                    role = AppTextRole.BodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    AppTextButton(
                        text = stringResource(R.string.sender_template_fill_default),
                        onClick = {
                            if (suppressNextClick) {
                                suppressNextClick = false
                                return@AppTextButton
                            }
                            val defaultTemplate = callNotifyDefaultTemplate()
                            templateState.replaceTemplate(defaultTemplate)
                        },
                        interactionSource = fillTemplateInteractionSource,
                    )
                }
                AppHorizontalDivider()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(callNotifyTemplateVariables.size) { index ->
                        val variable = callNotifyTemplateVariables[index]
                        AppSecondaryButton(
                            onClick = { templateState.insertToken(variable.token) },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            AppText(
                                text = stringResource(variable.labelRes),
                                role = AppTextRole.Footnote,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.save),
                onClick = { onSave(templateState.text) },
            )
        },
        dismissButton = {
            AppTextButton(text = stringResource(R.string.cancel), onClick = onDismiss)
        },
    )
}

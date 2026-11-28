package io.github.magisk317.relay.ui.sender

import io.github.magisk317.forward.engine.sender.SenderType

internal fun isSenderTypeVisibleInPicker(type: Int): Boolean = type != SenderType.QQ_BOT
internal fun isSenderCardClickable(type: Int): Boolean = type != SenderType.QQ_BOT

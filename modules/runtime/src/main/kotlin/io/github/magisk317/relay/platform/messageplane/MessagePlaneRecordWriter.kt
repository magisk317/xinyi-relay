package io.github.magisk317.relay.platform.messageplane

import android.content.Context
import io.github.magisk317.relay.android.data.datasource.PreferenceDataSourceImpl
import io.github.magisk317.relay.contract.constant.RelayPrefConst
import io.github.magisk317.relay.domain.system.RuntimeRecordFacade

/**
 * Record-plane projection of inbound message-plane pushes.
 *
 * Every push that reaches [MessagePlaneFallback] leaves exactly one
 * `forward_event` row of type
 * [io.github.magisk317.relay.contract.messageplane.MessagePlaneRecord.MSG_TYPE]:
 * visible on the records page even with no plugin loaded, and a plugin can
 * never silence it (the same host-ownership policy as the registration
 * bookkeeping). The enable switch mirrors the other record categories and
 * defaults to on.
 */
internal object MessagePlaneRecordWriter {

    suspend fun record(context: Context, instance: String, bodyText: String, sender: String?) {
        val enabled = PreferenceDataSourceImpl(context).getBoolean(
            RelayPrefConst.KEY_ENABLE_CODE_RECORDS_MESSAGE_PLANE,
            true,
        )
        if (!enabled) return
        RuntimeRecordFacade(context).insertMessagePlaneRecord(
            instance = instance,
            bodyText = bodyText,
            sender = sender,
        )
    }
}

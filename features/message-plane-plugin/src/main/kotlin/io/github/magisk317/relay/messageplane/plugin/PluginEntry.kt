package io.github.magisk317.relay.messageplane.plugin

import android.content.Context
import android.util.Log
import io.github.magisk317.relay.contract.messageplane.MessagePlaneBridge
import io.github.magisk317.relay.contract.messageplane.MessagePlaneCallback
import io.github.magisk317.relay.contract.messageplane.MessagePlaneEvent
import io.github.magisk317.relay.contract.messageplane.MessagePlaneServices
import java.nio.charset.StandardCharsets

/**
 * Runtime entry point of the message-plane plugin APK.
 *
 * The host app never statically links this module. It downloads the plugin
 * whose manifest-shipped `pluginVersion` matches its pinned
 * `message-plane-plugin` catalog version, verifies the APK signature against
 * its own release keystore, then reflectively calls [install]. All contract
 * faces resolve through the host classloader (parent-first delegation), so the
 * bridge instance the plugin mutates is the very one the host receiver reads.
 *
 * What the plugin takes over: message VISIBILITY. With a plugin loaded, inbound
 * messages arrive here instead of being surfaced as raw host notifications.
 * Registration bookkeeping and the remote-agent wake-up stay host-owned and
 * already happened before [MessagePlaneCallback.onEvent] runs, so a plugin can
 * only add interpretation, never lose state.
 *
 * v1 renders messages through the host notifier exactly like the plugin-less
 * fallback; the value shipped here is the pluggable boundary itself (and the
 * registration lifecycle status line). Future versions replace the Message
 * branch with payload semantics (decryption, topic dispatch) without any host
 * change.
 *
 * Versioning: this APK's versionName is the catalog `message-plane-plugin`
 * version and it is only rebuilt/published when that version moves (see
 * scripts/ci/message_plane_plugin_publish.sh).
 */
object PluginEntry {
    private const val TAG = "MessagePlanePlugin"

    /**
     * [context] is the host application context, kept in the signature for
     * parity with the E2EE plugin mold; v1 needs none of it because every
     * capability arrives through [MessagePlaneBridge].
     */
    @JvmStatic
    fun install(context: Context) {
        val services = MessagePlaneBridge.requireServices()
        MessagePlaneBridge.callback = PluginCallback(services)
        if (BuildConfig.DEBUG || BuildConfig.IS_CI_BUILD) {
            Log.i(TAG, "Message-plane plugin installed (v" + BuildConfig.VERSION_NAME + ") into " + context.packageName)
        }
    }
}

/** Message-visibility handler; see [PluginEntry] KDoc for the ownership split. */
private class PluginCallback(private val services: MessagePlaneServices) : MessagePlaneCallback {

    override suspend fun onEvent(event: MessagePlaneEvent) {
        when (event) {
            is MessagePlaneEvent.Message -> services.notifier.showMessage(
                instance = event.instance,
                bodyText = String(event.body, StandardCharsets.UTF_8),
                sender = event.sender,
            )

            is MessagePlaneEvent.Registered -> services.notifier.showMessagePlaneStatus(
                title = "推送注册完成",
                body = "实例 ${event.instance.ifBlank { "default" }} 已通过 ${event.distributor.ifBlank { "分发器" }} 注册。",
            )

            is MessagePlaneEvent.Unregistered -> {
                val error = event.error
                if (!error.isNullOrBlank()) {
                    services.notifier.showMessagePlaneStatus(
                        title = "推送注册已失效",
                        body = "实例 ${event.instance.ifBlank { "default" }}：$error",
                    )
                }
            }
        }
    }
}

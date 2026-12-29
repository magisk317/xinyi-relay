package io.github.magisk317.relay.contract.messageplane

import io.github.magisk317.relay.contract.model.LocalConfigMirror
import io.github.magisk317.relay.contract.repository.ConfigSyncCoordinator
import io.github.magisk317.relay.contract.settings.RemoteAgentSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pins the parts of the message-plane contract the host receiver shell and the
 * plugin APK rely on across module boundaries: the protocol string table and
 * the bridge resolution/override semantics.
 */
class MessagePlaneBridgeContractTest {

    @Test
    fun specStringsMatchTheUnifiedPushProtocolTable() {
        assertEquals("org.unifiedpush.android.distributor.REGISTER", UnifiedPushSpec.ACTION_REGISTER)
        assertEquals("org.unifiedpush.android.distributor.UNREGISTER", UnifiedPushSpec.ACTION_UNREGISTER)
        // Distributor -> app callbacks live under the CONNECTOR prefix (what
        // real distributors broadcast); only app -> distributor calls use the
        // DISTRIBUTOR prefix.
        assertEquals("org.unifiedpush.android.connector.MESSAGE", UnifiedPushSpec.ACTION_MESSAGE)
        assertEquals(
            "org.unifiedpush.android.connector.REGISTRATION_ID",
            UnifiedPushSpec.ACTION_REGISTRATION_ID,
        )
        assertEquals("org.unifiedpush.android.connector.UNREGISTERED", UnifiedPushSpec.ACTION_UNREGISTERED)
        assertEquals("org.unifiedpush.android.distributor", UnifiedPushSpec.META_DISTRIBUTOR)
        assertEquals("self_client_token", UnifiedPushSpec.EXTRA_SELF_CLIENT_TOKEN)
        assertEquals("instance", UnifiedPushSpec.EXTRA_INSTANCE)
        assertEquals("endpoint", UnifiedPushSpec.EXTRA_ENDPOINT)
        assertEquals("message", UnifiedPushSpec.EXTRA_MESSAGE)
        assertEquals("message_string", UnifiedPushSpec.EXTRA_MESSAGE_STRING)
    }

    @Test
    fun bridgeResolvesInstalledCapabilitiesAndHonoursStoreOverride() {
        val services = FakeServices()
        val registry = FakeRegistry()
        val hostStore = FakeStore()
        val pluginStore = FakeStore()

        MessagePlaneBridge.install(
            services = services,
            registry = registry,
            registrationStore = hostStore,
        )
        assertTrue(MessagePlaneBridge.isInstalled)
        assertSame(services, MessagePlaneBridge.requireServices())
        assertSame(registry, MessagePlaneBridge.requireRegistry())
        assertSame(hostStore, MessagePlaneBridge.requireRegistrationStore())

        MessagePlaneBridge.replaceRegistrationStore(pluginStore)
        assertSame(pluginStore, MessagePlaneBridge.requireRegistrationStore())
        MessagePlaneBridge.replaceRegistrationStore(null)
        assertSame(hostStore, MessagePlaneBridge.requireRegistrationStore())

        // Re-installing a replacement trio swaps the WHOLE snapshot: the three
        // faces must move together, never a mix of old and new members.
        val services2 = FakeServices()
        val registry2 = FakeRegistry()
        val hostStore2 = FakeStore()
        MessagePlaneBridge.install(
            services = services2,
            registry = registry2,
            registrationStore = hostStore2,
        )
        assertSame(services2, MessagePlaneBridge.requireServices())
        assertSame(registry2, MessagePlaneBridge.requireRegistry())
        assertSame(hostStore2, MessagePlaneBridge.requireRegistrationStore())
        // The plugin store override is not install state: it stays in front of
        // the freshly installed host store until explicitly cleared.
        MessagePlaneBridge.replaceRegistrationStore(pluginStore)
        MessagePlaneBridge.install(
            services = services2,
            registry = registry2,
            registrationStore = hostStore2,
        )
        assertSame(pluginStore, MessagePlaneBridge.requireRegistrationStore())
        MessagePlaneBridge.replaceRegistrationStore(null)

        // The plugin-control endpoint is plain assignment: the UI reads exactly
        // what the runtime loader published.
        val control = FakeControl()
        MessagePlaneBridge.pluginControl = control
        assertSame(control, MessagePlaneBridge.pluginControl)
        MessagePlaneBridge.pluginControl = null
    }
}

private class FakeServices : MessagePlaneServices {
    override val publisher: MessagePlanePublisher = object : MessagePlanePublisher {
        override suspend fun isConfigured(): Boolean = error("not needed by contract tests")

        override suspend fun publish(
            topic: String,
            payload: kotlinx.serialization.json.JsonObject,
            source: String,
        ): io.github.magisk317.relay.contract.remote.MessageItem = error("not needed by contract tests")
    }

    override val notifier: MessagePlaneNotifier = object : MessagePlaneNotifier {
        override fun showMessage(instance: String, bodyText: String, sender: String?) {
            // no-op
        }

        override fun showMessagePlaneStatus(title: String, body: String) {
            // no-op
        }
    }

    override val agentSync: ConfigSyncCoordinator = object : ConfigSyncCoordinator {
        override suspend fun getSnapshot(): RemoteAgentSnapshot = error("not needed by contract tests")

        override suspend fun updateBackendBaseUrl(baseUrl: String): RemoteAgentSnapshot =
            error("not needed by contract tests")

        override suspend fun clearBinding(): RemoteAgentSnapshot = error("not needed by contract tests")

        override suspend fun bindDevice(bindCode: String): RemoteAgentSnapshot =
            error("not needed by contract tests")

        override suspend fun sendHeartbeat(): RemoteAgentSnapshot = error("not needed by contract tests")

        override suspend fun pullPendingCommands(): LocalConfigMirror = error("not needed by contract tests")

        override suspend fun pushLocalMirror(): RemoteAgentSnapshot = error("not needed by contract tests")

        override suspend fun uploadRecentRecords(limit: Int): RemoteAgentSnapshot =
            error("not needed by contract tests")

        override fun scheduleRecordUpload(reason: String) {
            error("not needed by contract tests")
        }

        override fun scheduleMessageTriggeredSync(reason: String) {
            error("not needed by contract tests")
        }

        override suspend fun startupSync() {
            error("not needed by contract tests")
        }

        override fun onAppForegrounded() {
            error("not needed by contract tests")
        }

        override fun onAppBackgrounded() {
            error("not needed by contract tests")
        }
    }
}

private class FakeRegistry : MessagePlaneDistributorRegistry {
    override suspend fun knownDistributors(): List<String> = emptyList()

    override suspend fun sendRegister(distributor: String, instance: String, selfClientToken: String): Boolean = false

    override suspend fun sendUnregister(
        distributor: String,
        instance: String,
        selfClientToken: String,
        endpoint: String,
    ): Boolean = false
}

private class FakeStore : MessagePlaneRegistrationStore {
    override suspend fun save(registration: MessagePlaneRegistration) {
        // no-op
    }

    override suspend fun findByToken(selfClientToken: String): MessagePlaneRegistration? = null

    override suspend fun findByInstance(instance: String): MessagePlaneRegistration? = null

    override suspend fun all(): List<MessagePlaneRegistration> = emptyList()

    override suspend fun remove(instance: String) {
        // no-op
    }
}

private class FakeControl : MessagePlanePluginControl {
    override val state: MessagePlanePluginState = MessagePlanePluginState.NOT_INSTALLED
    override val progress: Int = 0
    override val errorMessage: String? = null
    override val pluginVersion: String = "0-test"

    override fun install(
        onProgress: ((Int) -> Unit)?,
        onSuccess: (() -> Unit)?,
        onFailure: ((String) -> Unit)?,
    ) {
        // no-op
    }

    override fun uninstall(
        onSuccess: (() -> Unit)?,
        onFailure: ((String) -> Unit)?,
    ) {
        // no-op
    }
}

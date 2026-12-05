package io.github.magisk317.relay.ui.home.overview

import android.content.Context
import io.github.magisk317.relay.contract.repository.SettingsPreferencesRepository
import io.github.magisk317.relay.feature.mode.FrameworkIdentity
import io.github.magisk317.relay.feature.mode.NonRootRuntimeState
import io.github.magisk317.relay.feature.mode.RuntimeSignalRefresher
import io.github.magisk317.relay.feature.mode.StatusCardState
import io.github.magisk317.relay.feature.mode.XposedRuntimeState
import io.github.magisk317.relay.mobilefeature.overview.BuildConfig
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.cancelAndJoin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OverviewResumePropertyTest {
    @AfterEach
    fun tearDown() = unmockkAll()

    @Test
    fun `foreground runtime changes update status without repeating probes or resuming`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        every { context.packageName } returns "test.app"
                var packageProbeCalls = 0
        val packageProbe = object : OverviewPackageProbe {
            override fun hasRootAccess(): Boolean { packageProbeCalls++; return false }
            override fun version(context: Context, packageName: String): Pair<String, Long> {
                packageProbeCalls++
                return "1.0" to 1L
            }
        }
        val xposed = MutableStateFlow(false)
        val listener = MutableStateFlow(false)
        val runtimeState = object : OverviewRuntimeStateProbe {
            override val xposedActive = xposed
            override val listenerConnected = listener
        }
        val shizukuProbe = RecordingShizukuProbe(supported = true, authorized = true, version = "13")
        var probes = 0
        val signals = object : RuntimeSignalRefresher {
            override suspend fun refresh() { probes++ }
            override fun frameworkIdentity() = FrameworkIdentity("LSPosed", "1.0")
        }
        val viewModel = OverviewViewModel(mockk<SettingsPreferencesRepository>(), signals, shizukuProbe, packageProbe, runtimeState)
        val observation = launch { viewModel.observeRuntimeSnapshot(context) }
        try {
            val inactiveCard = if (BuildConfig.ENABLE_NONROOT_MODE) {
                StatusCardState.Shizuku("13")
            } else {
                StatusCardState.Inactive
            }
            withTimeout(5_000) {
                viewModel.uiState.first {
                    it.runtimeSnapshot.appVersionName == "1.0" && it.runtimeSnapshot.statusCard == inactiveCard
                }
            }
            listener.value = true
            // The listener connection no longer surfaces as a row; the resume-frozen Shizuku
            // state keeps the inactive card stable while the page stays foregrounded.
            xposed.value = true
            withTimeout(5_000) {
                viewModel.uiState.first { it.runtimeSnapshot.statusCard is StatusCardState.Framework }
            }
            assertEquals(StatusCardState.Framework(FrameworkIdentity("LSPosed", "1.0")), viewModel.uiState.value.runtimeSnapshot.statusCard)
            listener.value = false
            xposed.value = false
            withTimeout(5_000) {
                viewModel.uiState.first {
                    it.runtimeSnapshot.statusCard == inactiveCard
                }
            }
            assertEquals(1, probes)
            assertEquals(2, packageProbeCalls)
            val shizukuProbes = if (BuildConfig.ENABLE_NONROOT_MODE) 1 else 0
            assertEquals(shizukuProbes, shizukuProbe.supportChecks)
            assertEquals(shizukuProbes, shizukuProbe.authorizationChecks)
            assertEquals(shizukuProbes, shizukuProbe.versionChecks)
        } finally {
            observation.cancelAndJoin()
        }
        val stoppedSnapshot = viewModel.uiState.value.runtimeSnapshot
        listener.value = true
        xposed.value = true
        yield()
        assertEquals(stoppedSnapshot, viewModel.uiState.value.runtimeSnapshot)
    }

    @Test
    fun `every resume rereads current signals including listener disconnect and unauthorized Shizuku`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        every { context.packageName } returns "test.app"
                var packageProbeCalls = 0
        val packageProbe = object : OverviewPackageProbe {
            override fun hasRootAccess(): Boolean { packageProbeCalls++; return false }
            override fun version(context: Context, packageName: String): Pair<String, Long> {
                packageProbeCalls++
                return "1.0" to 1L
            }
        }
        val xposed = MutableStateFlow(false)
        val listener = MutableStateFlow(false)
        val runtimeState = object : OverviewRuntimeStateProbe {
            override val xposedActive = xposed
            override val listenerConnected = listener
        }
        val shizukuProbe = RecordingShizukuProbe(supported = true, authorized = false, version = "13")
        var refreshes = 0
        val signals = object : RuntimeSignalRefresher {
            override suspend fun refresh() {
                when (refreshes++ % 3) {
                    0 -> { xposed.value = true; listener.value = true }
                    1 -> { xposed.value = false; listener.value = true }
                    2 -> { xposed.value = false; listener.value = false }
                }
            }
            override fun frameworkIdentity() = FrameworkIdentity("LSPosed", "1.0")
        }
        val viewModel = OverviewViewModel(mockk<SettingsPreferencesRepository>(), signals, shizukuProbe, packageProbe, runtimeState)
        repeat(129) { index ->
            viewModel.setPageActive(true)
            viewModel.refreshRuntimeSnapshot(context)
            val snapshot = viewModel.uiState.value.runtimeSnapshot
            assertEquals(index + 1, refreshes)
            assertEquals(
                if (index % 3 == 0) StatusCardState.Framework(FrameworkIdentity("LSPosed", "1.0")) else StatusCardState.Inactive,
                snapshot.statusCard,
            )
            viewModel.setPageActive(false)
        }
        // The bridge maps binder failures to false; the view model must show unreachable,
        // even if the previous resume had an online binder and cached framework identity.
        // The 130th refresh toggles xposed back on (129 % 3 == 0), so the card is the framework.
        shizukuProbe.supported = false
        viewModel.setPageActive(true)
        viewModel.refreshRuntimeSnapshot(context)
        assertEquals(StatusCardState.Framework(FrameworkIdentity("LSPosed", "1.0")), viewModel.uiState.value.runtimeSnapshot.statusCard)
        val shizukuSupportProbes = if (BuildConfig.ENABLE_NONROOT_MODE) 130 else 0
        val shizukuAuthorizationProbes = if (BuildConfig.ENABLE_NONROOT_MODE) 129 else 0
        assertEquals(shizukuSupportProbes, shizukuProbe.supportChecks)
        assertEquals(shizukuAuthorizationProbes, shizukuProbe.authorizationChecks)
        assertEquals(0, shizukuProbe.versionChecks)
        viewModel.setPageActive(false)
        // A hidden page must not read signals or publish a fresh snapshot.
        val stoppedSnapshot = viewModel.uiState.value.runtimeSnapshot
        viewModel.refreshRuntimeSnapshot(context)
        assertEquals(130, refreshes)
        assertEquals(stoppedSnapshot, viewModel.uiState.value.runtimeSnapshot)
    }
}

private class RecordingShizukuProbe(
    var supported: Boolean,
    private val authorized: Boolean,
    private val version: String?,
) : OverviewShizukuRuntimeProbe {
    var supportChecks = 0
        private set
    var authorizationChecks = 0
        private set
    var versionChecks = 0
        private set

    override fun isSupported(): Boolean {
        supportChecks++
        return supported
    }

    override fun isAuthorized(): Boolean {
        authorizationChecks++
        return authorized
    }

    override fun version(context: Context): String? {
        versionChecks++
        return version
    }
}

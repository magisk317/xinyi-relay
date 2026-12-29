package io.github.magisk317.relay.ui.home.overview

import io.github.magisk317.relay.feature.mode.FrameworkIdentity
import io.github.magisk317.relay.feature.mode.RuntimeSignalRefresher
import io.github.magisk317.relay.feature.mode.StatusCardState
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OverviewViewModelTest {

    @Test
    fun initialState_carriesInactiveRuntimeSnapshot() {
        val viewModel = OverviewViewModel(
            NoOpRuntimeSignals,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        )

        val snapshot = viewModel.uiState.value.runtimeSnapshot

        assertEquals(StatusCardState.Inactive, snapshot.statusCard)
        assertEquals(false, snapshot.hasRootAccess)
        assertEquals("", snapshot.appVersionName)
        assertEquals("", snapshot.commitInfo)
    }
}

internal object NoOpRuntimeSignals : RuntimeSignalRefresher {
    override suspend fun refresh() = Unit
    override fun frameworkIdentity() = FrameworkIdentity(null, null)
}

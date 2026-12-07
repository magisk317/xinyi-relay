@file:OptIn(org.koin.core.annotation.KoinExperimentalAPI::class)

package io.github.magisk317.relay.ui.home.overview

import io.github.magisk317.relay.contract.repository.SettingsPreferencesRepository
import io.github.magisk317.relay.feature.mode.RuntimeSignalRefresher
import org.junit.jupiter.api.Test
import org.koin.test.verify.verify

class OverviewKoinModuleCheckTest {
    @Test
    fun `overview module declares every ViewModel constructor dependency`() {
        overviewKoinModule.verify(
            extraTypes = listOf(
                SettingsPreferencesRepository::class,
                RuntimeSignalRefresher::class,
            ),
        )
    }
}

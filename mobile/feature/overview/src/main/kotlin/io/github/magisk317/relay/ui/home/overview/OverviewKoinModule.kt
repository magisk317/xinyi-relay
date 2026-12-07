package io.github.magisk317.relay.ui.home.overview

import io.github.magisk317.relay.common.utils.relayPackageActions
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val overviewKoinModule = module {
    single<OverviewShizukuRuntimeProbe> { DefaultOverviewShizukuRuntimeProbe }
    factory<OverviewPackageProbe> { DefaultOverviewPackageProbe(relayPackageActions) }
    single<OverviewRuntimeStateProbe> { DefaultOverviewRuntimeStateProbe }
    viewModelOf(::OverviewViewModel)
}

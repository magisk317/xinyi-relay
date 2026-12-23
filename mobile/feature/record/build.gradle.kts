plugins {
    id("magisk.android.library")
    id("magisk.android.compose")
    alias(libs.plugins.kotlin.serialization)
    id("magisk.android.distribution")
}

android {
    namespace = "io.github.magisk317.relay.mobilefeature.record"

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        disable.add("MissingTranslation")
        disable.add("LocalContextGetResourceValueCall")
    }
}

dependencies {
    implementation(libs.xposed.contract)
    implementation(libs.xposed.logging)
    implementation(project(":relay:android"))
    implementation(project(":relay:contract"))
    implementation(libs.forward.engine.api)
    implementation(project(":mobile:core"))
    implementation(project(":runtime"))
    implementation(libs.forward.runtime)
    implementation(project(":mobile:feature:common"))
    implementation(libs.ui.kit)
    implementation(libs.smscode.runtime)
    implementation(libs.smscode.db)
    implementation(libs.smscode.rule)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.koin.compose.viewmodel)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

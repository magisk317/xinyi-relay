plugins {
    id("magisk.android.library")
    id("magisk.android.compose")
    id("magisk.android.distribution")
}

android {

    buildFeatures {
        compose = true
        buildConfig = true
    }

    namespace = "io.github.magisk317.relay.mobilefeature.appconfig"
}

dependencies {
    implementation(libs.xposed.logging)
    implementation(project(":relay:android"))
    implementation(libs.forward.engine.api)
    implementation(libs.ui.kit)
    implementation(project(":mobile:feature:common"))
    implementation(project(":mobile:core"))
    implementation(project(":runtime"))
    implementation(libs.smscode.contract)
    implementation(libs.smscode.db)
    implementation(libs.forward.sender.api)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.koin.android)
    implementation(libs.koin.compose.viewmodel)
    implementation(libs.kotlinx.collections.immutable)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

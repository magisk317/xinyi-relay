plugins {
    id("magisk.android.library")
    id(libs.plugins.kotlin.parcelize.get().pluginId)
    id("magisk.android.distribution")
}

android {
    namespace = "io.github.magisk317.relay.xpbridgecore"

    buildFeatures {
        buildConfig = true
    }

}

dependencies {
    implementation(libs.xposed.runtime)
    implementation(libs.xposed.logging)
    implementation(libs.xposed.kit)
    implementation(libs.xposed.capability)
    api(project(":xpbridge:android:api"))
    api(project(":relay:contract"))
    implementation(libs.smscode.runtime)
    implementation(libs.smscode.verification.asProvider())
    implementation(libs.smscode.hook)

    implementation(libs.androidx.core.ktx)
}

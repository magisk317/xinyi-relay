plugins {
    id("magisk.android.library")
    id("magisk.android.compose")
    id("magisk.android.distribution")
}

val enableUiKitStyleSwitch = findProperty("enableUiKitStyleSwitch")
    ?.toString()
    ?.toBooleanStrictOrNull()
    ?: true


android {
    namespace = "io.github.magisk317.relay.mobilefeature.settings"

    defaultConfig {
        buildConfigField("int", "VERSION_CODE", libs.versions.versionCode.get())
        buildConfigField("String", "VERSION_NAME", "\"${libs.versions.versionName.get()}\"")
        buildConfigField("boolean", "ENABLE_UI_KIT_STYLE_SWITCH", enableUiKitStyleSwitch.toString())
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        disable.add("MissingTranslation")
        disable.add("LocalContextGetResourceValueCall")
        disable.add("NonObservableLocale")
    }
}

dependencies {
    implementation(project(":magisk-xposed-kit:logging"))
    implementation(project(":relay:android"))
    implementation(project(":relay:contract"))
    implementation(project(":magisk-forward-core:engine:api"))
    implementation(project(":policy"))
    implementation(project(":mobile:core"))
    implementation(project(":magisk-ui-kit"))
    implementation(project(":magisk-ui-kit:governance"))
    implementation(project(":magisk-xposed-kit:diagnostics"))
    implementation(project(":magisk-xposed-kit:permission"))
    implementation(project(":mobile:feature:common"))
    implementation(project(":mobile:feature:backup"))
    implementation(project(":smscode-core:runtime"))
    implementation(project(":smscode-core:db"))
    implementation(project(":runtime"))
    implementation(libs.androidx.appcompat)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.koin.compose.viewmodel)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

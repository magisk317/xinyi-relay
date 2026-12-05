plugins {
    id("magisk.android.library")
    id("magisk.android.room")
    id(libs.plugins.kotlin.serialization.get().pluginId)
    id(libs.plugins.kotlin.parcelize.get().pluginId)
    id("magisk.android.distribution")
}

val magiskIsCiBuild: Boolean = (providers.gradleProperty("isCiBuild").orNull
    ?: providers.environmentVariable("MAGISK_IS_CI_BUILD").orNull)?.toBooleanStrictOrNull() ?: false

android {
    namespace = "io.github.magisk317.relay.android"

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "META-INF/NOTICE.md"
            excludes += "META-INF/LICENSE.md"
        }
    }

    defaultConfig {
        buildConfigField("String", "LOG_TAG", "\"xinyi\"")
        buildConfigField("String", "APPLICATION_ID", "\"io.github.magisk317.xinyi.relay\"")
        buildConfigField("boolean", "LOG_TO_XPOSED", "true")
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            // Release stays at WARN so the e/w ring buffer remains exportable.
            // CI builds (-PisCiBuild=true / MAGISK_IS_CI_BUILD=true) drop to
            // VERBOSE so pipeline artifacts carry usable diagnostics.
            buildConfigField("int", "LOG_LEVEL", if (magiskIsCiBuild) "2" else "5")
        }
        debug {
            buildConfigField("int", "LOG_LEVEL", "2")
        }
    }

    sourceSets {
        getByName("play") {
            java.directories.add("src/xposed/kotlin")
            kotlin.directories.add("src/xposed/kotlin")
            manifest.srcFile("src/xposed/AndroidManifest.xml")
        }
        getByName("github") {
            java.directories.add("src/xposed/kotlin")
            kotlin.directories.add("src/xposed/kotlin")
            manifest.srcFile("src/xposed/AndroidManifest.xml")
        }
    }

}

dependencies {
    implementation(project(":magisk-xposed-kit:runtime"))
    implementation(project(":magisk-xposed-kit:contract"))
    implementation(project(":magisk-forward-core:db"))
    implementation(project(":magisk-xposed-kit:logging"))
    implementation(project(":magisk-forward-core:runtime"))
    implementation(project(":magisk-xposed-kit:runtime"))
    // The kit is only needed by the flavor-specific Xposed runtime sources, so it is
    // attached to each distribution flavor instead of to every compilation unit.
    listOf("play", "github").forEach { flavor ->
        add("${flavor}Implementation", project(":magisk-xposed-kit"))
    }
    implementation(project(":relay:contract"))
    implementation(project(":magisk-forward-core:engine:api"))
    implementation(project(":magisk-forward-core:sender"))
    implementation(project(":smscode-core:domain"))
    implementation(project(":smscode-core:verification"))
    implementation(project(":smscode-core:db"))
    implementation(project(":smscode-core:rule"))
    implementation(project(":smscode-core:runtime"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.timber)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.mockk)
}

plugins {
    id("magisk.android.application")
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    id("magisk.app.signing")
}

import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import javax.inject.Inject

// NOTE: deliberately NOT applying magisk.android.distribution -- the plugin is a
// standalone APK outside the app's distribution flavor matrix (same reasoning as
// features/matrix-e2ee-plugin), and inheriting the play/github flavors would
// rename every task and split outputs per flavor.

// The message-plane plugin is versioned on its own axis (the catalog
// `message-plane-plugin` line): a new plugin only ships when the contract face
// it implements changes. The host pins the same catalog version through
// BuildConfig.MESSAGE_PLANE_PLUGIN_VERSION and refuses anything else.
val messagePlanePluginVersion = libs.versions.message.plane.plugin.get()

// A class-based task keeps every input behind a Property, which the
// configuration cache can serialize (capturing catalog accessors inside an
// anonymous task closure is not serializable).
abstract class GeneratePluginManifestTask @Inject constructor() : org.gradle.api.DefaultTask() {
    @get:Input
    abstract val pluginVersion: Property<String>

    @get:Input
    abstract val baseVersionCode: Property<Int>

    @get:OutputDirectory
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

    @TaskAction
    fun generate() {
        val manifest = outputDir.get().file("plugin-manifest.json").asFile
        manifest.parentFile?.mkdirs()
        val version = pluginVersion.get()
        val contractVersion = 1
        val baseVersion = baseVersionCode.get()
        manifest.writeText(
            """
            {
              "pluginVersion": "$version",
              "contractVersion": $contractVersion,
              "minBaseVersionCode": $baseVersion
            }
            """.trimIndent() + "\n",
        )
    }
}

val pluginManifestDir = layout.buildDirectory.dir("generated/pluginManifest")
val generatePluginManifest = tasks.register("generatePluginManifest", GeneratePluginManifestTask::class) {
    description = "Generate assets/plugin-manifest.json with the resolved plugin version."
    pluginVersion.set(libs.versions.message.plane.plugin)
    baseVersionCode.set(libs.versions.versionCode.map { it.toInt() })
    outputDir.set(pluginManifestDir)
}

android {
    namespace = "io.github.magisk317.relay.messageplane.plugin"

    defaultConfig {
        applicationId = "io.github.magisk317.xinyi.relay.messageplaneplugin"
        minSdk = libs.versions.minSdk.get().toInt()

        versionCode = 1
        versionName = messagePlanePluginVersion
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        getByName("release") {
            // Never obfuscate this APK. The host loads it through a DexClassLoader
            // whose parent is the host classloader, so parent-first delegation
            // resolves every class name the plugin references. R8 would rename
            // this APK's classes to short names that collide with the host's
            // independently obfuscated names. Package-qualified real names
            // cannot collide.
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    sourceSets {
        getByName("main") {
            assets.directories.add(pluginManifestDir.get().asFile.path)
        }
    }
}

// Ensure the manifest generator runs before any asset merging.
tasks.named("preBuild") {
    dependsOn(generatePluginManifest)
}

// Standard artifact name shared with the host loader
// (MessagePluginLoader.pluginFileName): xinyi-message-plane-plugin_v<version>.apk.
// Pure Kotlin dex, so a single universal APK -- no ABI splits.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("xinyi-message-plane-plugin_v${messagePlanePluginVersion}.apk")
        }
    }
}

dependencies {
    // The plugin dex references the message-plane contract faces but must NOT
    // package them: the host app already carries those classes and parent-first
    // delegation resolves them at load time.
    compileOnly(project(":relay:contract"))
}

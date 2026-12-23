plugins {
    id("magisk.android.application")
    id("magisk.android.distribution")
    alias(libs.plugins.google.services)
    id("magisk.app.signing")
    id("magisk.app.packaging")
    id("magisk.android.compose")
}

// Wave 3 artifact-first: the sender log-channel contract mirrors the kit's own
// sender-module test. Source-shaped builds (-PforwardCoreSource, clone at
// magisk-forward-core/) export the kit checkout so the host-side mirror
// assertions run for real; artifact builds defer the kit half to kit CI
// (see LogChannelContractTest).
if (providers.gradleProperty("forwardCoreSource").orNull?.toBoolean() == true) {
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        systemProperty("xinyi.forwardKitSourcesRoot", rootProject.projectDir.resolve("magisk-forward-core").absolutePath)
    }
}


val versionNameStr = providers.gradleProperty("versionName")
    .orElse(libs.versions.versionName)
    .get()
val versionCodeInt = providers.gradleProperty("versionCode")
    .map { requireNotNull(it.toIntOrNull()) { "Invalid -PversionCode=$it" } }
    .orElse(libs.versions.versionCode.map { it.toInt() })
    .get()
val ndkVersionStr = libs.versions.ndk.get()
val allowConflictBypass = findProperty("allowConflictBypass")
    ?.toString()
    ?.toBooleanStrictOrNull()
    ?: false
val skipGoogleServices = findProperty("skipGoogleServices")
    ?.toString()
    ?.toBooleanStrictOrNull()
    ?: false
val generatedSmsCodeRulesAssetsDir = layout.buildDirectory.dir("generated/smscodeRulesAssets")
val syncSmsCodeRulesAssets = tasks.register<Sync>("syncSmsCodeRulesAssets") {
    val rulesRoot = rootProject.layout.projectDirectory.dir("smscode/rules")
    from(rulesRoot.dir("_meta")) {
        into("meta")
    }
    from(rulesRoot.dir("rules")) {
        into("rules")
    }
    into(generatedSmsCodeRulesAssetsDir.map { it.dir("smscode-rules") })
}

val verifyBundledSmsCodeRules = tasks.register("verifyBundledSmsCodeRules") {
    group = "verification"
    description = "Verify the generated APK assets match the smscode-core bundled rule contract."
    dependsOn(syncSmsCodeRulesAssets)
    val generatedRoot = generatedSmsCodeRulesAssetsDir.map { it.dir("smscode-rules") }
    inputs.dir(generatedRoot)
    doLast {
        val root = generatedRoot.get().asFile
        check(root.resolve("meta/rules-index.json").isFile) {
            "Bundled SMS code rules index is missing from smscode-rules/meta/rules-index.json"
        }
        check(root.resolve("rules").isDirectory) {
            "Bundled SMS code rules directory is missing from smscode-rules/rules"
        }
    }
}

android {
    namespace = "io.github.magisk317.relay"
    ndkVersion = ndkVersionStr

    // Dynamic Feature Module for E2EE is only used by Play variants.
    // The GitHub flavor ships no E2EE code at all: the matrix-rust-sdk runtime
    // arrives as a separately versioned plugin APK (features/matrix-e2ee-plugin)
    // that GithubPluginFeatureLoader downloads and loads via DexClassLoader.
    // AGP exposes dynamicFeatures as a global application setting, not a
    // per-variant switch. Keep the DFM attached only for dedicated Play bundle
    // or Play assemble invocations so mixed GitHub+Play validation commands do
    // not force GitHub variants to resolve Play-only feature variants.
    val requestedTasks = gradle.startParameter.taskNames
    val requestedAppTasks = requestedTasks.map { it.substringAfterLast(':') }
    val requestsMatrixFeature = requestedTasks.any { taskName ->
        taskName.contains(":features:matrix_e2ee")
    }
    val requestsPlayDynamicFeature = requestedAppTasks.any { taskName ->
        val normalized = taskName.substringAfterLast(':')
        normalized.contains("bundlePlay", ignoreCase = true) ||
            normalized.contains("packagePlay", ignoreCase = true) ||
            normalized.contains("assemblePlay", ignoreCase = true) ||
            normalized == "bundleRelease"
    }
    val requestsGithubVariant = requestedAppTasks.any { it.contains("Github", ignoreCase = true) }
    if ((requestsPlayDynamicFeature || requestsMatrixFeature) && !requestsGithubVariant) {
        dynamicFeatures += ":features:matrix_e2ee"
    }

    androidResources {
        localeFilters.addAll(listOf("en", "ru", "zh-rCN", "zh-rTW"))
    }

    defaultConfig {
        applicationId = "io.github.magisk317.xinyi.relay"

        versionCode = versionCodeInt
        versionName = versionNameStr

        buildConfigField("String", "LOG_TAG", "\"xinyi\"")
        buildConfigField("int", "MODULE_VERSION", "$versionCodeInt")
        buildConfigField("boolean", "ALLOW_CONFLICT_BYPASS", allowConflictBypass.toString())
    }

    productFlavors {
        getByName("play") {
            buildConfigField("boolean", "ENABLE_STANDARD_MODE_SERVICE", "false")
            // Google Play has not opened Android 38 for uploads yet and rejects a
            // targetSdk 38 bundle with "SDK version used by APK is too high"; the
            // github flavor keeps the catalog level (38).
            targetSdk = 37
        }
        getByName("github") {
            buildConfigField("boolean", "ENABLE_STANDARD_MODE_SERVICE", "true")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            assets.directories.add(generatedSmsCodeRulesAssetsDir.get().asFile.path)
        }
        getByName("play") {
            java.directories.add("src/xposed/kotlin")
            kotlin.directories.add("src/xposed/kotlin")
        }
        getByName("github") {
            setRoot("src/github")
            java.directories.add("src/xposed/kotlin")
            kotlin.directories.add("src/xposed/kotlin")
        }
    }

    packaging {
        resources {
            excludes += "**/*.kotlin_*"
            excludes += "META-INF/NOTICE.md"
            excludes += "META-INF/LICENSE.md"
            excludes += "META-INF/INDEX.LIST"
            merges += "META-INF/xposed/*"
        }
    }

}

tasks.named("preBuild") {
    dependsOn(verifyBundledSmsCodeRules)
}

tasks.matching { it.name.endsWith("GoogleServices") }.configureEach {
    if (skipGoogleServices) {
        enabled = false
    }
}

dependencies {
    implementation(libs.xposed.runtime)
    implementation(project(":policy"))
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
    implementation(project(":mobile:core"))
    implementation(project(":mobile:ui"))
    implementation(project(":mobile:feature:common"))
    implementation(project(":mobile:feature:settings"))
    implementation(libs.koin.androidx.compose)
    implementation(libs.koin.compose.viewmodel)
    implementation(libs.ui.kit)
    implementation(project(":relay:android"))
    implementation(libs.xposed.logging)
    implementation(libs.xposed.capability)
    implementation(libs.smscode.runtime)
    implementation(libs.smscode.verification.runtime)
    implementation(libs.smscode.verification.asProvider())
    implementation(libs.forward.engine.asProvider())

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.lifecycle.process)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.koin.android)
    implementation(libs.timber)

    add("playImplementation", platform(libs.firebase.bom))
    add("playImplementation", libs.firebase.analytics)
    add("playImplementation", libs.androidx.credential.core)
    add("playImplementation", libs.androidx.credential.play.services.auth)
    add("playImplementation", libs.google.id)
    add("githubImplementation", platform(libs.firebase.bom))
    add("githubImplementation", libs.firebase.analytics)
    add("githubImplementation", libs.shizuku.api)
    add("githubImplementation", libs.shizuku.provider)

    listOf("play", "github").forEach { flavor ->
        add("${flavor}Implementation", project(":hook:entry"))
        add("${flavor}Implementation", project(":xpbridge:core"))
        add("${flavor}Implementation", libs.libxposed.service)
        // The Xposed service bridge lives in the shared kit: every host talks to the framework
        // through the same bridge, so the framework hook targets land in the same store.
        add("${flavor}Implementation", libs.xposed.service)
        // The Xposed service bridge (src/xposed) consumes the runtime scope API;
        // other flavors keep their runtime classpath strictly behind mobile:core.
        add("${flavor}Implementation", project(":runtime"))
    }

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)

    // R8-only classpath shim: kotlinx-datetime 0.9.x calls
    // java.time.zone.ZoneRulesProvider.getVersions(), a JDK-internal class that
    // android.jar does not expose. compileOnly keeps it out of the APK.
    compileOnly(files(rootProject.file("gradle/r8-shim/java-time-zone-shim.jar")))
}

val verifyNoRuntimePipelineLeak = tasks.register("verifyNoRuntimePipelineLeak") {
    group = "verification"
    description = "Ensure the app shell does not directly depend on runtime/bootstrap/domain/platform implementation packages."

    val sourceRoot = layout.projectDirectory.dir("src/main/kotlin")
    val projectRoot = layout.projectDirectory.asFile
    val bannedRegexes = listOf(
        Regex("""^\s*import\s+io\.github\.magisk317\.relay\.(bootstrap|data|domain|platform|prefs)\."""),
    )

    inputs.dir(sourceRoot)

    doLast {
        val violations = sourceRoot
            .asFileTree
            .matching { include("**/*.kt") }
            .files
            .flatMap { source ->
                source.readLines().mapIndexedNotNull { index, line ->
                    if (bannedRegexes.any { it.containsMatchIn(line) }) {
                        "${source.relativeTo(projectRoot)}:${index + 1}: ${line.trim()}"
                    } else {
                        null
                    }
                }
            }

        if (violations.isNotEmpty()) {
            error(
                buildString {
                    appendLine("App must not directly depend on runtime/bootstrap/domain/platform implementation packages:")
                    violations.forEach { appendLine(it) }
                },
            )
        }
    }
}

tasks.named("check").configure {
    dependsOn(verifyNoRuntimePipelineLeak)
}

// Koin graph integrity is a build gate, not a quality-only test: the build job
// runs assembleGithubDebug, so a missing DI definition fails the build itself.
tasks.matching { it.name == "assembleGithubDebug" }.configureEach {
    dependsOn(":mobile:feature:overview:testGithubDebugUnitTest")
}

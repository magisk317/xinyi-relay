package io.github.magisk317.relay.app

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test

class LogChannelContractTest {
    @Test
    fun `app and hook derive diagnostics from debug or CI only`() {
        val sources = listOf(
            projectFile("app/src/main/kotlin/io/github/magisk317/relay/ui/app/SmsCodeApplication.kt"),
            projectFile("modules/hook/entry/src/main/kotlin/io/github/magisk317/relay/xp/LibXposedEntry.kt"),
        ).joinToString("\n") { it.readText() }
        val diagnosticExpression = "isDiagnosticBuild = BuildConfig.DEBUG || BuildConfig.IS_CI_BUILD || BuildConfig.BUILD_TYPE == \"debug\""

        assertEquals(2, sources.split(diagnosticExpression).size - 1)
        assertFalse(sources.contains("ALLOW_" + "PLAINTEXT_LOGS"))
        assertFalse(sources.contains("allow" + "PlaintextLogs"))
    }

    @Test
    fun `CI AAB intentionally uses release shape with diagnostic logging`() {
        // The GitLab android:ci:aab job was retired with the mirrored GitLab
        // android legs (2027-01-02); .github/workflows/ci-aab.yml is the sole
        // CI AAB leg now, so the same contract is asserted against the file
        // that actually produces the bundle. Single-job workflow: no slicing.
        val workflow = projectFile(".github/workflows/ci-aab.yml").readText()

        assertTrue(workflow.contains("MAGISK_IS_CI_BUILD: \"true\""))
        assertTrue(workflow.contains(":app:bundlePlayRelease"))
        // Release shape: signed with the release keystore on a stable compile
        // platform (never a debug variant, never a preview SDK), with the
        // diagnostic logging coming only from the CI build flag.
        assertTrue(workflow.contains("KEYSTORE_FILE: app/release.jks"))
        assertTrue(workflow.contains("-PcompileSdk=37.2"))
    }

    @Test
    fun `public release strips every owned Android log surface`() {
        val rules = projectFile("app/proguard-release.pro").readText()

        listOf("void v", "void d", "void i", "void w", "void e", "void log", "void structured").forEach {
            assertTrue(rules.contains(it), "Missing release XLog rule: $it")
        }
        assertTrue(rules.contains("class android.util.Log"))
        assertTrue(rules.contains("class io.github.magisk317.xposed.logging.TaggedLog"))
        assertTrue(rules.contains("int println"))
    }

    @Test
    fun `desktop logging is an explicit build property`() {
        val build = projectFile("desktop/build.gradle.kts").readText()
        val entry = projectFile("desktop/src/jvmMain/kotlin/io/github/magisk317/relay/desktop/Main.kt").readText()

        assertTrue(build.contains("MAGISK_IS_CI_BUILD"))
        assertTrue(build.contains("DIAGNOSTIC_LOGGING"))
        assertTrue(build.contains("!providers.gradleProperty(\"desktopVersion\").isPresent"))
        assertTrue(entry.contains("MagiskLogPolicy.install(isDiagnosticBuild = DesktopBuildConfig.DIAGNOSTIC_LOGGING)"))
        assertTrue(entry.contains("if (logPolicy.loggingEnabled)"))
    }

    @Test
    fun `sender logs never contain request or response bodies`() {
        // The sender ships inside the magisk-forward-core kit since the artifact-first Wave 3,
        // so its sources are only visible to source-shaped builds. The permanent contract lives
        // with the kit (SenderLogChannelContractTest in magisk-forward-core's sender module)
        // and runs in kit CI; this mirror stays live whenever -PforwardCoreSource places the
        // kit checkout (magisk-forward-core/) that the build exports to the unit-test JVM.
        val kitRoot = System.getProperty("xinyi.forwardKitSourcesRoot")
        Assumptions.assumeTrue(
            kitRoot != null,
            "Artifact-shaped build: the sender lives in the kit artifact and the kit-side " +
                "SenderLogChannelContractTest owns this contract.",
        )
        val senderRoot = File(kitRoot!!, "sender/src/main/kotlin")
        check(senderRoot.isDirectory) { "sender sources missing under $senderRoot" }
        val source = senderRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        assertFalse(source.contains("SLog.i(TAG, \"requestMsg:"))
        assertFalse(source.contains("SLog.i(TAG, \"Response:"))
        val bodyValueInLog = Regex(
            "SLog\\.[diwe]\\([^\\n]*(?:\\$\\{?(?:\\w+\\.)*(?:body|respBody|responseBody)\\b|[+,]\\s*(?:\\w+\\.)*(?:body|respBody|responseBody)\\b)",
        )
        assertFalse(bodyValueInLog.containsMatchIn(source))
    }

    @Test
    fun `custom log bridges never print directly to logcat`() {
        // The SenderLogger half belongs to the magisk-forward-core kit and is permanently owned
        // by the kit-side SenderLogChannelContractTest; source-shaped builds (-PforwardCoreSource)
        // re-check it here. The host-owned bridges below stay live in every shape.
        val kitRoot = System.getProperty("xinyi.forwardKitSourcesRoot")
        val kitBridge = kitRoot?.let {
            File(it, "sender/src/main/kotlin/io/github/magisk317/forward/sender/SenderLogger.kt")
        }
        val sources = listOfNotNull(
            kitBridge,
            projectFile("modules/relay/android/src/main/kotlin/io/github/magisk317/relay/android/common/utils/RelayLogger.kt"),
            projectFile("modules/relay/android/src/main/kotlin/io/github/magisk317/relay/android/diagnostics/ForwardFlowLog.kt"),
        ).joinToString("\n") { it.readText() }

        assertFalse(Regex("Log\\.(v|d|i|w|e|wtf|println)\\(").containsMatchIn(sources))
    }

    @Test
    fun `release does not install providers clients or sinks`() {
        val app = projectFile(
            "mobile/core/src/main/kotlin/io/github/magisk317/relay/app/AppInfrastructureCoordinator.kt",
        ).readText()
        val hook = projectFile(
            "modules/hook/entry/src/main/kotlin/io/github/magisk317/relay/xp/LibXposedEntry.kt",
        ).readText()
        val provider = projectFile(
            "modules/relay/android/src/xposed/kotlin/io/github/magisk317/relay/android/platform/xpbridge/RelayXposedLogProvider.kt",
        ).readText()
        val plugin = projectFile(
            "features/matrix-e2ee-plugin/src/main/kotlin/io/github/magisk317/relay/matrix/e2ee/plugin/PluginEntry.kt",
        ).readText()

        assertTrue(app.contains("if (logPolicy.loggingEnabled)"))
        assertTrue(hook.contains("if (logPolicy.loggingEnabled)"))
        assertTrue(provider.contains("if (!buildLoggingEnabled) return true"))
        assertTrue(plugin.contains("if (BuildConfig.DEBUG || BuildConfig.IS_CI_BUILD)"))
    }

    @Test
    fun `production code never re-enables the in-memory log test seam`() {
        val seamCall = Regex("\\.\\s*(setTestSink|setLogPrinterForTest)\\s*\\(")
        val offenders = productionSources().filter { source ->
            seamCall.containsMatchIn(source.readText())
        }.map { it.relativeTo(projectRoot()).invariantSeparatorsPath }

        assertTrue(
            offenders.isEmpty(),
            "A test sink bypasses the release log gate, so production code must not install one: $offenders",
        )
    }

    private fun projectRoot(): File = generateSequence(File(".").canonicalFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }

    private fun productionSources(): List<File> {
        val skipped = setOf("build", ".gradle", ".kotlin", "node_modules")
        return projectRoot().walkTopDown()
            .onEnter { dir -> dir.name !in skipped && !dir.name.startsWith(".") }
            .filter { it.isFile && it.extension in setOf("kt", "java") && it.invariantSeparatorsPath.contains("/src/main") }
            .toList()
    }

    private fun projectFile(relativePath: String): File {
        return generateSequence(File(".").canonicalFile) { it.parentFile }
            .map { root -> File(root, relativePath) }
            .firstOrNull { it.exists() }
            ?: error("Cannot resolve project file: $relativePath")
    }
}

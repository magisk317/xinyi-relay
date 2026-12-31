package io.github.magisk317.relay.domain.recovery

import io.github.magisk317.xposed.logging.XLog
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object RootShellExecutor {

    internal data class ShellResult(
        val exitCode: Int,
        val output: String,
    ) {
        val success: Boolean
            get() = exitCode == 0
    }

    private const val DEFAULT_TIMEOUT_SEC = 10L

    fun canUseRoot(): Boolean {
        val result = execute("id -u", timeoutSec = 5)
        return result.success && result.output.trim() == "0"
    }

    fun hasSqlite3(): Boolean {
        val result = execute("command -v sqlite3 >/dev/null 2>&1", timeoutSec = 5)
        return result.success
    }

    fun run(command: String, timeoutSec: Long = DEFAULT_TIMEOUT_SEC): ShellResult {
        return execute(command, timeoutSec)
    }

    private fun execute(command: String, timeoutSec: Long): ShellResult {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val completed = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!completed) {
                process.destroy()
                if (process.isAlive) {
                    process.destroyForcibly()
                }
                return ShellResult(
                    exitCode = -2,
                    output = "",
                )
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }
            ShellResult(
                exitCode = process.exitValue(),
                output = output,
            )
        } catch (e: IOException) {
            XLog.w(message = "run failed: %s", e.message ?: e.javaClass.simpleName)
            ShellResult(
                exitCode = -1,
                output = "",
            )
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            XLog.w(message = "run interrupted: %s", e.message ?: e.javaClass.simpleName)
            ShellResult(
                exitCode = -1,
                output = "",
            )
        } catch (e: SecurityException) {
            XLog.w(message = "run denied: %s", e.message ?: e.javaClass.simpleName)
            ShellResult(
                exitCode = -1,
                output = "",
            )
        }
    }
}

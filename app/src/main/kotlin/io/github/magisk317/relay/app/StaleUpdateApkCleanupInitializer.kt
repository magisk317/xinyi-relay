package io.github.magisk317.relay.app

import android.app.Application
import io.github.magisk317.relay.BuildConfig
import io.github.magisk317.xposed.logging.XLog
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The ui-kit AppUpdateDownloader stores installer APKs under `filesDir/updates` named
 * `update-<versionName>-<versionCode>.apk` and only removes a file when it re-downloads
 * the exact same version, so every completed upgrade leaves the previous release's APK
 * behind. Sweep those leftovers at startup: delete every `update-*.apk` whose embedded
 * version is not the one this process runs. Only that directory and that name pattern
 * are ever considered (partial `.part` scratch and anything else stay untouched), and
 * failures are logged and skipped.
 */
class StaleUpdateApkCleanupInitializer : AppInitializer {
    override fun init(application: Application) {
        cleanupScope.launch {
            // Same directory contract as the kit downloader: File(filesDir, "updates").
            val removed = cleanupStaleUpdateApks(
                directory = File(application.filesDir, UPDATES_DIR_NAME),
                currentVersionName = BuildConfig.VERSION_NAME,
                currentVersionCode = BuildConfig.VERSION_CODE,
            )
            if (removed > 0) {
                XLog.i(message = "Stale update APK cleanup removed %d leftover installer file(s)", removed)
            }
        }
    }

    companion object {
        private const val UPDATES_DIR_NAME = "updates"
        private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

private val updateApkName = Regex("update-(.+)-(\\d+)\\.apk")

internal fun cleanupStaleUpdateApks(
    directory: File,
    currentVersionName: String,
    currentVersionCode: Int,
): Int {
    val candidates = directory.listFiles() ?: return 0
    var removed = 0
    for (file in candidates) {
        if (!file.isFile || !isStaleUpdateApk(file.name, currentVersionName, currentVersionCode)) {
            continue
        }
        runCatching { file.delete() }
            .onSuccess { deleted ->
                if (deleted) {
                    removed++
                } else {
                    XLog.w(message = "Stale update APK cleanup: delete returned false for %s", file.name)
                }
            }
            .onFailure { error ->
                XLog.w(
                    message = "Stale update APK cleanup: failed to delete %s: %s",
                    file.name,
                    error.message ?: error.javaClass.simpleName,
                )
            }
    }
    return removed
}

internal fun isStaleUpdateApk(
    fileName: String,
    currentVersionName: String,
    currentVersionCode: Int,
): Boolean {
    val match = updateApkName.matchEntire(fileName) ?: return false
    if (match.groupValues[1] != currentVersionName) {
        return true
    }
    return match.groupValues[2].toIntOrNull() != currentVersionCode
}

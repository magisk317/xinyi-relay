package io.github.magisk317.relay.platform.messageplane

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Looper
import dalvik.system.DexClassLoader
import io.github.magisk317.relay.contract.messageplane.MessagePlaneBridge
import io.github.magisk317.relay.contract.messageplane.MessagePlanePluginControl
import io.github.magisk317.relay.contract.messageplane.MessagePlanePluginState
import io.github.magisk317.relay.contract.plugin.RelayMarketBridge
import io.github.magisk317.relay.contract.plugin.RelayMarketListing
import io.github.magisk317.relay.contract.plugin.RelayPluginIds
import io.github.magisk317.relay.contract.plugin.compareMarketVersions
import io.github.magisk317.relay.runtime.BuildConfig
import io.github.magisk317.xposed.logging.MagiskOtel
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Downloads, verifies and DexClassLoader-loads the message-plane plugin APK.
 *
 * The plugin is published per catalog `message-plane-plugin` version under
 * `<registryBase>/<version>/` in the GitLab generic package registry, and the
 * hosted marketplace catalog (see [RelayMarketBridge]) may pin a strictly
 * newer version with its download url and mandatory sha256; with no listing
 * the loader falls back to the version the host app was built against.
 * Security model (identical to the E2EE plugin mold): the plugin APK must carry
 * the same signing certificate as the host app, enforced before any plugin code
 * runs, with an optional `.sha256` sidecar checked first.
 *
 * Unlike the E2EE plugin this APK is pure Kotlin (its contract faces are
 * compileOnly against `:relay:contract` and resolve parent-first from the
 * host), so there are no native libraries to extract and no ABI splits.
 *
 * The DexClassLoader and its entry method stay cached for the life of the
 * process: a DexClassLoader cannot be unloaded, so re-installing after an
 * in-process uninstall must re-invoke the resident entry rather than build a
 * second loader ART would refuse.
 */
object MessagePluginLoader : MessagePlanePluginControl {

    @Volatile
    private var currentState: MessagePlanePluginState = MessagePlanePluginState.NOT_INSTALLED

    @Volatile
    private var currentProgress: Int = 0

    @Volatile
    private var lastError: String? = null

    private var appContext: Context? = null

    /** Plugin class loader and entry method of the current process, if loaded. */
    private var residentPlugin: ResidentMessagePlugin? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    override val state: MessagePlanePluginState get() = currentState
    override val progress: Int get() = currentProgress
    override val errorMessage: String? get() = lastError
    override val pluginVersion: String
        get() = residentPlugin?.pluginVersion?.takeIf {
            currentState == MessagePlanePluginState.AVAILABLE
        } ?: expectedPluginVersion()

    /** Load an already downloaded plugin on process start, if any. */
    fun init(context: Context) {
        appContext = context.applicationContext
        // Publish the user-facing control endpoint for feature UI modules.
        MessagePlaneBridge.pluginControl = this
        scope.launch { loadCachedIfPossible(context.applicationContext) }
    }

    /**
     * Download (if needed) and load the plugin, then install its callback on
     * [MessagePlaneBridge]. Callbacks fire on the main thread.
     */
    override fun install(
        onProgress: ((Int) -> Unit)?,
        onSuccess: (() -> Unit)?,
        onFailure: ((String) -> Unit)?,
    ) {
        if (currentState == MessagePlanePluginState.AVAILABLE && marketPin() == null) {
            mainCallback { onSuccess?.invoke() }
            return
        }
        if (currentState == MessagePlanePluginState.DOWNLOADING) {
            // A caller waiting on the result must be released, not hang
            // forever because a different install is already in flight.
            mainCallback { onFailure?.invoke("message-plane plugin install already in progress") }
            return
        }
        val context = appContext ?: run {
            mainCallback { onFailure?.invoke("message-plane plugin loader not initialized") }
            return
        }
        scope.launch {
            mutex.withLock {
                if (currentState == MessagePlanePluginState.AVAILABLE && marketPin() == null) {
                    withContext(Dispatchers.Main) { onSuccess?.invoke() }
                    return@withLock
                }
                currentState = MessagePlanePluginState.DOWNLOADING
                currentProgress = 0
                lastError = null
                val version = expectedPluginVersion()
                // Last stage fully entered before the failure: makes the
                // install/load split reachable instead of comparing a state
                // that is always DOWNLOADING here (making LOAD_FAILED dead).
                var failedStage = "download"
                val failure = runCatching {
                    val apk = downloadPlugin(context, version) { percent ->
                        currentProgress = percent
                        MainScope().launch(Dispatchers.Main) { onProgress?.invoke(percent) }
                    }
                    failedStage = "verify"
                    verifyManifest(context, apk, version)
                    verifySignature(context, apk)
                    failedStage = "load"
                    activatePlugin(context, apk, version)
                }.exceptionOrNull()
                if (failure == null) {
                    currentState = MessagePlanePluginState.AVAILABLE
                    currentProgress = 100
                    report("installed", null)
                    withContext(Dispatchers.Main) { onSuccess?.invoke() }
                } else {
                    val message = failure.describeFailure()
                    lastError = message
                    currentState = if (failedStage == "load") {
                        MessagePlanePluginState.LOAD_FAILED
                    } else {
                        MessagePlanePluginState.INSTALL_FAILED
                    }
                    report("install_failed_$failedStage", failure)
                    withContext(Dispatchers.Main) { onFailure?.invoke(message) }
                }
            }
        }
    }

    /**
     * Remove the downloaded plugin and restore the host fallback policy.
     *
     * Deletes the plugin APK, its checksum sidecar and the optimized dex cache,
     * and clears the bridge callback so receiver dispatch falls back to the
     * host defaults. The already-loaded plugin classes stay resident for the
     * life of the process (Android cannot unload a DexClassLoader) but no code
     * path reaches them afterwards. Safe to call in any state. Callbacks fire
     * on the main thread.
     */
    override fun uninstall(
        onSuccess: (() -> Unit)?,
        onFailure: ((String) -> Unit)?,
    ) {
        val context = appContext ?: run {
            mainCallback { onFailure?.invoke("message-plane plugin loader not initialized") }
            return
        }
        scope.launch {
            val failure = mutex.withLock {
                runCatching {
                    // residentPlugin is deliberately kept: the class loader stays
                    // mapped for the life of the process and a later install must
                    // re-activate through it (see activatePlugin).
                    MessagePlaneBridge.callback = null
                    var freed = deleteRecursively(File(context.filesDir, PLUGIN_DIR_ROOT))
                    freed += deleteRecursively(File(context.codeCacheDir, OPTIMIZED_DIR))
                    currentState = MessagePlanePluginState.NOT_INSTALLED
                    currentProgress = 0
                    lastError = null
                    report("uninstalled_freed_${freed}B", null)
                }.exceptionOrNull()
            }
            if (failure == null) {
                withContext(Dispatchers.Main) { onSuccess?.invoke() }
            } else {
                val message = failure.describeFailure()
                lastError = message
                report("uninstall_failed", failure)
                withContext(Dispatchers.Main) { onFailure?.invoke(message) }
            }
        }
    }

    /**
     * Run a caller-supplied UI callback on the main thread regardless of the
     * thread the public entry point was called from (feature screens call
     * install()/uninstall() from composition; other callers may not).
     */
    private fun mainCallback(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            MainScope().launch(Dispatchers.Main) { block() }
        }
    }

    private suspend fun loadCachedIfPossible(context: Context) {
        mutex.withLock {
            if (currentState == MessagePlanePluginState.AVAILABLE) return@withLock
            // Load the newest version present on disk, not the currently pinned
            // one: the marketplace listing may arrive after this scan, and an
            // already-installed plugin must load regardless of catalog freshness.
            val cached = File(context.filesDir, PLUGIN_DIR_ROOT)
                .listFiles { file -> file.isDirectory }
                ?.map { it.name to it.resolve(PLUGIN_APK_NAME) }
                ?.filter { (_, apk) -> apk.isFile && apk.length() > 0L }
                ?.maxWithOrNull { left, right -> compareMarketVersions(left.first, right.first) }
            if (cached == null) return@withLock
            val (version, apk) = cached
            val failure = runCatching {
                verifyManifest(context, apk, version)
                verifySignature(context, apk)
                loadPlugin(context, apk, version)
            }.exceptionOrNull()
            if (failure == null) {
                currentState = MessagePlanePluginState.AVAILABLE
            } else {
                // A stale/corrupt cache must not wedge startup; drop it so the
                // next install starts from a clean download.
                apk.delete()
                report("cached_load_failed", failure)
            }
        }
    }

    private fun downloadPlugin(context: Context, version: String, onProgress: (Int) -> Unit): File {
        val dir = pluginDir(context, version)
        val apk = dir.resolve(PLUGIN_APK_NAME)
        if (apk.isFile && apk.length() > 0L) {
            onProgress(100)
            return apk
        }
        val url = fileUrl(version)
        downloadToFile(url, apk, onProgress) || error("download failed: $url")
        onProgress(100)
        val pinnedSha = marketPin()?.takeIf { it.version == version }?.sha256?.takeIf { it.isNotBlank() }
        if (pinnedSha != null) {
            // Marketplace listings carry a mandatory digest: a swapped registry
            // object must fail closed here, ahead of any check the downloaded
            // content itself could steer.
            val actualHash = sha256(apk)
            if (!pinnedSha.equals(actualHash, ignoreCase = true)) {
                apk.delete()
                error("plugin checksum mismatch")
            }
            return apk
        }
        val checksumUrl = url + ".sha256"
        val checksumFile = dir.resolve("$PLUGIN_APK_NAME.sha256")
        val downloaded = runCatching { downloadToFile(checksumUrl, checksumFile, null) }.getOrDefault(false)
        if (downloaded) {
            val expectedHash = checksumFile.readText().trim().substringBefore(' ').substringAfterLast(':')
            val actualHash = sha256(apk)
            if (!expectedHash.equals(actualHash, ignoreCase = true)) {
                apk.delete()
                error("plugin checksum mismatch")
            }
        } else {
            checksumFile.delete()
            // Not fatal: the registry copy may predate sidecar publishing; the
            // signature check below is the real gate.
            report("checksum_sidecar_missing", null)
        }
        return apk
    }

    private fun downloadToFile(url: String, dest: File, onProgress: ((Int) -> Unit)?): Boolean {
        dest.parentFile?.mkdirs()
        val temp = File(dest.parentFile, "${dest.name}.part")
        val request = Request.Builder().url(url).build()
        return runCatching {
            httpClient().newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    report("download_http_${response.code}", null)
                    return@use false
                }
                val body = response.body
                val total = body.contentLength()
                var downloaded = 0L
                var lastPercent = -1
                body.byteStream().use { input ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (total > 0) {
                                val percent = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    currentProgress = percent
                                    onProgress?.invoke(percent)
                                }
                            }
                        }
                    }
                }
                if (!temp.renameTo(dest)) {
                    temp.copyTo(dest, overwrite = true)
                    temp.delete()
                }
                true
            }
        }.getOrElse {
            temp.delete()
            false
        }
    }

    private fun verifyManifest(context: Context, apk: File, expectedVersion: String) {
        val json = ZipFile(apk).use { zip ->
            val entry = zip.getEntry(PLUGIN_MANIFEST_ASSET) ?: error("plugin manifest missing")
            zip.getInputStream(entry).bufferedReader().use { it.readText() }
        }
        val manifest = JSONObject(json)
        val pluginVersion = manifest.optString("pluginVersion")
        if (pluginVersion != expectedVersion) {
            error("plugin version $pluginVersion does not match expected $expectedVersion")
        }
        val contractVersion = manifest.optInt("contractVersion", 0)
        if (contractVersion != CONTRACT_VERSION) {
            error("plugin contract $contractVersion does not match host contract $CONTRACT_VERSION")
        }
        val minBaseVersionCode = manifest.optInt("minBaseVersionCode", 0)
        val hostVersionCode = hostVersionCode(context)
        if (minBaseVersionCode > hostVersionCode) {
            error("plugin requires base app versionCode >= $minBaseVersionCode, host is $hostVersionCode")
        }
    }

    @Suppress("DEPRECATION")
    private fun hostVersionCode(context: Context): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifySignature(context: Context, apk: File) {
        val hostSignatures = hostSignatures(context)
        if (hostSignatures.isEmpty()) error("host signatures unavailable")
        val info = context.packageManager.getPackageArchiveInfo(
            apk.absolutePath,
            PackageManager.GET_SIGNATURES,
        )
        val pluginSignatures = info?.signatures?.toList().orEmpty()
        if (pluginSignatures.isEmpty()) error("cannot read plugin signatures")
        val hostHashes = hostSignatures.map { it.toCharsString() }.sorted()
        val pluginHashes = pluginSignatures.map { it.toCharsString() }.sorted()
        if (hostHashes != pluginHashes) error("plugin signature does not match host app")
    }

    @Suppress("DEPRECATION")
    private fun hostSignatures(context: Context): List<android.content.pm.Signature> {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } else {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            info.signatures?.toList().orEmpty()
        }
    }

    /**
     * Make the plugin's callback active. Reuses the resident class loader when
     * this process already loaded the plugin once (the only case that can reach
     * here is a re-install after an in-process uninstall); otherwise loads the
     * freshly verified APK.
     */
    private fun activatePlugin(context: Context, apk: File, version: String) {
        val resident = residentPlugin
        if (resident != null && resident.pluginVersion == version) {
            val callbackBefore = MessagePlaneBridge.callback
            val reinstall = runCatching { resident.installEntry.invoke(null, context.applicationContext) }
            reinstall.exceptionOrNull()?.let { failure ->
                throw IllegalStateException(
                    "message-plane plugin is no longer loadable in this process; " +
                        "restart the app before reinstalling",
                    failure,
                )
            }
            if (MessagePlaneBridge.callback === callbackBefore) {
                error("plugin entry did not install a message-plane callback")
            }
            return
        }
        loadPlugin(context, apk, version)
    }

    private fun loadPlugin(context: Context, apk: File, version: String) {
        val optimizedDir = File(context.codeCacheDir, OPTIMIZED_DIR).apply { mkdirs() }
        // ART refuses to open a writable file as dex ("Writable dex file ... is
        // not allowed"): a dex that can still be rewritten after signature
        // verification would defeat it. The APK lands 0600 from the download,
        // so flip it read-only here — this also covers the cached-load path.
        apk.setReadOnly()
        // No librarySearchPath: the plugin APK ships no native code.
        val loader = DexClassLoader(apk.absolutePath, optimizedDir.absolutePath, null, context.classLoader)
        val callbackBefore = MessagePlaneBridge.callback
        val entryClass = try {
            loader.loadClass(PLUGIN_ENTRY_CLASS)
        } catch (_: ClassNotFoundException) {
            error("plugin entry class $PLUGIN_ENTRY_CLASS missing")
        }
        val installEntry = entryClass.getMethod("install", Context::class.java)
        // Cache the resident loader before invoking the entry: if the entry
        // throws, this class loader is still wedged into the process, so every
        // later attempt must go through this instance instead of building a
        // second DexClassLoader that ART would refuse.
        residentPlugin = ResidentMessagePlugin(version, loader, installEntry)
        installEntry.invoke(null, context.applicationContext)
        if (MessagePlaneBridge.callback === callbackBefore) {
            error("plugin entry did not install a message-plane callback")
        }
    }

    /**
     * The marketplace listing to act on: only strictly newer builds take over
     * from the compile-time pin, so a stale or odd catalog can never downgrade
     * or churn reinstalls of the built-in version.
     */
    private fun marketPin(): RelayMarketListing? =
        RelayMarketBridge.listingFor(RelayPluginIds.MESSAGE_PLANE)
            ?.takeIf { compareMarketVersions(it.version, BuildConfig.MESSAGE_PLANE_PLUGIN_VERSION) > 0 }

    private fun expectedPluginVersion(): String =
        marketPin()?.version ?: BuildConfig.MESSAGE_PLANE_PLUGIN_VERSION

    private fun fileUrl(version: String): String =
        marketPin()?.takeIf { it.version == version }?.fileUrl
            ?: "$REGISTRY_BASE_URL/$version/${pluginFileName(version)}"

    internal fun pluginFileName(version: String): String =
        "xinyi-message-plane-plugin_v$version.apk"

    /**
     * The reflective PluginEntry.install call wraps whatever actually broke in
     * an InvocationTargetException whose own message is null, so walk the cause
     * chain to surface the real error.
     */
    private fun Throwable.describeFailure(): String = buildString {
        var current: Throwable? = this@describeFailure
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (isNotEmpty()) append(" <- ")
            append(current.javaClass.name)
            current.message?.let { append(": ").append(it) }
            current = current.cause
            depth++
        }
        if (current != null) append(" <- ...")
    }

    private fun pluginDir(context: Context, version: String): File =
        File(context.filesDir, "$PLUGIN_DIR_ROOT/$version")

    private fun deleteRecursively(file: File): Long {
        if (!file.exists()) return 0L
        var freed = 0L
        if (file.isDirectory) {
            file.listFiles()?.forEach { child -> freed += deleteRecursively(child) }
        }
        freed += file.length()
        file.delete()
        return freed
    }

    private fun httpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun report(reason: String, error: Throwable?) {
        MagiskOtel.event(
            name = "app.monitor",
            attributes = buildMap {
                put("result", if (reason.startsWith("download_http")) "error" else "info")
                put("reason", "message_plane_plugin_$reason")
                put("process", "app")
                error?.let { put("error_class", it.javaClass.simpleName.ifBlank { "unknown" }) }
            },
            statusOk = !reason.startsWith("download_http"),
        )
    }

    private const val MAX_CAUSE_DEPTH = 8
    private const val PLUGIN_APK_NAME = "plugin.apk"
    private const val PLUGIN_MANIFEST_ASSET = "assets/plugin-manifest.json"
    private const val PLUGIN_ENTRY_CLASS = "io.github.magisk317.relay.messageplane.plugin.PluginEntry"

    /** Optimized dex output directory handed to DexClassLoader. */
    private const val OPTIMIZED_DIR = "message-plane-plugin"

    /** filesDir root holding one subdirectory per downloaded plugin version. */
    private const val PLUGIN_DIR_ROOT = "message-plane-plugin"

    /** Contract revision the host speaks; bump on incompatible contract changes. */
    private const val CONTRACT_VERSION = 1

    /** GitLab generic package registry for the plugin APKs (project 84113188). */
    private const val REGISTRY_BASE_URL =
        "https://gitlab.com/api/v4/projects/84113188/packages/generic/xinyi-message-plane-plugin"
}

/**
 * The plugin's class loader and entry method, resident for the life of the
 * process once [MessagePluginLoader.loadPlugin] has run. Kept across an
 * uninstall because neither can be recreated in the same process.
 */
private class ResidentMessagePlugin(
    val pluginVersion: String,
    val classLoader: DexClassLoader,
    val installEntry: Method,
)

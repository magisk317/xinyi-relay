package io.github.magisk317.relay.matrix.e2ee
import io.github.magisk317.forward.contract.model.ProxyType
import android.content.Context
import io.github.magisk317.forward.sender.SenderSettingSanitizer
import io.github.magisk317.forward.sender.config.MatrixSetting
import java.io.File
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.HttpSettings
import org.matrix.rustcomponents.sdk.Session
import org.matrix.rustcomponents.sdk.SyncSettingsV2
import org.matrix.rustcomponents.sdk.Timeline

/**
 * Client lifecycle and session persistence for the Matrix E2EE runtime.
 * Owns the cached client/session state; MatrixE2eeRuntime keeps the send
 * pipeline, diagnostics and auth classification.
 */
@Suppress("TooGenericExceptionCaught")
internal object MatrixClientSession {
    private const val TAG = "MatrixE2eeUtils"

    private const val LOGIN_SESSION_FILENAME = "session.json"
    private const val LOGIN_DEVICE_DISPLAY_NAME = "XinyiRelay"
    private const val CLIENT_INIT_TIMEOUT_MS = 30_000L // 30 seconds
    private const val E2EE_INIT_TIMEOUT_MS = 15_000L
    private const val INITIAL_KEY_SYNC_TIMEOUT_MS = 30_000L

    private val clientMutex = Mutex()
    private var cachedClient: Client? = null
    private var cachedAccessToken: String? = null
    // Tracks whether the initial sync has been performed for the current client.
    // The SDK's high-level Timeline API handles encryption automatically,
    // but requires at least one sync to:
    // 1. Upload device identity keys and one-time keys to the homeserver
    // 2. Process incoming to-device events (key shares, Olm session establishment)
    // 3. Replenish one-time keys when the server-side count falls below threshold
    // After the initial sync, these operations are triggered internally by the SDK
    // on subsequent sends.
    private var initialSyncDone: Boolean = false

    internal suspend fun ensureKeySyncReady(client: Client) {
        if (initialSyncDone) return

        // Wait for background E2EE initialization tasks (key upload, etc.)
        // that were started by restoreSession(). This ensures device keys are
        // uploaded to the homeserver before we attempt to send.
        SLog.d(TAG, "Waiting for E2EE initialization tasks to complete...")
        withTimeout(E2EE_INIT_TIMEOUT_MS) {
            client.encryption().waitForE2eeInitializationTasks()
        }
        SLog.d(TAG, "E2EE initialization tasks completed")

        // Attempt a quick sync to process to-device events and establish
        // Megolm sessions. Use a short timeout — if the server takes too long
        // (e.g. large initial sync), skip it and let Timeline send handle key
        // distribution inline (the SDK does this automatically).
        try {
            SLog.d(TAG, "Performing initial sync for key synchronization...")
            withTimeout(INITIAL_KEY_SYNC_TIMEOUT_MS) {
                client.syncOnceV2(SyncSettingsV2(timeoutMs = 0u.toULong()))
            }
            SLog.i(TAG, "Initial key sync completed successfully")
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException(
                "Initial key sync timed out before E2EE send: ${e.message}",
                e,
            )
        } catch (e: Exception) {
            throw IllegalStateException(
                "Initial key sync failed before E2EE send: " +
                    "${e.javaClass.simpleName}: ${e.message}",
                e,
            )
        }

        initialSyncDone = true
    }

    internal suspend fun invalidateClientAndSession(context: Context, setting: MatrixSetting) {
        val safeSetting = SenderSettingSanitizer.sanitizeMatrixSetting(setting)
        clientMutex.withLock {
            cachedClient?.let { client ->
                closeClientSafely(client)
                cachedClient = null
            }
            cachedAccessToken = null
            initialSyncDone = false
            val cacheKey = safeSetting.username.trim()
            if (cacheKey.isNotBlank()) {
                val storeDir = getStoreDir(context, cacheKey)
                val sessionFile = File(storeDir, LOGIN_SESSION_FILENAME)
                if (sessionFile.exists()) {
                    sessionFile.delete()
                    SLog.w(TAG, "Deleted stale session file after 401 auth error: ${sessionFile.absolutePath}")
                }
            }
        }
    }

    internal suspend fun getOrCreateClient(
        context: Context,
        setting: MatrixSetting,
        forceRefresh: Boolean = false,
    ): Client {
        val cacheKey = setting.username.trim()
        clientMutex.withLock {
            if (forceRefresh) {
                cachedClient?.let { closeClientSafely(it) }
                cachedClient = null
                cachedAccessToken = null
                initialSyncDone = false
                val storeDir = getStoreDir(context, cacheKey)
                val sessionFile = File(storeDir, LOGIN_SESSION_FILENAME)
                if (sessionFile.exists()) {
                    sessionFile.delete()
                }
            }

            // Return cached client if credentials haven't changed
            cachedClient?.let { client ->
                if (cachedAccessToken == cacheKey) return client
                // Access token changed — close old client safely before building new one
                closeClientSafely(client)
                cachedClient = null
                cachedAccessToken = null
                initialSyncDone = false
            }

            // Build new client with a 30-second timeout
            try {
                val client = withTimeout(CLIENT_INIT_TIMEOUT_MS) {
                    buildAndRestoreClient(context, setting)
                }
                cachedAccessToken = cacheKey
                return client
            } catch (e: TimeoutCancellationException) {
                SLog.e(TAG, "Client initialization timed out after ${CLIENT_INIT_TIMEOUT_MS}ms")
                throw IllegalStateException(
                    "CryptoEngine initialization timed out (${CLIENT_INIT_TIMEOUT_MS / 1000}s limit exceeded)",
                    e
                )
            }
        }
    }

    internal suspend fun getClientForVerification(
        context: Context,
        setting: MatrixSetting,
        forceRefresh: Boolean = false,
    ): Client {
        val safeSetting = SenderSettingSanitizer.sanitizeMatrixSetting(setting)
        return getOrCreateClient(context, safeSetting, forceRefresh)
    }

    /**
     * Build a new Client instance and restore session.
     * This is separated from getOrCreateClient to keep the timeout boundary clear.
     *
     * If build() or restoreSession() throws a store-related exception (e.g. database corruption,
     * crypto store errors), the store directory is deleted and the operation is retried once.
     * If the retry also fails, the exception propagates (triggering plaintext fallback).
     */
    internal suspend fun buildAndRestoreClient(context: Context, setting: MatrixSetting): Client {
        // Store directory is keyed by the username hash (stable across logins)
        val storeDir = getStoreDir(context, setting.username.trim())

        return try {
            buildClientWithSession(setting, storeDir)
        } catch (e: Exception) {
            val messageLower = (e.message ?: "").lowercase()
            val isAuthError = messageLower.contains("m_unknown_token") ||
                              messageLower.contains("token is not active") ||
                              messageLower.contains("unauthorized") ||
                              messageLower.contains("authentication")

            if (isStoreCorruptionException(e) || isAuthError) {
                SLog.w(
                    TAG,
                    "Crypto store corrupted or auth failed, deleting store and retrying. " +
                        "Reason: ${e.javaClass.simpleName}: ${e.message}",
                    e,
                )
                // Delete the corrupted store directory and session file
                storeDir.deleteRecursively()
                // Recreate the store directory
                storeDir.mkdirs()
                // Retry once — if this also fails, let it propagate
            buildClientWithSession(setting, storeDir)
            } else {
                throw e
            }
        }.also { client ->
            cachedClient = client
            // Enable send queues so the SDK processes outgoing to-device messages
            // (Megolm session key distribution) during sync.
            client.enableAllSendQueues(true)
        }
    }

    /**
     * Builds a Client and restores the session. Throws on any failure.
     * Extracted to allow retry logic in [buildAndRestoreClient].
     */
    internal suspend fun buildClientWithSession(
        setting: MatrixSetting,
        storeDir: File,
    ): Client {
        prepareLoginStoreForExpectedSession(setting, storeDir)

        SLog.d(TAG, "Matrix E2EE room key recipient strategy: all_devices")
        val builder = ClientBuilder()
            .homeserverUrl(MatrixE2eeSendPolicy.normalizeHomeserverForSession(setting.homeserver))
            .sessionPaths(storeDir.absolutePath, storeDir.absolutePath)
            .autoEnableCrossSigning(true)
            // Distribute Megolm session keys to ALL devices in the room,
            // regardless of cross-signing verification status. Without this,
            // the default IDENTITY_BASED_STRATEGY only shares keys with devices
            // signed by their owner's cross-signing identity — causing
            // "sender's device has not sent us the keys" for unverified recipients.
            .roomKeyRecipientStrategy(uniffi.matrix_sdk_crypto.CollectStrategy.ALL_DEVICES)

        // Configure proxy if needed
        if (setting.proxyType != ProxyType.DIRECT &&
            setting.proxyHost.isNotBlank() &&
            setting.proxyPort.isNotBlank()
        ) {
            val port = setting.proxyPort.toIntOrNull() ?: 0
            if (port > 0) {
                val proxyUrl = when (setting.proxyType) {
                    ProxyType.HTTP -> "http://${setting.proxyHost}:$port"
                    ProxyType.SOCKS -> "socks5://${setting.proxyHost}:$port"
                    else -> null
                }
                if (proxyUrl != null) {
                    builder.httpSettings(HttpSettings().apply { proxy = proxyUrl })
                }
            }
        }

        val client = builder.build()

        // Authenticate with username+password (stable device session).
        run {
            val sessionFile = File(storeDir, LOGIN_SESSION_FILENAME)
            if (sessionFile.exists()) {
                try {
                    val sessionStr = sessionFile.readText()
                    val sessionJson = JSONObject(sessionStr)
                    val session = Session(
                        accessToken = sessionJson.getString("accessToken"),
                        refreshToken = sessionJson.optString("refreshToken").takeIf { it.isNotBlank() },
                        userId = sessionJson.getString("userId"),
                        deviceId = sessionJson.getString("deviceId"),
                        homeserverUrl = sessionJson.getString("homeserverUrl"),
                        oauthData = null,
                        slidingSyncVersion = org.matrix.rustcomponents.sdk.SlidingSyncVersion.NONE,
                    )
                    client.restoreSession(session)
                    SLog.d(TAG, "Restored session for ${session.userId} (${session.deviceId})")
                    return client
                } catch (e: Exception) {
                    SLog.w(TAG, "Failed to restore session from file: ${e.message}, will login fresh")
                }
            }

            // Login with credentials — SDK manages token lifecycle, device_id is stable.
            try {
                SLog.d(TAG, "Logging in with username/password...")
                client.login(
                    setting.username.trim(),
                    setting.password,
                    LOGIN_DEVICE_DISPLAY_NAME,
                    MatrixE2eeSendPolicy.LOGIN_DEVICE_ID,
                )
                SLog.i(TAG, "Login successful")

                // Save session for future restore
                val session = client.session()
                val sessionJson = JSONObject().apply {
                    put("accessToken", session.accessToken)
                    put("refreshToken", session.refreshToken ?: "")
                    put("userId", session.userId)
                    put("deviceId", session.deviceId)
                    put("homeserverUrl", session.homeserverUrl)
                }
                sessionFile.writeText(sessionJson.toString())
            } catch (e: Exception) {
                closeClientSafely(client)
                throw IllegalStateException("Matrix login failed: ${e.message}", e)
            }
        }

        return client
    }

    /**
     * Login mode intentionally pins the Matrix device id so users can verify one stable relay device.
     * Older cached stores may contain a session restored from an arbitrary token-created device; those
     * stores must be cleared before building the SDK client because the crypto store is device-scoped.
     */
    internal fun prepareLoginStoreForExpectedSession(setting: MatrixSetting, storeDir: File) {
        val sessionFile = File(storeDir, LOGIN_SESSION_FILENAME)
        if (!sessionFile.exists()) {
            if (storeDir.listFiles()?.isNotEmpty() == true) {
                clearLoginStore(storeDir, "missing cached login session")
            }
            return
        }

        val sessionJson = try {
            JSONObject(sessionFile.readText())
        } catch (e: Exception) {
            SLog.w(TAG, "Failed to read cached Matrix login session metadata: ${e.message}")
            clearLoginStore(storeDir, "unreadable cached login session")
            return
        }

        val cachedDeviceId = sessionJson.optString("deviceId", "")
        val cachedHomeserver = sessionJson.optString("homeserverUrl", "")
        val expectedHomeserver = MatrixE2eeSendPolicy.normalizeHomeserverForSession(setting.homeserver)
        if (!MatrixE2eeSendPolicy.shouldReuseLoginSession(cachedDeviceId, cachedHomeserver, expectedHomeserver)) {
            val reason = when {
                cachedDeviceId != MatrixE2eeSendPolicy.LOGIN_DEVICE_ID -> "device_id_mismatch"
                MatrixE2eeSendPolicy.normalizeHomeserverForSession(cachedHomeserver) != expectedHomeserver ->
                    "homeserver_mismatch"
                else -> "unknown"
            }
            SLog.w(TAG, "Cached Matrix login session does not match expected relay device; clearing store. reason=$reason")
            clearLoginStore(storeDir, reason)
        }
    }

    internal fun clearLoginStore(storeDir: File, reason: String) {
        SLog.w(TAG, "Clearing Matrix login crypto store for fresh login: reason=$reason")
        storeDir.deleteRecursively()
        storeDir.mkdirs()
    }

    /**
     * Determines whether an exception indicates crypto store corruption.
     * Common indicators: database corruption, SQLite errors, crypto store deserialization failures,
     * schema version mismatches, or file I/O errors in the store layer.
     */
    internal fun isStoreCorruptionException(e: Exception): Boolean {
        val message = (e.message ?: "") + (e.cause?.message ?: "")
        val messageLower = message.lowercase()
        return messageLower.contains("corrupt") ||
            messageLower.contains("database") ||
            messageLower.contains("sqlite") ||
            messageLower.contains("crypto store") ||
            messageLower.contains("cryptostore") ||
            messageLower.contains("deseriali") ||
            messageLower.contains("schema") ||
            messageLower.contains("migration") ||
            messageLower.contains("open_store") ||
            messageLower.contains("openstore") ||
            messageLower.contains("sled") ||
            messageLower.contains("io error")
    }

    /**
     * Safely close a Client instance, catching any exceptions to prevent
     * cleanup from disrupting the main flow.
     */
    internal fun closeClientSafely(client: Client) {
        try {
            client.close()
            SLog.d(TAG, "Previous client instance closed successfully")
        } catch (e: Exception) {
            SLog.w(TAG, "Error closing client instance (non-fatal): ${e.message}")
        }
    }


    /**
     * Compute user-isolated store directory path.
     * Format: {appFilesDir}/matrix-crypto/{sha256(userId).take(16)}/
     */
    internal fun getStoreDir(context: Context, userId: String): File {
        val hash = MatrixE2eeSendPolicy.sha256Hex(userId).take(16)
        val dir = File(context.filesDir, "matrix-crypto/$hash")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    internal suspend fun forceClearDeviceStore(context: Context, setting: MatrixSetting) {
        val safeSetting = SenderSettingSanitizer.sanitizeMatrixSetting(setting)

        clientMutex.withLock {
            cachedClient?.let { client ->
                SLog.w(TAG, "Force clearing device: closing existing client")
                closeClientSafely(client)
                cachedClient = null
            }
            cachedAccessToken = null
            initialSyncDone = false

            val cacheKey = safeSetting.username.trim()
            if (cacheKey.isNotBlank()) {
                val storeDir = getStoreDir(context, cacheKey)
                SLog.w(TAG, "Force clearing device: deleting store directory $storeDir")
                storeDir.deleteRecursively()
                storeDir.mkdirs()
            }
        }
    }
}

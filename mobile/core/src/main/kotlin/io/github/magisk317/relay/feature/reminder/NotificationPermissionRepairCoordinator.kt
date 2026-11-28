package io.github.magisk317.relay.feature.reminder

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.xposed.permission.PermissionBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class NotificationPermissionRepairResult {
    AlreadyGranted,
    Granted,
    Cooldown,
    NotificationsDisabled,
    Unsupported,
    RootFailed,
    VerificationFailed,
}

interface NotificationPermissionAccess {
    fun hasPostNotifications(context: Context): Boolean
    fun areNotificationsEnabled(context: Context): Boolean
}

interface PermissionRootRunner {
    suspend fun run(commands: List<String>): Boolean
}

interface PermissionRepairClock {
    fun nowMillis(): Long
}

data class NotificationPermissionRepairState(
    val failureCount: Int,
    val nextRetryAtMillis: Long,
)

interface PermissionRepairStateStore {
    suspend fun read(context: Context, key: String): NotificationPermissionRepairState?
    suspend fun write(context: Context, key: String, state: NotificationPermissionRepairState)
    suspend fun clear(context: Context, key: String)
}

private object AndroidNotificationPermissionAccess : NotificationPermissionAccess {
    override fun hasPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    override fun areNotificationsEnabled(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()
}

private object PermissionBridgeRootRunner : PermissionRootRunner {
    override suspend fun run(commands: List<String>): Boolean = withContext(Dispatchers.IO) {
        PermissionBridge.runRoot(commands)
    }
}

private object SystemPermissionRepairClock : PermissionRepairClock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}

private object AppPreferencePermissionRepairStateStore : PermissionRepairStateStore {
    private const val PREFIX = "internal_permission_repair_state_"

    override suspend fun read(context: Context, key: String): NotificationPermissionRepairState? {
        val raw = io.github.magisk317.smscode.runtime.common.prefs.AppPreferencesDataStore
            .getString(context, keyFor(key), "")
        val parts = raw.split(':')
        if (parts.size != 2) return null
        return runCatching {
            NotificationPermissionRepairState(parts[0].toInt(), parts[1].toLong())
        }.getOrNull()
    }

    override suspend fun write(context: Context, key: String, state: NotificationPermissionRepairState) {
        io.github.magisk317.smscode.runtime.common.prefs.AppPreferencesDataStore.setString(
            context = context,
            key = keyFor(key),
            value = "${state.failureCount}:${state.nextRetryAtMillis}",
        )
    }

    override suspend fun clear(context: Context, key: String) {
        io.github.magisk317.smscode.runtime.common.prefs.AppPreferencesDataStore.setString(
            context = context,
            key = keyFor(key),
            value = "",
        )
    }

    private fun keyFor(key: String): String = "$PREFIX${key.replace(Regex("[^A-Za-z0-9_.-]"), "_")}"
}

class NotificationPermissionRepairCoordinator(
    private val permissionAccess: NotificationPermissionAccess = AndroidNotificationPermissionAccess,
    private val commandFactory: (Context, String) -> List<String> = { context, permission ->
        PermissionBridge.commandsFor(context, permission).orEmpty()
    },
    private val rootRunner: PermissionRootRunner = PermissionBridgeRootRunner,
    private val stateStore: PermissionRepairStateStore = AppPreferencePermissionRepairStateStore,
    private val clock: PermissionRepairClock = SystemPermissionRepairClock,
) {
    suspend fun ensureNotificationPermission(
        context: Context,
        forceRetry: Boolean = false,
    ): NotificationPermissionRepairResult {
        val appContext = context.applicationContext ?: context
        val key = stateKey(appContext)
        if (permissionAccess.hasPostNotifications(appContext)) {
            clearStateIfPresent(appContext, key)
            return if (permissionAccess.areNotificationsEnabled(appContext)) {
                NotificationPermissionRepairResult.AlreadyGranted
            } else {
                NotificationPermissionRepairResult.NotificationsDisabled
            }
        }

        val mutex = locks.getOrPut(key) { Mutex() }
        return mutex.withLock {
            if (permissionAccess.hasPostNotifications(appContext)) {
                clearStateIfPresent(appContext, key)
                return@withLock if (permissionAccess.areNotificationsEnabled(appContext)) {
                    NotificationPermissionRepairResult.AlreadyGranted
                } else {
                    NotificationPermissionRepairResult.NotificationsDisabled
                }
            }

            val now = clock.nowMillis()
            val previous = readState(appContext, key)
            if (!forceRetry && previous != null && now < previous.nextRetryAtMillis) {
                return@withLock NotificationPermissionRepairResult.Cooldown
            }

            val commands = commandFactory(appContext, Manifest.permission.POST_NOTIFICATIONS)
            if (commands.isEmpty()) return@withLock NotificationPermissionRepairResult.Unsupported

            val rootSucceeded = runCatching { rootRunner.run(commands) }.getOrDefault(false)
            if (!rootSucceeded) {
                recordFailure(appContext, key, previous, now)
                XLog.w("Notification permission repair root command failed package=%s", appContext.packageName)
                return@withLock NotificationPermissionRepairResult.RootFailed
            }

            if (!permissionAccess.hasPostNotifications(appContext)) {
                recordFailure(appContext, key, previous, now)
                XLog.w("Notification permission repair verification failed package=%s", appContext.packageName)
                return@withLock NotificationPermissionRepairResult.VerificationFailed
            }
            clearStateIfPresent(appContext, key)
            if (!permissionAccess.areNotificationsEnabled(appContext)) {
                return@withLock NotificationPermissionRepairResult.NotificationsDisabled
            }
            NotificationPermissionRepairResult.Granted
        }
    }

    private suspend fun clearStateIfPresent(context: Context, key: String) {
        memoryFailureStates.remove(key)
        if (readState(context, key) != null) {
            runCatching { stateStore.clear(context, key) }
                .onFailure { XLog.w("Notification permission repair state clear failed: %s", it.javaClass.simpleName) }
        }
    }

    private suspend fun readState(context: Context, key: String): NotificationPermissionRepairState? {
        val inMemory = memoryFailureStates[key]
        val persisted = runCatching { stateStore.read(context, key) }
            .onFailure { XLog.w("Notification permission repair state read failed: %s", it.javaClass.simpleName) }
            .getOrNull()
        return listOfNotNull(inMemory, persisted).maxByOrNull { it.nextRetryAtMillis }
    }

    private suspend fun writeState(context: Context, key: String, state: NotificationPermissionRepairState) {
        memoryFailureStates[key] = state
        runCatching { stateStore.write(context, key, state) }
            .onFailure { XLog.w("Notification permission repair state write failed: %s", it.javaClass.simpleName) }
    }

    private suspend fun recordFailure(
        context: Context,
        key: String,
        previous: NotificationPermissionRepairState?,
        now: Long,
    ) {
        val failureCount = (previous?.failureCount ?: 0) + 1
        val delay = BACKOFF_MILLIS[(failureCount - 1).coerceAtMost(BACKOFF_MILLIS.lastIndex)]
        writeState(context, key, NotificationPermissionRepairState(failureCount, now + delay))
    }

    private fun stateKey(context: Context): String =
        "${context.packageName}:$POST_NOTIFICATIONS_KEY"

    private companion object {
        const val POST_NOTIFICATIONS_KEY = Manifest.permission.POST_NOTIFICATIONS
        val BACKOFF_MILLIS = longArrayOf(30_000L, 60_000L, 5 * 60_000L, 30 * 60_000L)
        val locks = ConcurrentHashMap<String, Mutex>()
        val memoryFailureStates = ConcurrentHashMap<String, NotificationPermissionRepairState>()
    }
}

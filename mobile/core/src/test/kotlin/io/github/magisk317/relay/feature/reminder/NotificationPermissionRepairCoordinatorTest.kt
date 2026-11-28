package io.github.magisk317.relay.feature.reminder

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.yield
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class NotificationPermissionRepairCoordinatorTest {
    @Test
    fun alreadyGrantedDoesNotStartRoot() = runBlocking {
        val permissions = FakePermissionAccess(true)
        val root = FakeRootRunner()
        val coordinator = coordinator(permissions, root)
        assertEquals(NotificationPermissionRepairResult.AlreadyGranted, coordinator.ensureNotificationPermission(context()))
        assertEquals(0, root.calls.get())
    }

    @Test
    fun processMemoryBackoffPreventsRepeatedRootWhenDatastoreFails() = runBlocking {
        val permissions = FakePermissionAccess(false)
        val root = FakeRootRunner(ArrayDeque(listOf(false, true)), onSuccess = permissions::grant)
        val coordinator = NotificationPermissionRepairCoordinator(
            permissionAccess = permissions,
            commandFactory = { packageContext, permission -> listOf("pm grant ${packageContext.packageName} $permission") },
            rootRunner = root,
            stateStore = FailingRepairStateStore(),
            clock = FakeClock(20_000L),
        )
        val app = context("datastore.failure.package")

        assertEquals(NotificationPermissionRepairResult.RootFailed, coordinator.ensureNotificationPermission(app))
        assertEquals(NotificationPermissionRepairResult.Cooldown, coordinator.ensureNotificationPermission(app))
        assertEquals(1, root.calls.get())
    }

    @Test
    fun concurrentRequestsForSamePackageShareOneRootCall() = runBlocking {
        val permissions = FakePermissionAccess(false)
        val root = FakeRootRunner(blockUntilReleased = true, onSuccess = permissions::grant)
        val coordinator = coordinator(permissions, root)
        val app = context()
        val first = async { coordinator.ensureNotificationPermission(app) }
        yield()
        val second = async { coordinator.ensureNotificationPermission(app) }
        yield()
        root.release()
        assertEquals(NotificationPermissionRepairResult.Granted, first.await())
        assertEquals(NotificationPermissionRepairResult.AlreadyGranted, second.await())
        assertEquals(1, root.calls.get())
    }

    @Test
    fun successfulGrantMustBeObservedAfterCommand() = runBlocking {
        val permissions = FakePermissionAccess(false)
        val root = FakeRootRunner(onSuccess = permissions::grant)
        val coordinator = coordinator(permissions, root)
        assertEquals(NotificationPermissionRepairResult.Granted, coordinator.ensureNotificationPermission(context()))
        assertEquals(3, permissions.permissionReads)
        assertEquals(1, root.calls.get())
    }

    @Test
    fun failedRootCallUsesCooldownAndManualRetryCanBypassIt() = runBlocking {
        val permissions = FakePermissionAccess(false)
        val root = FakeRootRunner(ArrayDeque(listOf(false, true)), onSuccess = permissions::grant)
        val coordinator = coordinator(permissions, root, FakeClock(1_000L))
        val app = context()
        assertEquals(NotificationPermissionRepairResult.RootFailed, coordinator.ensureNotificationPermission(app))
        assertEquals(NotificationPermissionRepairResult.Cooldown, coordinator.ensureNotificationPermission(app))
        assertEquals(NotificationPermissionRepairResult.Granted, coordinator.ensureNotificationPermission(app, forceRetry = true))
        assertEquals(2, root.calls.get())
    }

    @Test
    fun cooldownIsTrackedPerPackage() = runBlocking {
        val permissions = FakePermissionAccess(false)
        val root = FakeRootRunner(ArrayDeque(listOf(false, true)), onSuccess = permissions::grant)
        val coordinator = coordinator(permissions, root, FakeClock(10_000L))
        assertEquals(NotificationPermissionRepairResult.RootFailed, coordinator.ensureNotificationPermission(context("first.package")))
        assertEquals(NotificationPermissionRepairResult.Granted, coordinator.ensureNotificationPermission(context("second.package")))
        assertEquals(2, root.calls.get())
    }

    @Test
    fun commandTargetsThePostingPackageAndPermission() = runBlocking {
        val permissions = FakePermissionAccess(false)
        val root = FakeRootRunner()
        val coordinator = coordinator(permissions, root)
        coordinator.ensureNotificationPermission(context("posting.package"))
        assertEquals(
            listOf("pm grant posting.package ${Manifest.permission.POST_NOTIFICATIONS}"),
            root.lastCommands,
        )
    }

    private fun coordinator(
        permissions: FakePermissionAccess,
        root: FakeRootRunner,
        clock: FakeClock = FakeClock(0L),
    ) = NotificationPermissionRepairCoordinator(
        permissionAccess = permissions,
        commandFactory = { postingContext, permission ->
            listOf("pm grant ${postingContext.packageName} $permission")
        },
        rootRunner = root,
        stateStore = InMemoryRepairStateStore(),
        clock = clock,
    )

    private fun context(packageName: String = "test.package"): Context = TestContext(packageName)

    private class TestContext(private val testPackageName: String) : ContextWrapper(null) {
        override fun getPackageName(): String = testPackageName
        override fun getApplicationContext(): Context = this
    }

    private class FakePermissionAccess(
        initiallyGranted: Boolean,
        private val becomeGrantedAfterRead: Int? = null,
    ) : NotificationPermissionAccess {
        var permissionReads = 0
            private set
        private var granted = initiallyGranted
        override fun hasPostNotifications(context: Context): Boolean {
            permissionReads += 1
            if (becomeGrantedAfterRead == permissionReads) granted = true
            return granted
        }
        override fun areNotificationsEnabled(context: Context): Boolean = true
        fun grant() { granted = true }
    }

    private class FakeRootRunner(
        private val results: ArrayDeque<Boolean> = ArrayDeque(listOf(true)),
        private val blockUntilReleased: Boolean = false,
        var onSuccess: (() -> Unit)? = null,
    ) : PermissionRootRunner {
        val calls = AtomicInteger()
        var lastCommands: List<String> = emptyList()
            private set
        private val gate = CompletableDeferred<Unit>()
        override suspend fun run(commands: List<String>): Boolean {
            calls.incrementAndGet()
            lastCommands = commands
            if (blockUntilReleased) gate.await()
            val succeeded = results.removeFirstOrNull() ?: true
            if (succeeded) onSuccess?.invoke()
            return succeeded
        }
        fun release() { gate.complete(Unit) }
    }

    private class FakeClock(private val now: Long) : PermissionRepairClock {
        override fun nowMillis(): Long = now
    }

    private class InMemoryRepairStateStore : PermissionRepairStateStore {
        private val states = mutableMapOf<String, NotificationPermissionRepairState>()
        override suspend fun read(context: Context, key: String): NotificationPermissionRepairState? = states[key]
        override suspend fun write(context: Context, key: String, state: NotificationPermissionRepairState) { states[key] = state }
        override suspend fun clear(context: Context, key: String) { states.remove(key) }
    }

    private class FailingRepairStateStore : PermissionRepairStateStore {
        override suspend fun read(context: Context, key: String): NotificationPermissionRepairState? =
            error("simulated datastore read failure")
        override suspend fun write(context: Context, key: String, state: NotificationPermissionRepairState) {
            error("simulated datastore write failure")
        }
        override suspend fun clear(context: Context, key: String) {
            error("simulated datastore clear failure")
        }
    }
}

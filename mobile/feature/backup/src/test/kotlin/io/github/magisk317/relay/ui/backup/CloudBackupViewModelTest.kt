package io.github.magisk317.relay.ui.backup

import android.app.Application
import io.github.magisk317.relay.auth.AuthManager
import io.github.magisk317.relay.auth.GoogleSignInHelper
import io.github.magisk317.xposed.backup.BackupSource
import io.github.magisk317.xposed.backup.CloudBackupMeta
import io.github.magisk317.xposed.backup.CloudBackupProvider
import io.github.magisk317.xposed.backup.CloudBackupSettings
import io.github.magisk317.xposed.backup.webdav.WebDavCloudBackupProvider
import io.github.magisk317.relay.backup.drive.GoogleDriveBackupConfig
import io.github.magisk317.xposed.backup.webdav.WebDavConfig
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

@OptIn(ExperimentalCoroutinesApi::class)
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class CloudBackupViewModelTest {
    private val application = mockk<Application>(relaxed = true)
    private val webDav = FakeWebDavProvider()
    private val drive = mockk<CloudBackupProvider>(relaxed = true)
    private val config = WebDavConfig("https://backup.example.test", "user", "password")

    @BeforeEach
    fun setUp() {
        every { application.applicationContext } returns application
        webDav.reset()
        webDavConfigPresent = true
        every { application.getString(any()) } answers { "resource-${firstArg<Int>()}" }
        startKoin {
            modules(module {
                single<CloudBackupProvider> { drive }
                single<WebDavCloudBackupProvider> { webDav }
                single { mockk<AuthManager>(relaxed = true) }
                single { mockk<GoogleSignInHelper>(relaxed = true) }
            })
        }
    }

    @AfterEach
    fun tearDown() {
        stopKoin()
        Dispatchers.resetMain()
    }

    @Test
    fun `restore success reports success only after the provider finishes`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val vm = CloudBackupViewModel(application, testStores())
        val events = mutableListOf<CloudBackupViewModel.CloudBackupEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
        webDav.restoreHandler = {
            assertTrue(vm.isLoading.value)
            assertTrue(events.isEmpty())
            Result.success(Unit)
        }
        vm.restoreBackup("backup-1")
        advanceUntilIdle()
        assertEquals(listOf(CloudBackupViewModel.CloudBackupEvent.RestoreSuccess), events)
        assertFalse(vm.isLoading.value)
        assertEquals(1, webDav.restoreCalls)
    }

    @Test
    fun `restore failure clears loading and permits a successful retry`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val vm = CloudBackupViewModel(application, testStores())
        val events = mutableListOf<CloudBackupViewModel.CloudBackupEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
        webDav.restoreHandler = { Result.failure(IllegalStateException("Restore failed")) }
        vm.restoreBackup("backup-1")
        advanceUntilIdle()
        assertFalse(vm.isLoading.value)
        assertEquals(1, events.size)
        assertTrue(events.single() is CloudBackupViewModel.CloudBackupEvent.Error)
        webDav.restoreHandler = { Result.success(Unit) }
        vm.restoreBackup("backup-1")
        advanceUntilIdle()
        assertEquals(CloudBackupViewModel.CloudBackupEvent.RestoreSuccess, events.last())
        assertFalse(vm.isLoading.value)
        assertEquals(2, webDav.restoreCalls)
    }

    @Test
    fun `missing configuration prevents restore and reports upload unavailability`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        webDavConfigPresent = false
        val vm = CloudBackupViewModel(application, testStores())
        val events = mutableListOf<CloudBackupViewModel.CloudBackupEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
        vm.restoreBackup("backup-1")
        vm.backupNow()
        vm.loadBackups()
        advanceUntilIdle()
        assertEquals(0, webDav.restoreCalls)
        assertEquals(0, webDav.uploadCalls)
        assertEquals(0, webDav.listCalls)
        assertTrue(events.single() is CloudBackupViewModel.CloudBackupEvent.Error)
        assertTrue(vm.backupListMessage.value != null)
        assertFalse(vm.isLoading.value)
    }

    @Test
    fun `thrown provider exception reports an error and clears loading`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val vm = CloudBackupViewModel(application, testStores())
        val events = mutableListOf<CloudBackupViewModel.CloudBackupEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
        webDav.restoreHandler = { throw IllegalStateException("network offline") }
        vm.restoreBackup("backup-1")
        advanceUntilIdle()
        assertFalse(vm.isLoading.value)
        assertTrue(events.single() is CloudBackupViewModel.CloudBackupEvent.Error)
    }

    @Test
    fun `thrown cancellation propagates without user error and clears loading`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val vm = CloudBackupViewModel(application, testStores())
        val events = mutableListOf<CloudBackupViewModel.CloudBackupEvent>()
        var operation: Job? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
        webDav.restoreHandler = {
            operation = currentCoroutineContext()[Job]
            throw CancellationException("screen left")
        }
        vm.restoreBackup("backup-1")
        advanceUntilIdle()
        assertTrue(operation?.isCancelled == true)
        assertFalse(vm.isLoading.value)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `cancellation returned as failure propagates without a user error`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val vm = CloudBackupViewModel(application, testStores())
        val events = mutableListOf<CloudBackupViewModel.CloudBackupEvent>()
        var operation: Job? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
        webDav.restoreHandler = {
            operation = currentCoroutineContext()[Job]
            Result.failure(CancellationException("download canceled"))
        }
        vm.restoreBackup("backup-1")
        advanceUntilIdle()
        assertTrue(operation?.isCancelled == true)
        assertFalse(vm.isLoading.value)
        assertTrue(events.isEmpty())
    }

    private var webDavConfigPresent = true

    private fun testStores() = CloudBackupViewModelStores(
        settingsReader = { CloudBackupSettings(autoBackupSource = BackupSource.WEBDAV) },
        webDavConfigReader = { if (webDavConfigPresent) config else null },
        webDavConfigWriter = { _, _ -> true },
        webDavConfigRemover = {},
        googleDriveConfigReader = { GoogleDriveBackupConfig() },
        googleDriveConfigWriter = { _, _ -> },
    )

    private class FakeWebDavProvider : WebDavCloudBackupProvider(
        mockk(relaxed = true),
        mockk(relaxed = true),
    ) {
        var restoreCalls = 0
        var uploadCalls = 0
        var listCalls = 0
        var restoreHandler: suspend (String) -> Result<Unit> = { Result.success(Unit) }

        fun reset() {
            restoreCalls = 0
            uploadCalls = 0
            listCalls = 0
            restoreHandler = { Result.success(Unit) }
        }

        override fun isAutoBackupEnabled(): Boolean = true
        override fun updateConfig(config: WebDavConfig) = Unit

        override suspend fun restoreFromBackup(backupId: String): Result<Unit> {
            restoreCalls += 1
            return restoreHandler(backupId)
        }

        override suspend fun uploadBackup(): Result<String> {
            uploadCalls += 1
            return Result.failure(IllegalStateException("upload not configured"))
        }

        override suspend fun listBackups(): Result<List<CloudBackupMeta>> {
            listCalls += 1
            return Result.success(emptyList())
        }

        override suspend fun deleteBackup(backupId: String): Result<Unit> = Result.success(Unit)
    }

}

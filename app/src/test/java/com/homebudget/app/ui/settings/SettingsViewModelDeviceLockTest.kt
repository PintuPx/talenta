package com.homebudget.app.ui.settings

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import com.homebudget.app.data.bugreport.BugReportStore
import com.homebudget.app.ui.TestViewModels
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Collections

/** Device confirmation gates in [SettingsViewModel]: turning the lock off and exporting a backup. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class SettingsViewModelDeviceLockTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private class MemoryStorage : BackupStorage {
        val files = HashMap<String, ByteArray>()
        var writes = 0
        override suspend fun write(target: String, bytes: ByteArray) {
            writes++
            files[target] = bytes
        }
        override suspend fun read(source: String): ByteArray = files[source] ?: throw java.io.IOException("missing")
        override suspend fun delete(target: String) { files.remove(target) }
    }

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val collectScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val storage = MemoryStorage()
    private val received = Collections.synchronizedList(mutableListOf<String>())

    private val messages = UserMessages()
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var viewModel: SettingsViewModel
    private lateinit var bugReports: BugReportStore
    private var crashCleared = 0
    private val crashProvider = object : com.homebudget.app.ui.bugreport.CrashReportProvider {
        override fun pending(): String? = null
        override fun clear() { crashCleared++ }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val images = BillImageStore(context)
        val repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        bugReports = BugReportStore(File(tmp.root, "bug_reports"), clock)
        collectScope.launch(start = CoroutineStart.UNDISPATCHED) {
            messages.messages.collect { received.add(it.text) }
        }
        viewModel = viewModels.track(SettingsViewModel(settings, repos.backup(storage, settings, images), repos.maintenance(images), messages, bugReports, crashProvider,
            BackupJobState(), CoroutineScope(Dispatchers.Unconfined + SupervisorJob()),
        ))
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        collectScope.cancel()
        Dispatchers.resetMain()
    }

    private fun awaitMessages(count: Int) {
        val deadline = System.currentTimeMillis() + 10_000
        while (received.size < count && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("expected $count messages but got ${received.size}", received.size >= count)
    }

    private fun lockSetting() = runBlocking { settings.settings.first().askForDeviceLock }

    private fun turnLock(enabled: Boolean) = runBlocking<Unit> { viewModel.setAskForDeviceLock(enabled).join() }

    @Test
    fun clearAllDataAlsoDeletesSavedBugReports() {
        runBlocking { bugReports.save(com.homebudget.app.domain.bugreport.BugReportDraft(whatHappened = "made up")) }

        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals(0, runBlocking { bugReports.count() })
    }

    @Test
    fun clearAllDataAlsoDeletesSavedCrashReport() {
        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals(1, crashCleared)
    }

    @Test
    fun clearAllDataByNonAdminShowsMessageAndKeepsEverything() {
        val identity = object : com.homebudget.app.data.repository.IdentityProvider {
            override suspend fun current() = com.homebudget.app.data.repository.WriteIdentity(
                "reader", "Reader", com.homebudget.app.domain.family.FamilyRole.REVIEWER, com.homebudget.app.data.settings.AppMode.SHARED,
            )
        }
        val writer = com.homebudget.app.data.repository.VersionedWriter(
            db, clock, identity, com.homebudget.app.data.settings.SharedSpaceProvider,
            com.homebudget.app.data.repository.SnapshotJsonCodec(db),
        )
        val vm = viewModels.track(SettingsViewModel(
            settings,
            TestRepositories(db, clock).backup(storage, settings, BillImageStore(ApplicationProvider.getApplicationContext())),
            com.homebudget.app.data.repository.DataMaintenanceRepository(db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), writer),
            messages, bugReports, crashProvider,
            BackupJobState(), CoroutineScope(Dispatchers.Unconfined + SupervisorJob()),
        ))
        runBlocking { bugReports.save(com.homebudget.app.domain.bugreport.BugReportDraft(whatHappened = "made up")) }
        val accountsBefore = runBlocking { db.accountDao().getAll().size }

        vm.clearAllData()

        awaitMessages(1)
        assertEquals("Only the Family Admin can do this.", received[0])
        assertEquals(0, crashCleared)
        assertEquals(1, runBlocking { bugReports.count() })
        assertEquals(accountsBefore, runBlocking { db.accountDao().getAll().size })
    }

    @Test
    fun lockIsOnByDefault() {
        assertTrue(lockSetting())
    }

    @Test
    fun turningLockOffWithoutConfirmationKeepsItOnAndShowsMessage() {
        turnLock(false)

        assertTrue(lockSetting())
        // The message is delivered asynchronously; wait for it like the other tests do.
        awaitMessages(1)
        assertEquals(1, received.size)
    }

    @Test
    fun turningLockOffAfterConfirmationWorks() {
        viewModel.onDeviceConfirmed()

        turnLock(false)

        assertFalse(lockSetting())
        assertEquals(0, received.size)
    }

    @Test
    fun confirmationForTurningOffIsUsedOnce() {
        viewModel.onDeviceConfirmed()
        turnLock(false)
        turnLock(true)
        assertTrue(lockSetting())

        turnLock(false)

        assertTrue(lockSetting())
    }

    @Test
    fun turningLockOnNeverNeedsConfirmation() {
        viewModel.onDeviceConfirmed()
        turnLock(false)
        assertFalse(lockSetting())

        turnLock(true)

        assertTrue(lockSetting())
    }

    @Test
    fun turningLockOffWhenAlreadyOffNeedsNoConfirmation() {
        viewModel.onDeviceConfirmed()
        turnLock(false)

        turnLock(false)

        assertFalse(lockSetting())
    }

    @Test
    fun exportWithoutConfirmationDoesNotWriteBackup() {
        viewModel.export("file:one")

        awaitMessages(1)
        assertEquals(0, storage.writes)
        assertFalse(viewModel.busy.value)
    }

    @Test
    fun exportAfterConfirmationWritesBackupOnce() {
        viewModel.onDeviceConfirmed()

        viewModel.export("file:one")

        awaitMessages(1)
        assertEquals(1, storage.writes)
        assertTrue(storage.files.containsKey("file:one"))
    }

    @Test
    fun confirmationForExportIsUsedOnce() {
        viewModel.onDeviceConfirmed()
        viewModel.export("file:one")
        awaitMessages(1)

        viewModel.export("file:two")

        awaitMessages(2)
        assertEquals(1, storage.writes)
        assertFalse(storage.files.containsKey("file:two"))
    }

    @Test
    fun clearedConfirmationIsNotUsed() {
        viewModel.onDeviceConfirmed()
        viewModel.clearDeviceConfirmation()

        viewModel.export("file:one")

        awaitMessages(1)
        assertEquals(0, storage.writes)
    }

    @Test
    fun clearedConfirmationDoesNotAllowTurningLockOff() {
        viewModel.onDeviceConfirmed()
        viewModel.clearDeviceConfirmation()

        turnLock(false)

        assertTrue(lockSetting())
    }

    @Test
    fun exportWorksWithoutConfirmationWhenLockIsOff() {
        viewModel.onDeviceConfirmed()
        turnLock(false)
        assertFalse(lockSetting())

        viewModel.export("file:one")

        awaitMessages(1)
        assertEquals(1, storage.writes)
    }
}

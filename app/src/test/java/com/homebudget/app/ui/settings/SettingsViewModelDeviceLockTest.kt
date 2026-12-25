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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowSystemClock
import com.homebudget.app.data.bugreport.BugReportStore
import com.homebudget.app.ui.TestViewModels
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Collections
import java.util.concurrent.ConcurrentLinkedQueue

/** Device confirmation gates in [SettingsViewModel]: turning the lock off, Export, Restore and Clear all data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class SettingsViewModelDeviceLockTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private class MemoryStorage : BackupStorage {
        val files = HashMap<String, ByteArray>()
        var writes = 0
        /** When set, a write waits for it, so a job can be held running while another one is tried. */
        @Volatile var gate: CompletableDeferred<Unit>? = null
        @Volatile var waiting = false
        override suspend fun write(target: String, bytes: ByteArray) {
            gate?.let { waiting = true; it.await() }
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

    /** Holds every block handed to it until [release], so a started job can be kept from running yet. */
    private class HeldDispatcher : CoroutineDispatcher() {
        private val queue = ConcurrentLinkedQueue<Runnable>()
        @Volatile private var holding = true
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            if (holding) queue.add(block) else Dispatchers.IO.dispatch(context, block)
        }
        fun release() {
            holding = false
            while (true) Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, queue.poll() ?: break)
        }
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
        viewModel.onDeviceConfirmed()

        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals(0, runBlocking { bugReports.count() })
    }

    @Test
    fun clearAllDataAlsoDeletesSavedCrashReport() {
        viewModel.onDeviceConfirmed()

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

        vm.onDeviceConfirmed()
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
        awaitUntil("busy to clear") { !viewModel.busy.value }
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
        awaitUntil("busy to clear") { !viewModel.busy.value }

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

    /** Saves a backup, adds one account after it, and opens the restore confirmation for that backup. */
    private fun openRestoreConfirmation(): Int {
        viewModel.onDeviceConfirmed()
        viewModel.export("file:one")
        awaitMessages(1)
        awaitUntil("busy to clear") { !viewModel.busy.value }
        addExtraAccount()
        return accountCount()
    }

    private fun addExtraAccount() = runBlocking<Unit> {
        val account = db.accountDao().getAll().first()
        db.accountDao().insert(account.copy(id = 0, name = "Added later", uid = "added-later"))
    }

    /** Starts an export that stays running until the returned gate is completed. */
    private fun startHeldExport(target: String): CompletableDeferred<Unit> {
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        viewModel.onDeviceConfirmed()
        viewModel.export(target)
        awaitUntil("the export to start writing") { storage.waiting }
        return gate
    }

    private fun finishHeldExport(gate: CompletableDeferred<Unit>) {
        gate.complete(Unit)
        awaitUntil("busy to clear") { !viewModel.busy.value }
    }

    private fun accountCount() = runBlocking { db.accountDao().getAll().size }

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("timed out waiting for $what", condition())
    }

    private fun inspect() {
        viewModel.inspectBackup("file:one")
        awaitUntil("the backup to be read") { viewModel.pendingRestore.value != null && !viewModel.busy.value }
    }

    @Test
    fun restoreWithoutConfirmationChangesNothing() {
        val before = openRestoreConfirmation()
        inspect()

        viewModel.confirmRestore()

        awaitMessages(2)
        assertEquals("Nothing restored: confirm with your fingerprint or phone PIN first", received[1])
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertEquals(before, accountCount())
    }

    @Test
    fun aRefusedRestoreStaysOpenAndGoesThroughAfterAConfirmation() {
        val before = openRestoreConfirmation()
        inspect()
        val pending = viewModel.pendingRestore.value
        viewModel.confirmRestore()
        awaitMessages(2)
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertEquals(pending, viewModel.pendingRestore.value)

        viewModel.onDeviceConfirmed()
        viewModel.confirmRestore()

        awaitMessages(3)
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertTrue(received[2].startsWith("Restored "))
        assertEquals(before - 1, accountCount())
        assertNull(viewModel.pendingRestore.value)
    }

    @Test
    fun aRestoreTriedWhileBusyKeepsTheConfirmationForTheNextTry() {
        val before = openRestoreConfirmation()
        inspect()
        val gate = startHeldExport("file:two")
        viewModel.onDeviceConfirmed()

        viewModel.confirmRestore()

        awaitMessages(2)
        assertEquals(BackupMessages.BUSY, received[1])
        assertTrue(viewModel.hasDeviceConfirmation())
        assertNotNull(viewModel.pendingRestore.value)

        finishHeldExport(gate)
        viewModel.confirmRestore()

        awaitUntil("a restore message") { received.toList().any { it.startsWith("Restored ") } }
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertEquals(before - 1, accountCount())
        assertFalse(viewModel.hasDeviceConfirmation())
    }

    @Test
    fun clearAllDataRefusedAsBusyDropsTheConfirmation() {
        val gate = startHeldExport("file:one")
        val before = accountCount()
        viewModel.onDeviceConfirmed()

        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals(BackupMessages.BUSY, received[0])
        assertFalse(viewModel.hasDeviceConfirmation())
        finishHeldExport(gate)
        assertEquals(before, accountCount())
    }

    @Test
    fun readingABackupRefusedAsBusyDropsTheConfirmation() {
        val gate = startHeldExport("file:one")
        viewModel.onDeviceConfirmed()

        viewModel.inspectBackup("file:one")

        awaitMessages(1)
        assertEquals(BackupMessages.BUSY, received[0])
        assertFalse(viewModel.hasDeviceConfirmation())
        finishHeldExport(gate)
        assertNull(viewModel.pendingRestore.value)
    }

    @Test
    fun aSecondClearAllDataTapLeavesTheFirstOneConfirmed() {
        val held = HeldDispatcher()
        val images = BillImageStore(ApplicationProvider.getApplicationContext())
        val repos = TestRepositories(db, clock)
        val vm = viewModels.track(SettingsViewModel(
            settings, repos.backup(storage, settings, images), repos.maintenance(images), messages, bugReports, crashProvider,
            BackupJobState(), CoroutineScope(held + SupervisorJob()),
        ))
        vm.onDeviceConfirmed()

        vm.clearAllData()
        vm.clearAllData() // the first job has not run yet
        held.release()

        awaitMessages(2)
        awaitUntil("busy to clear") { !vm.busy.value }
        assertEquals(listOf(BackupMessages.BUSY, "All data deleted"), received.toList())
        assertEquals(1, crashCleared)
    }

    /** Lets [seconds] pass on the clock that counts since the phone started. */
    private fun pass(seconds: Long) = ShadowSystemClock.advanceBy(Duration.ofSeconds(seconds))

    @Test
    fun clearAllDataAcceptsAConfirmationJustUnderTwoMinutesOld() {
        viewModel.onDeviceConfirmed()
        pass(119)

        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals("All data deleted", received[0])
    }

    @Test
    fun clearAllDataRefusesAConfirmationOlderThanTwoMinutes() {
        addExtraAccount()
        val before = accountCount()
        viewModel.onDeviceConfirmed()
        pass(121)
        assertFalse(viewModel.hasDeviceConfirmation())

        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals("Nothing deleted: confirm with your fingerprint or phone PIN first", received[0])
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertEquals(before, accountCount())
    }

    @Test
    fun restoreAcceptsAConfirmationJustUnderTwoMinutesOld() {
        val before = openRestoreConfirmation()
        inspect()
        viewModel.onDeviceConfirmed()
        pass(119)

        viewModel.confirmRestore()

        awaitMessages(2)
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertTrue(received[1].startsWith("Restored "))
        assertEquals(before - 1, accountCount())
    }

    @Test
    fun restoreRefusesAConfirmationOlderThanTwoMinutes() {
        val before = openRestoreConfirmation()
        inspect()
        viewModel.onDeviceConfirmed()
        pass(121)

        viewModel.confirmRestore()

        awaitMessages(2)
        assertEquals("Nothing restored: confirm with your fingerprint or phone PIN first", received[1])
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertEquals(before, accountCount())
        assertNotNull(viewModel.pendingRestore.value)
    }

    @Test
    fun exportAcceptsAConfirmationJustUnderTwoMinutesOld() {
        viewModel.onDeviceConfirmed()
        pass(119)

        viewModel.export("file:one")

        awaitMessages(1)
        assertEquals(1, storage.writes)
    }

    @Test
    fun exportRefusesAConfirmationOlderThanTwoMinutes() {
        viewModel.onDeviceConfirmed()
        pass(121)

        viewModel.export("file:one")

        awaitMessages(1)
        assertEquals("Backup not saved: confirm with your fingerprint or phone PIN first", received[0])
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertEquals(0, storage.writes)
    }

    @Test
    fun restoreAfterConfirmationReplacesTheDataAndUsesItOnce() {
        val before = openRestoreConfirmation()
        viewModel.onDeviceConfirmed()
        inspect()

        viewModel.confirmRestore()

        awaitMessages(2)
        assertTrue(received[1].startsWith("Restored "))
        assertEquals(before - 1, accountCount())
        turnLock(false)
        assertTrue(lockSetting())
    }

    @Test
    fun cancellingARestoreDropsTheConfirmation() {
        openRestoreConfirmation()
        viewModel.onDeviceConfirmed()
        inspect()

        viewModel.cancelRestore()

        turnLock(false)
        assertTrue(lockSetting())
    }

    @Test
    fun aBackupThatCannotBeRestoredDropsTheConfirmation() {
        storage.files["file:bad"] = "not a backup".toByteArray()
        viewModel.onDeviceConfirmed()

        viewModel.inspectBackup("file:bad")

        awaitMessages(1)
        turnLock(false)
        assertTrue(lockSetting())
    }

    @Test
    fun restoreWorksWithoutConfirmationWhenLockIsOff() {
        val before = openRestoreConfirmation()
        viewModel.onDeviceConfirmed()
        turnLock(false)
        inspect()

        viewModel.confirmRestore()

        awaitMessages(2)
        assertTrue(received[1].startsWith("Restored "))
        assertEquals(before - 1, accountCount())
    }

    @Test
    fun clearAllDataWithoutConfirmationDeletesNothing() {
        runBlocking { bugReports.save(com.homebudget.app.domain.bugreport.BugReportDraft(whatHappened = "made up")) }
        addExtraAccount()
        val before = accountCount()

        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals("Nothing deleted: confirm with your fingerprint or phone PIN first", received[0])
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertEquals(before, accountCount())
        assertTrue(runBlocking { db.accountDao().getAll().any { it.uid == "added-later" } })
        assertEquals(1, runBlocking { bugReports.count() })
        assertEquals(0, crashCleared)
    }

    @Test
    fun confirmationForClearAllDataIsUsedOnce() {
        viewModel.onDeviceConfirmed()
        viewModel.clearAllData()
        awaitMessages(1)
        assertEquals("All data deleted", received[0])
        awaitUntil("busy to clear") { !viewModel.busy.value }

        viewModel.clearAllData()

        awaitMessages(2)
        assertEquals(1, crashCleared)
    }

    @Test
    fun clearAllDataWorksWithoutConfirmationWhenLockIsOff() {
        viewModel.onDeviceConfirmed()
        turnLock(false)

        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals("All data deleted", received[0])
    }
}

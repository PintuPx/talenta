package com.homebudget.app.ui.settings

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.backup.BackupRepository
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bugreport.BugReportStore
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/** A9.1: busy messages (D4.2), unused export file, size estimate (D4.4), restore message (Q13). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class SettingsViewModelBackupTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    /** A write that waits for [gate], so a job can be held "running" while a second one is tried. */
    private class GatedStorage : BackupStorage {
        val files = ConcurrentHashMap<String, ByteArray>()
        val deleted = CopyOnWriteArrayList<String>()
        @Volatile var gate: CompletableDeferred<Unit>? = null
        val started = CountDownLatch(1)

        override suspend fun write(target: String, bytes: ByteArray) {
            started.countDown()
            gate?.await()
            files[target] = bytes
        }
        override suspend fun read(source: String): ByteArray = files[source] ?: throw java.io.IOException("missing")
        override suspend fun delete(target: String) {
            files.remove(target)
            deleted.add(target)
        }
    }

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val collectScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val storage = GatedStorage()
    private val received = Collections.synchronizedList(mutableListOf<String>())
    private val messages = UserMessages()
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var backup: BackupRepository
    private lateinit var viewModel: SettingsViewModel
    private lateinit var maintenanceRepo: DataMaintenanceRepository
    private val jobState = BackupJobState()
    private val appScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val crashProvider = object : com.homebudget.app.ui.bugreport.CrashReportProvider {
        override fun pending(): String? = null
        override fun clear() {}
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
        collectScope.launch(start = CoroutineStart.UNDISPATCHED) { messages.messages.collect { received.add(it.text) } }
        backup = repos.backup(storage, settings, images)
        maintenanceRepo = repos.maintenance(images)
        viewModel = newViewModel()
        // The lock is turned off so an export needs no device confirmation in these tests.
        viewModel.onDeviceConfirmed()
        runBlocking { viewModel.setAskForDeviceLock(false).join() }
    }

    private fun newViewModel(
        state: BackupJobState = jobState,
        scope: CoroutineScope = appScope,
        backupRepo: BackupRepository = backup,
    ) = viewModels.track(SettingsViewModel(
        settings, backupRepo, maintenanceRepo, messages,
        BugReportStore(File(tmp.root, "bug_reports"), clock), crashProvider, state, scope,
    ))

    /** Holds every block handed to it until [release], so a suspended repository call can be cancelled meanwhile. */
    private class HeldDispatcher : CoroutineDispatcher() {
        private val queue = ConcurrentLinkedQueue<Runnable>()
        @Volatile private var holding = false
        fun hold() { holding = true }
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            if (holding) queue.add(block) else Dispatchers.IO.dispatch(context, block)
        }
        fun release() {
            holding = false
            while (true) Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, queue.poll() ?: break)
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        appScope.cancel()
        db.close()
        dsScope.cancel()
        collectScope.cancel()
        Dispatchers.resetMain()
    }

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("timed out waiting for $what", condition())
    }

    private fun awaitMessages(count: Int) = awaitUntil("$count messages (got ${received.size})") { received.size >= count }

    /** Starts an export that stays running until [GatedStorage.gate] is completed. */
    private fun startHeldExport(target: String): CompletableDeferred<Unit> {
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        viewModel.export(target)
        assertTrue("the export did not start writing", storage.started.await(10, TimeUnit.SECONDS))
        assertTrue(viewModel.busy.value)
        return gate
    }

    @Test
    fun secondExportWhileBusyShowsTheBusyMessageAndDeletesItsUnusedFile() {
        val gate = startHeldExport("file:one")
        storage.files["file:two"] = ByteArray(0) // the empty file the picker created

        viewModel.export("file:two")

        awaitMessages(1)
        assertEquals("A backup job is still running. Try again when it finishes.", received[0])
        awaitUntil("the unused file to be deleted") { "file:two" in storage.deleted }
        assertFalse(storage.files.containsKey("file:two"))
        // The running export is untouched and still finishes.
        gate.complete(Unit)
        awaitMessages(2)
        assertTrue(received[1].startsWith("Backup saved ("))
        awaitUntil("busy to clear") { !viewModel.busy.value }
        assertTrue(storage.files.containsKey("file:one"))
    }

    @Test
    fun restoreStepsWhileBusyShowTheBusyMessageAndKeepTheConfirmation() {
        viewModel.export("file:one")
        awaitMessages(1)
        awaitUntil("busy to clear") { !viewModel.busy.value }
        viewModel.inspectBackup("file:one")
        awaitUntil("the backup to be read") { viewModel.pendingRestore.value != null }
        val gate = startHeldExport("file:two")
        val before = received.size

        viewModel.inspectBackup("file:one")
        viewModel.confirmRestore()

        awaitMessages(before + 2)
        assertEquals(BackupMessages.BUSY, received[before])
        assertEquals(BackupMessages.BUSY, received[before + 1])
        assertNotNull("the restore confirmation must stay open", viewModel.pendingRestore.value)

        gate.complete(Unit)
        awaitUntil("busy to clear") { !viewModel.busy.value }
        viewModel.confirmRestore()
        awaitUntil("a restore message") { received.any { it.startsWith("Restored ") } }
        assertNull(viewModel.pendingRestore.value)
    }

    @Test
    fun anExportRunsOnWhenTheScreenIsRecreated() {
        // A screen recreation (rotation) only drops the composition: the view model and its job are the same.
        val gate = startHeldExport("file:one")
        gate.complete(Unit)
        awaitMessages(1)
        assertTrue(received[0].startsWith("Backup saved ("))
        assertTrue(storage.files.containsKey("file:one"))
    }

    @Test
    fun theDeviceConfirmationSurvivesUntilTheNextExportUsesIt() {
        runBlocking { viewModel.setAskForDeviceLock(true).join() }
        viewModel.onDeviceConfirmed()

        viewModel.export("file:one")

        awaitMessages(1)
        assertTrue(storage.files.containsKey("file:one"))
    }

    @Test
    fun anExportWithoutConfirmationDeletesTheEmptyFileThePickerCreated() {
        runBlocking { viewModel.setAskForDeviceLock(true).join() }
        storage.files["file:one"] = ByteArray(0)

        viewModel.export("file:one")

        awaitMessages(1)
        awaitUntil("the unused file to be deleted") { "file:one" in storage.deleted }
        assertFalse(storage.files.containsKey("file:one"))
    }

    @Test
    fun theEstimateEqualsTheSizeOfTheBackupThatIsWritten() {
        viewModel.estimateExportSize()
        awaitUntil("the estimate") { viewModel.exportEstimate.value != null }
        val estimate = viewModel.exportEstimate.value!!

        viewModel.export("file:one")
        awaitMessages(1)

        assertEquals(storage.files.getValue("file:one").size.toLong(), estimate)
        assertTrue(received[0].startsWith("Backup saved ("))
    }

    @Test
    fun noEstimateIsShownWhenTheSizeCannotBeWorkedOut() {
        val failing = object : CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) =
                throw RejectedExecutionException("test")
        }
        val repo = TestRepositories(db, clock).backup(storage, settings, BillImageStore(ApplicationProvider.getApplicationContext()), failing)

        assertNull(runBlocking { repo.estimateExportSize() })
        assertNull(viewModel.exportEstimate.value)
    }

    @Test
    fun clearingTheEstimateRemovesIt() {
        viewModel.estimateExportSize()
        awaitUntil("the estimate") { viewModel.exportEstimate.value != null }

        viewModel.clearExportEstimate()

        assertNull(viewModel.exportEstimate.value)
    }

    @Test
    fun anExportFinishesAndReportsEvenWhenThePageIsLeftWhileItRuns() {
        val gate = startHeldExport("file:one")

        viewModel.viewModelScope.cancel() // leaving the page clears the view model and its scope
        gate.complete(Unit)

        awaitMessages(1)
        assertTrue(received[0].startsWith("Backup saved ("))
        assertTrue(storage.files.containsKey("file:one"))
        awaitUntil("busy to clear") { !viewModel.busy.value }
    }

    @Test
    fun aRestoreThatIsCancelledShowsNoRestoreFailedMessage() {
        viewModel.export("file:one")
        awaitMessages(1)
        awaitUntil("busy to clear") { !viewModel.busy.value }
        val held = HeldDispatcher()
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val vm = newViewModel(
            state = BackupJobState(), scope = scope,
            backupRepo = TestRepositories(db, clock).backup(storage, settings, BillImageStore(ApplicationProvider.getApplicationContext()), held),
        )
        vm.inspectBackup("file:one")
        awaitUntil("the backup to be read") { vm.pendingRestore.value != null }
        val before = received.size

        held.hold()
        vm.confirmRestore()
        awaitUntil("the restore to start") { vm.busy.value }
        scope.cancel()
        held.release()

        awaitUntil("busy to clear") { !vm.busy.value }
        Thread.sleep(200)
        assertEquals(before, received.size)
        assertFalse(received.any { it.startsWith("Restore failed") })
    }

    @Test
    fun theBusyFlagIsSharedBetweenTwoViewModels() {
        val other = newViewModel() // the second Settings screen: its own view model, the same application state
        val gate = startHeldExport("file:one")
        assertTrue(other.busy.value)
        storage.files["file:two"] = ByteArray(0)

        other.export("file:two")

        awaitMessages(1)
        assertEquals(BackupMessages.BUSY, received[0])
        awaitUntil("the unused file to be deleted") { "file:two" in storage.deleted }
        gate.complete(Unit)
        awaitUntil("busy to clear") { !other.busy.value && !viewModel.busy.value }
    }

    @Test
    fun clearAllDataWhileABackupRunsShowsTheBusyMessageAndDeletesNothing() {
        val gate = startHeldExport("file:one")
        val accountsBefore = runBlocking { db.accountDao().getAll().size }

        viewModel.clearAllData()

        awaitMessages(1)
        assertEquals(BackupMessages.BUSY, received[0])
        assertEquals(accountsBefore, runBlocking { db.accountDao().getAll().size })
        assertFalse(received.contains("All data deleted"))
        gate.complete(Unit)
        awaitUntil("busy to clear") { !viewModel.busy.value }
    }
}

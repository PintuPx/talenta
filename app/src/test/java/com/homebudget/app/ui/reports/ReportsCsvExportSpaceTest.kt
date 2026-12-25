package com.homebudget.app.ui.reports

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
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
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Collections

/** The CSV export writes the space it was started in, or nothing. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ReportsCsvExportSpaceTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val at = LocalDateTime.of(2026, 11, 19, 9, 0)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val collectors = mutableListOf<Job>()
    private val space = FakeSpaceProvider(Space.PRIVATE)
    private val messages = UserMessages()
    private val shown = Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var switchOnCategoryRead = false
    private val written = Collections.synchronizedList(mutableListOf<String>())

    private val storage = object : BackupStorage {
        override suspend fun write(target: String, bytes: ByteArray) {
            written += String(bytes, Charsets.UTF_8)
        }
        override suspend fun read(source: String): ByteArray = ByteArray(0)
        override suspend fun delete(target: String) {}
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .setQueryCallback({ sql, _ -> if (switchOnCategoryRead && sql.contains("FROM categories", ignoreCase = true)) space.switchTo(Space.SHARED) }, Runnable::run)
            .build()
        repos = TestRepositories(db, clock)
        collectors += scope.launch { messages.messages.collect { shown += it.text } }
        runBlocking {
            val category = repos.categories().observeCategories().first().first { it.parentId != null && it.kind == CategoryKind.EXPENSE }.id
            val shared = repos.accounts().save(Account(name = "Test shared cash", type = AccountType.CASH))
            repos.transactions().save(expense(shared, category, "Shared shop"))

            val privateSpace = FakeSpaceProvider(Space.PRIVATE)
            val identity = object : IdentityProvider {
                override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
            }
            val writer = VersionedWriter(db, clock, identity, privateSpace, SnapshotJsonCodec(db))
            val privateAccount = AccountRepository(db, clock, writer, privateSpace, repos.defaultAccounts)
                .save(Account(name = "Test private cash", type = AccountType.CASH))
            TransactionRepository(db, clock, writer, RoomExpenseFamilyRepository(db, clock, writer), privateSpace)
                .save(expense(privateAccount, category, "Hidden shop"))
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        collectors.forEach { it.cancel() }
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun expense(account: Long, category: Long, payee: String) = Transaction(
        type = TransactionType.EXPENSE, amount = 12_00, accountId = account, categoryId = category, occurredAt = at, payee = payee,
    )

    private fun open(handle: SavedStateHandle = SavedStateHandle(), waitUntilLoaded: Boolean = true): ReportsViewModel {
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "e${System.nanoTime()}.preferences_pb") },
        )
        space.mirrorTo(settings)
        // The repositories follow the selected space, as in the app.
        val vm = viewModels.track(ReportsViewModel(
            TransactionRepository(db, clock, repos.writer, repos.expenseFamily, space), repos.accounts(space), repos.categories(space),
            PurchaseRepository(db), repos.paymentMethods(space), settings, storage, messages, repos.expenseFamily, space, handle,
        ))
        if (!waitUntilLoaded) return vm
        collectors += scope.launch { vm.state.collect { } }
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    @Test
    fun anExportStartedInPrivateModeWritesThePrivateSpace() {
        val vm = open()
        vm.startCsvExport()
        vm.exportCsv("content://test/private.csv", allTime = true)

        waitFor { written.size == 1 }
        assertTrue(written.single().contains("Hidden shop"))
        assertFalse(written.single().contains("Shared shop"))
    }

    @Test
    fun anExportStartedInTheSharedSpaceWritesTheSharedSpace() {
        space.switchTo(Space.SHARED)
        val vm = open()
        vm.startCsvExport()
        vm.exportCsv("content://test/shared.csv", allTime = true)

        waitFor { written.size == 1 }
        assertTrue(written.single().contains("Shared shop"))
        assertFalse(written.single().contains("Hidden shop"))
    }

    @Test
    fun nothingIsWrittenWhenPrivateModeChangedWhileTheFileWasChosen() {
        val vm = open()
        vm.startCsvExport()
        space.switchTo(Space.SHARED)
        vm.exportCsv("content://test/changed.csv", allTime = true)

        waitFor { EXPORT_SPACE_CHANGED in shown }
        assertTrue(written.isEmpty())
    }

    @Test
    fun afterTheAppIsRecreatedTheExportUsesTheSpaceItStartedIn() {
        val handle = SavedStateHandle()
        open(handle).startCsvExport()

        open(handle).exportCsv("content://test/recreated.csv", allTime = true)

        waitFor { written.size == 1 }
        assertTrue(written.single().contains("Hidden shop"))
        assertFalse(written.single().contains("Shared shop"))
    }

    @Test
    fun afterTheAppIsRecreatedWithPrivateModeOffNothingIsWritten() {
        val handle = SavedStateHandle()
        open(handle).startCsvExport()
        // A new process always starts with Private mode off.
        space.switchTo(Space.SHARED)

        open(handle).exportCsv("content://test/new-process.csv", allTime = true)

        waitFor { EXPORT_SPACE_CHANGED in shown }
        assertTrue(written.isEmpty())
    }

    @Test
    fun aClosedPickerLeavesNoStartedExportBehind() {
        val handle = SavedStateHandle()
        val vm = open(handle)
        vm.startCsvExport()
        vm.cancelCsvExport()
        assertNull(handle.get<String>("reports_export_space"))

        // A later result without a new start writes nothing.
        vm.exportCsv("content://test/late.csv", allTime = true)
        waitFor { EXPORT_SPACE_CHANGED in shown }
        assertTrue(written.isEmpty())
    }

    @Test
    fun aMissingPickerDropsTheStartedExportAndSaysSo() {
        val handle = SavedStateHandle()
        val vm = open(handle)
        vm.startCsvExport()
        vm.cancelCsvExport(pickerMissing = true)

        assertNull(handle.get<String>("reports_export_space"))
        waitFor { "No app was found to save the file." in shown }
        assertEquals(0, written.size)
    }

    @Test
    fun aPeriodExportBeforeTheReportHasLoadedWritesNothing() {
        val vm = open(waitUntilLoaded = false)
        vm.startCsvExport()
        vm.exportCsv("content://test/early.csv", allTime = false)

        waitFor { EXPORT_PERIOD_NOT_READY in shown }
        assertTrue(written.isEmpty())
    }

    @Test
    fun anAllTimeExportDoesNotNeedThePeriod() {
        val vm = open(waitUntilLoaded = false)
        vm.startCsvExport()
        vm.exportCsv("content://test/all.csv", allTime = true)

        waitFor { written.size == 1 }
        assertTrue(written.single().contains("Hidden shop"))
    }

    @Test
    fun nothingIsWrittenWhenPrivateModeChangesAfterTheDataWasReadAndBeforeTheWrite() {
        val vm = open()
        vm.startCsvExport()
        // The switch happens while the export reads its data, after the first check and before the write.
        switchOnCategoryRead = true
        vm.exportCsv("content://test/mid-read.csv", allTime = true)

        waitFor { EXPORT_SPACE_CHANGED in shown }
        assertTrue(written.isEmpty())
    }
}

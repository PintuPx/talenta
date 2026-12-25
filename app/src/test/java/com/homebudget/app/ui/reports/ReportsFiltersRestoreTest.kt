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
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.family.FamilyReportFilter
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
import java.time.YearMonth
import java.time.ZoneOffset

/** The Reports period, month, drilled group and family share come back from the saved state. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ReportsFiltersRestoreTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val collectors = mutableListOf<Job>()

    private val noStorage = object : BackupStorage {
        override suspend fun write(target: String, bytes: ByteArray) {}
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
            .build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        collectors.forEach { it.cancel() }
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun open(handle: SavedStateHandle, space: SpaceProvider = SharedSpaceProvider): ReportsViewModel {
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "r${System.nanoTime()}.preferences_pb") },
        )
        val vm = viewModels.track(ReportsViewModel(
            repos.transactions(), repos.accounts(), repos.categories(), PurchaseRepository(db), repos.paymentMethods(space), settings,
            noStorage, UserMessages(), repos.expenseFamily, space, handle,
        ))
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
    fun periodMonthDrilledGroupAndFamilyShareComeBack() {
        val handle = SavedStateHandle()
        val mainGroup = runBlocking { repos.categories().observeCategories().first() }.first { it.parentId == null }.id
        val first = open(handle)
        first.setPeriod(ReportPeriod.YEAR)
        first.previous()
        first.setFamilyFilter(FamilyReportFilter.Person("test-person-uid"))
        // Choosing a family share clears the drill, as it always did; drill after it.
        first.drillInto(mainGroup)
        val expectedMonth = YearMonth.now().minusYears(1)

        val second = open(handle)
        val s = second.state.value.selection
        assertEquals(mainGroup, s.drillMainGroupId)
        assertEquals(ReportPeriod.YEAR, s.period)
        assertEquals(expectedMonth, s.month)
        assertEquals(FamilyReportFilter.Person("test-person-uid"), s.familyFilter)
    }

    @Test
    fun theFamilyFilterKindsRoundTrip() {
        listOf(
            FamilyReportFilter.None,
            FamilyReportFilter.Unassigned,
            FamilyReportFilter.Person("p1"),
            FamilyReportFilter.Tag("t1"),
        ).forEach { assertEquals(it, decodeFamilyFilter(it.encode())) }
    }

    @Test
    fun aSelectionFromThePrivateSpaceIsNotRestoredIntoTheSharedSpace() {
        val handle = SavedStateHandle()
        val privateVm = open(handle, FakeSpaceProvider(Space.PRIVATE))
        privateVm.setPeriod(ReportPeriod.YEAR)
        privateVm.setFamilyFilter(FamilyReportFilter.Tag("t1"))

        val shared = open(handle, FakeSpaceProvider(Space.SHARED))
        assertEquals(ReportPeriod.MONTH, shared.state.value.selection.period)
        assertEquals(FamilyReportFilter.None, shared.state.value.selection.familyFilter)
    }

    @Test
    fun anItemPickedInThePrivateSpaceIsNotRestoredIntoTheSharedSpace() {
        val handle = SavedStateHandle()
        open(handle, FakeSpaceProvider(Space.PRIVATE)).selectItem("milk")

        val shared = open(handle, FakeSpaceProvider(Space.SHARED))
        assertNull(shared.state.value.selection.selectedItemKey)
    }

    @Test
    fun anUnreadableSavedSelectionIsIgnored() {
        val handle = SavedStateHandle(mapOf("reports_filters" to "not json"))
        val vm = open(handle)
        assertEquals(ReportPeriod.MONTH, vm.state.value.selection.period)
        assertNull(handle.get<String>("reports_item_selected"))
    }

    @Test
    fun whenTheSpaceChangesWhileOpenFiltersSearchTextPickedItemAndDraftsAreCleared() {
        listOf(Space.PRIVATE to Space.SHARED, Space.SHARED to Space.PRIVATE).forEach { (from, to) ->
            val handle = SavedStateHandle()
            val space = FakeSpaceProvider(from)
            val screen = open(handle, space)
            screen.setPeriod(ReportPeriod.YEAR)
            screen.setFamilyFilter(FamilyReportFilter.Tag("t1"))
            screen.setItemQuery("milk")
            screen.selectItem("milk")

            space.switchTo(to)

            assertEquals("", screen.itemSearchText)
            waitFor {
                val s = screen.state.value.selection
                s.period == ReportPeriod.MONTH && s.familyFilter == FamilyReportFilter.None &&
                    s.selectedItemKey == null && s.itemQuery == ""
            }
            assertNull(handle.get<String>("reports_filters"))
            assertNull(handle.get<String>("reports_item_selected"))
            assertEquals("", handle.get<String>("reports_item_query"))
        }
    }
}

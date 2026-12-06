package com.homebudget.app.ui.reports

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.UserMessages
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

/** The item search box shows what was typed at once; the item list follows after typing settles. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ReportsViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val collectors = mutableListOf<Job>()

    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }
    private val noStorage = object : BackupStorage {
        override suspend fun write(target: String, bytes: ByteArray) {}
        override suspend fun read(source: String): ByteArray = ByteArray(0)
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
        collectors.forEach { it.cancel() }
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun open(handle: SavedStateHandle = SavedStateHandle()): ReportsViewModel {
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "r${System.nanoTime()}.preferences_pb") }
        )
        val vm = ReportsViewModel(
            repos.transactions(), repos.accounts(), repos.categories(), PurchaseRepository(db), settings,
            noStorage, UserMessages(), repos.expenseFamily, SharedSpaceProvider, handle,
        )
        collectors += scope.launch { vm.state.collect { } }
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    /** Two approved bills with made-up items: "Tomato" and "Onion". */
    private fun seedItems() = runBlocking {
        val bills = BillRepository(db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), noOcr, repos.writer, repos.expenseFamily)
        val cash = repos.accounts().observeAccounts().first().first().id
        val cat = repos.categories().observeCategories().first().first { it.kind == CategoryKind.EXPENSE }.id
        val date = LocalDateTime.of(2026, 11, 18, 19, 5)
        val id = bills.createDraft(null, cash)
        bills.approve(
            bills.get(id)!!.copy(merchant = "Test Mart", billDate = date),
            listOf(
                BillItem(position = 0, description = "Tomato", amount = 3_000, categoryId = cat),
                BillItem(position = 1, description = "Onion", amount = 2_000, categoryId = cat),
            ),
        )
    }

    @Test
    fun theItemBoxShowsEveryLetterAtOnce() {
        val vm = open()
        val shown = mutableListOf<String>()
        for (text in listOf("S", "Su", "Sug")) {
            vm.setItemQuery(text)
            shown += vm.itemSearchText
        }
        assertEquals(listOf("S", "Su", "Sug"), shown)
    }

    @Test
    fun theItemListFiltersAfterTheTypingPause() {
        seedItems()
        val vm = open()
        waitFor { vm.state.value.items.size == 2 }

        vm.setItemQuery("tom")
        waitFor { vm.state.value.items.map { it.label } == listOf("Tomato") }
        assertEquals("tom", vm.itemSearchText)

        vm.setItemQuery("")
        waitFor { vm.state.value.items.size == 2 }
        assertEquals("", vm.itemSearchText)
    }

    @Test
    fun theTextSurvivesRecreation() {
        val handle = SavedStateHandle()
        open(handle).setItemQuery("Onion")

        val again = open(handle)
        assertEquals("Onion", again.itemSearchText)
        waitFor { again.state.value.selection.itemQuery == "Onion" }
    }

    @Test
    fun theTextIsCappedAtFiftyCharacters() {
        val vm = open()
        vm.setItemQuery("x".repeat(80))
        assertEquals(50, vm.itemSearchText.length)
    }
}

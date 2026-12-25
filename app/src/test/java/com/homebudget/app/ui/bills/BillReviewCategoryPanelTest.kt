package com.homebudget.app.ui.bills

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
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.time.ZoneOffset

/** Search text and "create category" hand-back for the category panel in [BillReviewViewModel]. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewCategoryPanelTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private var billId = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, repos.writer, repos.expenseFamily)
        runBlocking {
            val accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
            billId = bills.createDraft(null, accountId)
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun open(handle: SavedStateHandle = SavedStateHandle(mapOf("id" to billId))): BillReviewViewModel {
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        val vm = viewModels.track(BillReviewViewModel(
            handle, bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), UserMessages(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allAccounts.isNotEmpty() && s.allCategories.isNotEmpty()) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        return vm
    }

    @Test
    fun queryIsKeptInTheSavedStateAndCapped() {
        val handle = SavedStateHandle(mapOf("id" to billId))
        val vm = open(handle)

        vm.setCategoryQuery("x".repeat(80))

        assertEquals(60, vm.state.value.categoryQuery.length)
        assertEquals("x".repeat(60), handle.get<String>("categoryQuery"))
        vm.setCategoryQuery("")
        assertEquals("", handle.get<String>("categoryQuery"))
    }

    @Test
    fun queryIsRestoredFromTheSavedState() {
        val handle = SavedStateHandle(mapOf("id" to billId, "categoryQuery" to "gro"))
        assertEquals("gro", open(handle).state.value.categoryQuery)
    }

    @Test
    fun aCreatedCategoryGoesToTheLineThatAskedForIt() {
        val vm = open()
        vm.addLine("Item")
        vm.addLine("Other")
        val (first, second) = vm.state.value.lines.map { it.key }
        val group = vm.state.value.selectableCategories.first { it.parentId != null }

        vm.rememberCategoryLine(second)
        vm.onCategoryCreated(group.id)

        assertEquals(null, vm.state.value.lines.first { it.key == first }.categoryId)
        assertEquals(group.id, vm.state.value.lines.first { it.key == second }.categoryId)
    }

    @Test
    fun aCreatedCategoryWithoutAPendingLineIsIgnored() {
        val vm = open()
        vm.addLine("Item")
        val group = vm.state.value.selectableCategories.first { it.parentId != null }

        vm.onCategoryCreated(group.id)

        assertEquals(null, vm.state.value.lines.single().categoryId)
    }
}

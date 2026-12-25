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
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Stock links and pack sizes on the bill review, storage errors and the skipped stock text. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewStockLinkTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private val unpicked = StockLink("item-rice", false)
    private val picked = StockLink("item-oil", true)
    private val none = StockLink(null, false)

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private val messages = UserMessages()
    private val shown = mutableListOf<UserMessage>()
    private var billId = 0L
    private var accountId = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, repos.writer, repos.expenseFamily)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
            billId = bills.createDraft(null, accountId)
            db.stockDao().insertItem(
                InventoryItemEntity(uid = "item-rice", name = "Rice", nameKey = "rice", unit = StockUnit.KG, createdAt = 1, updatedAt = 1),
            )
            db.stockDao().insertItem(
                InventoryItemEntity(uid = "item-oil", name = "Oil", nameKey = "oil", unit = StockUnit.L, createdAt = 1, updatedAt = 1),
            )
        }
        listenerScope.launch { messages.messages.collect { shown += it } }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        listenerScope.cancel()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    private fun handle() = SavedStateHandle(mapOf("id" to billId))

    private fun open(handle: SavedStateHandle = handle()): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            handle, bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        assertTrue(waitFor { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } })
        return vm
    }

    private fun waitFor(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun groups() = runBlocking {
        db.categoryDao().getAll().filter { it.kind == CategoryKind.EXPENSE && it.parentId != null }.map { it.id }
    }

    /** A stored draft: "Rice" with a matched link and a pack size, "Oil" with a picked one. */
    private fun storeLinkedDraft(group: Long?) = runBlocking {
        bills.saveDraft(
            bills.get(billId)!!,
            listOf(
                BillItem(
                    position = 0, description = "Rice", amount = 1_000, categoryId = group,
                    link = unpicked, packMilli = 500_000, packUnit = "G",
                ),
                BillItem(position = 1, description = "Oil", amount = 2_000, categoryId = group, link = picked),
            ),
        )
    }

    private fun storedItems() = runBlocking { bills.items(billId) }
    private fun BillReviewViewModel.links() = state.value.lines.map { it.link }

    private fun saveAndWait(vm: BillReviewViewModel) = runBlocking {
        vm.saveDraft()
        withTimeout(10_000) { vm.done.first() }
    }

    private fun approveAndWait(vm: BillReviewViewModel) = runBlocking {
        vm.approve()
        withTimeout(10_000) { vm.done.first() }
    }

    @Test
    fun aDraftSavedWithoutTheStockFieldsLoadsAndIsNotChanged() {
        val h = handle()
        h["billReviewDraft"] =
            """{"merchant":"Made-up Mart","lines":[{"key":1,"description":"Rice","amountText":"10"}],"privateSpace":false}"""
        val s = open(h).state.value
        val line = s.lines.single()
        assertEquals("Made-up Mart", s.merchant)
        assertEquals(none, line.link)
        assertNull(line.packMilli)
        assertNull(line.packUnit)
        assertFalse(s.dirty)
        assertFalse(s.userEdited)
    }

    @Test
    fun linkAndPackSurviveTheDraftProcessDeathAndApprove() {
        storeLinkedDraft(groups().first())
        val h = handle()
        open(h).setMerchant("Made-up Mart")

        val back = open(h)
        assertEquals(listOf(unpicked, picked), back.links())
        assertEquals(500_000L, back.state.value.lines.first().packMilli)
        assertEquals("G", back.state.value.lines.first().packUnit)
        saveAndWait(back)
        assertEquals(listOf(unpicked, picked), storedItems().map { it.link })
        assertEquals(500_000L, storedItems().first().packMilli)

        // A picked link is kept by Approve whatever matching does.
        approveAndWait(open())
        assertEquals(picked, storedItems()[1].link)
        assertEquals(500_000L, storedItems()[0].packMilli)
        assertEquals("G", storedItems()[0].packUnit)
    }

    @Test
    fun renamingClearsAnUnpickedLinkAndKeepsAPickedOne() {
        storeLinkedDraft(groups().first())
        val vm = open()
        val (rice, oil) = vm.state.value.lines.map { it.key }

        vm.setDescription(rice, "Rice ")
        vm.setAmount(rice, "12")
        assertEquals(listOf(unpicked, picked), vm.links())

        vm.setDescription(rice, "Sugar")
        vm.setDescription(oil, "Ghee")
        assertEquals(listOf(none, picked), vm.links())
        assertEquals(500_000L, vm.state.value.lines.first().packMilli)

        saveAndWait(vm)
        assertEquals(listOf(none, picked), storedItems().map { it.link })
    }

    @Test
    fun aGroupChangeClearsAnUnpickedLinkAndKeepsAPickedOne() {
        val (a, b) = groups().take(2)
        storeLinkedDraft(a)
        val vm = open()
        val (rice, oil) = vm.state.value.lines.map { it.key }

        vm.setCategory(rice, a)
        assertEquals(unpicked, vm.links().first())
        vm.setCategory(rice, b)
        vm.setCategory(oil, b)
        assertEquals(listOf(none, picked), vm.links())
    }

    @Test
    fun fillingBlankGroupsClearsAnUnpickedLink() {
        storeLinkedDraft(null)
        val vm = open()
        vm.applyToUnassigned(groups().first())
        assertEquals(listOf(none, picked), vm.links())
    }

    @Test
    fun changingALearnedGroupOnlyThisTimeClearsAnUnpickedLink() {
        val (a, b) = groups().take(2)
        storeLinkedDraft(a)
        runBlocking { bills.rememberCategory("Rice", a) }
        val vm = open()

        vm.setCategory(vm.state.value.lines.first().key, b)
        assertNotNull(vm.state.value.pendingCategoryChange)
        assertEquals(unpicked, vm.links().first())
        vm.resolveCategoryChange(always = false)

        assertEquals(listOf(none, picked), vm.links())
    }

    @Test
    fun anAddedLineHasNoLink() {
        val vm = open()
        vm.addLine("Rice")
        assertEquals(listOf(none), vm.links())
    }

    private fun failBillWrites() = db.openHelper.writableDatabase.execSQL(
        "CREATE TRIGGER forced BEFORE UPDATE ON bills BEGIN SELECT RAISE(ABORT, 'forced'); END",
    )

    private fun assertReviewKept(vm: BillReviewViewModel) {
        assertTrue(waitFor { shown.any { it.text == BILL_STORAGE_ERROR } && !vm.state.value.saving })
        assertEquals("Made-up Mart", vm.state.value.merchant)
        assertEquals(listOf("Rice", "Oil"), vm.state.value.lines.map { it.description })
        assertTrue(vm.state.value.dirty)
    }

    @Test
    fun aStorageErrorOnSaveDraftKeepsTheReview() {
        storeLinkedDraft(groups().first())
        val vm = open()
        vm.setMerchant("Made-up Mart")
        failBillWrites()

        vm.saveDraft()

        assertReviewKept(vm)
    }

    @Test
    fun aStorageErrorOnApproveAndUpdateExpensesKeepsTheReview() {
        storeLinkedDraft(groups().first())
        val vm = open()
        vm.setMerchant("Made-up Mart")
        failBillWrites()
        vm.approve()
        assertReviewKept(vm)
        assertEquals(0, runBlocking { bills.transactionCount(billId) })

        db.openHelper.writableDatabase.execSQL("DROP TRIGGER forced")
        approveAndWait(vm)

        val again = open()
        again.setMerchant("Made-up Mart")
        shown.clear()
        failBillWrites()
        again.approve()
        assertReviewKept(again)
    }

    @Test
    fun theApproveTextCountsTheExpenses() {
        val (a, b) = groups().take(2)
        runBlocking {
            bills.saveDraft(
                bills.get(billId)!!,
                listOf(
                    BillItem(position = 0, description = "Rice", amount = 1_000, categoryId = a),
                    BillItem(position = 1, description = "Oil", amount = 2_000, categoryId = b),
                ),
            )
        }
        approveAndWait(open())
        assertTrue(waitFor { shown.any { it.text == "Added 2 expenses from the bill" } })

        val again = open()
        again.removeLine(again.state.value.lines.last().key)
        approveAndWait(again)
        assertTrue(waitFor { shown.any { it.text == "Bill updated: 1 expense" } })
    }

    private fun postedMilk(group: Long, date: LocalDateTime): Long = runBlocking {
        val id = bills.createDraft(null, accountId)
        bills.approve(
            bills.get(id)!!.copy(billDate = date),
            listOf(BillItem(position = 0, description = "Milk", amount = 1_000, categoryId = group, link = picked)),
        )
        id
    }

    /** [redated] bills whose expense got another date and one bill in a closed month, then Change past entries. */
    private fun pastChangeMessage(redated: Int): String {
        val (a, b) = groups().take(2)
        val redatedIds = List(redated) { postedMilk(a, LocalDateTime.of(2026, 11, 18, 19, 5)) }
        postedMilk(a, LocalDateTime.of(2026, 10, 10, 19, 5))
        runBlocking {
            redatedIds.forEach { id ->
                db.transactionDao().getForBill(id).forEach {
                    db.transactionDao().update(it.copy(occurredAt = FloatingTime.toStored(LocalDateTime.of(2026, 11, 19, 8, 0))))
                }
            }
            repos.monthLocks.close(YearMonth.of(2026, 10))
        }
        val vm = open()
        vm.addLine("Milk")
        val key = vm.state.value.lines.last().key
        vm.setCategory(key, a)
        vm.setAmount(key, "5")
        vm.setCategory(key, b)
        vm.resolveCategoryChange(always = true)
        assertTrue(waitFor { vm.state.value.pendingPastCategoryChange != null })
        shown.clear()
        vm.resolvePastCategoryChange()
        assertTrue(waitFor { shown.isNotEmpty() })
        return shown.last().text
    }

    @Test
    fun oneEntryLeftOutForStockIsSaidAfterTheClosedMonths() {
        assertEquals(
            "0 changed, 1 skipped because their months are closed. Reopen the months and try again." +
                " 1 left as it was because its stock dates would change. Edit the bill to change it.",
            pastChangeMessage(redated = 1),
        )
    }

    @Test
    fun severalEntriesLeftOutForStockAreCounted() {
        assertEquals(
            "0 changed, 1 skipped because their months are closed. Reopen the months and try again." +
                " 2 left as they were because their stock dates would change. Edit the bill to change them.",
            pastChangeMessage(redated = 2),
        )
    }
}

package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.ui.common.ItemSheetResult
import com.homebudget.app.ui.common.ItemSheetState
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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

/** `5*30` on item lines and in the Amount box, and the quantity kept on lines. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionQuantityTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var accountId = 0L
    private var veg = 0L

    private val messages = UserMessages()
    private val store = DiscardedEntryStore()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            val main = repos.categories().save(Category(name = "Stuff", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
            veg = repos.categories().save(Category(name = "Vegetables", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699, parentId = main))
            repos.categories().save(Category(name = "Pay", kind = CategoryKind.INCOME, iconKey = "home", colorArgb = 0xFF336699))
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun handle(id: Long = 0) = SavedStateHandle(
        mapOf("id" to id, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to 0L, "repeat" to false, "restoreToken" to 0L),
    )

    private fun open(handle: SavedStateHandle = handle()): EditTransactionViewModel {
        val vm = viewModels.track(EditTransactionViewModel(
            handle, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, messages, repos.monthLocks, repos.expenseFamily, repos.bills(), store,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allAccounts.isNotEmpty() && s.allCategories.size >= 3) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        return vm
    }

    private fun stored() = runBlocking { repos.transactions().observeAll().first() }.sortedBy { it.id }

    private fun saveAndWait(vm: EditTransactionViewModel) = runBlocking {
        vm.save()
        withTimeout(10_000) { vm.done.first() }
    }

    /** A form with the total and one line (group set) whose amount is [amount]; not committed. */
    private fun oneLine(total: String, amount: String): Pair<EditTransactionViewModel, String> {
        val vm = open()
        vm.setAmount(total)
        vm.addItems()
        val uid = vm.state.value.lines[0].uid
        vm.setLineItem(uid, "Rice")
        vm.setLineCategory(uid, veg)
        vm.setLineAmount(uid, amount)
        return vm to uid
    }

    private fun EditTransactionViewModel.line(uid: String) = state.value.lines.first { it.uid == uid }

    // q x r on a line

    @Test
    fun fiveTimesThirtyOnALineSetsAmountAndQuantity() {
        val (vm, uid) = oneLine("150", "5*30")
        vm.commitLineAmount(uid)

        val line = vm.line(uid)
        assertEquals("150", line.amountText)
        assertEquals(5_000L, line.quantityMilli)
        assertEquals("5*30", line.typedText)
        assertNull(line.unit)
    }

    @Test
    fun twoPointOneTimesNinetyOnALineSetsAmountAndQuantity() {
        val (vm, uid) = oneLine("189", "2.1*90")
        vm.commitLineAmount(uid)

        assertEquals("189", vm.line(uid).amountText)
        assertEquals(2_100L, vm.line(uid).quantityMilli)
    }

    @Test
    fun aPlainSumKeepsTheLinesQuantityAndUnit() {
        val (vm, uid) = oneLine("150", "5*30")
        vm.commitLineAmount(uid)
        vm.applyItemSheet(uid, ItemSheetResult("150", 5_000, "KG"))

        vm.setLineAmount(uid, "100+50")
        vm.commitLineAmount(uid)

        val line = vm.line(uid)
        assertEquals("150", line.amountText)
        assertEquals(5_000L, line.quantityMilli)
        assertEquals("KG", line.unit)
        assertNull(line.typedText)
    }

    @Test
    fun aQuantityTheUnitDoesNotAllowShowsTheProblemAndBlocksSave() {
        val (vm, uid) = oneLine("189", "")
        vm.applyItemSheet(uid, ItemSheetResult("100", 1_000, "PCS"))
        vm.setLineAmount(uid, "2.1*90")
        vm.commitLineAmount(uid)

        assertEquals("pcs", vm.line(uid).unit?.lowercase())
        assertTrue(vm.state.value.lineErrors.getValue(uid).contains("pcs needs a whole number"))

        vm.save()
        assertTrue(vm.state.value.lineErrors.getValue(uid).contains("pcs needs a whole number"))
        assertTrue(stored().isEmpty())
    }

    @Test
    fun theTypedTextComesBackWhenTheFieldIsEnteredAgain() {
        val (vm, uid) = oneLine("150", "5*30")
        vm.commitLineAmount(uid)
        assertEquals("150", vm.line(uid).amountText)

        vm.onLineAmountFocus(uid)
        assertEquals("5*30", vm.line(uid).amountText)
        // Leaving it again gives the same result.
        vm.commitLineAmount(uid)
        assertEquals("150", vm.line(uid).amountText)
        assertEquals(5_000L, vm.line(uid).quantityMilli)
    }

    @Test
    fun typingSomethingNewDropsTheKeptTypedText() {
        val (vm, uid) = oneLine("150", "5*30")
        vm.commitLineAmount(uid)
        vm.setLineAmount(uid, "160")
        assertNull(vm.line(uid).typedText)
        vm.onLineAmountFocus(uid)
        assertEquals("160", vm.line(uid).amountText)
    }

    @Test
    fun theTypedTextSurvivesTheDraftRoundTrip() {
        val (vm, uid) = oneLine("150", "5*30")
        vm.commitLineAmount(uid)

        val decoded = decodeEditFormDraft(vm.state.value.toDraft().encode())!!
        val restored = vm.state.value.copy(lines = emptyList()).withDraft(decoded)
        assertEquals("5*30", restored.lines[0].typedText)
        assertEquals(5_000L, restored.lines[0].quantityMilli)
        assertEquals("150", restored.lines[0].amountText)
    }

    @Test
    fun anOlderDraftWithoutTypedTextStillDecodes() {
        val old = """{"lines":[{"uid":"a","amountText":"150","quantityMilli":5000}]}"""
        val line = decodeEditFormDraft(old)!!.lines.single()
        assertNull(line.typedText)
        assertEquals(5_000L, line.quantityMilli)
    }

    @Test
    fun savingKeepsTheQuantityOfALineTypedAsAProduct() {
        val (vm, uid) = oneLine("150", "5*30")
        // Not committed first: Save commits what was typed.
        saveAndWait(vm)

        val line = stored().single().lines.single()
        assertEquals(15_000L, line.amount)
        assertEquals(5_000L, line.quantityMilli)
        assertNull(line.unit)
    }

    // Reopening

    private fun saveOriginal(amount: Long, quantityMilli: Long?, unit: String? = null): Long = runBlocking {
        repos.transactions().save(
            Transaction(
                type = TransactionType.EXPENSE, amount = amount, accountId = accountId, categoryId = null,
                occurredAt = LocalDateTime.of(2026, 11, 1, 9, 30),
                lines = listOf(ExpenseLine(item = "Rice", categoryId = veg, amount = amount, quantityMilli = quantityMilli, unit = unit)),
            ),
        )
    }

    @Test
    fun reopeningShowsTheSplitOnlyWhenTheAmountIsExactlyQuantityTimesRate() {
        val exact = open(handle(saveOriginal(15_000, 5_000, "PCS")))
        assertEquals("5×30", exact.state.value.lines.single().amountText)

        val discounted = open(handle(saveOriginal(14_999, 5_000, "PCS")))
        assertEquals("149.99", discounted.state.value.lines.single().amountText)

        val noQuantity = open(handle(saveOriginal(15_000, null)))
        assertEquals("150", noQuantity.state.value.lines.single().amountText)
    }

    @Test
    fun leavingAReopenedSplitUntouchedChangesNothing() {
        val vm = open(handle(saveOriginal(15_000, 5_000, "PCS")))
        val uid = vm.state.value.lines.single().uid
        val before = vm.state.value.toDraft()

        vm.onLineAmountFocus(uid)
        vm.commitLineAmount(uid)

        assertTrue(before.sameFormAs(vm.state.value.toDraft()))
        assertEquals("5×30", vm.line(uid).amountText)
    }

    // 5*30 in the Amount box

    @Test
    fun fiveTimesThirtyInTheAmountBoxMakesOneLineWithTheTypedGroup() {
        val vm = open()
        vm.setCategory(veg)
        vm.setAmount("5*30")
        vm.commitAmount()

        val s = vm.state.value
        assertTrue(s.showLines)
        assertNull(s.categoryId)
        assertEquals("150", s.amountText)
        val line = s.lines.single()
        assertEquals("", line.item)
        assertEquals("150", line.amountText)
        assertEquals(5_000L, line.quantityMilli)
        assertEquals("5*30", line.typedText)
        assertEquals(veg, line.categoryId)
        assertEquals(line.uid, s.pendingFocusUid)
    }

    @Test
    fun twoPointOneTimesNinetyInTheAmountBoxMakesOneLine() {
        val vm = open()
        vm.setAmount("2.1*90")
        vm.commitAmount()

        val line = vm.state.value.lines.single()
        assertEquals("189", line.amountText)
        assertEquals(2_100L, line.quantityMilli)
        assertNull(line.categoryId)
    }

    @Test
    fun aLongerSumInTheAmountBoxStaysAPlainAmount() {
        val vm = open()
        vm.setAmount("5*30+20")
        vm.commitAmount()

        assertTrue(vm.state.value.lines.isEmpty())
        assertEquals("170", vm.state.value.amountText)
    }

    @Test
    fun aPlainNumberInTheAmountBoxStaysAPlainAmount() {
        val vm = open()
        vm.setAmount("150")
        vm.commitAmount()
        assertTrue(vm.state.value.lines.isEmpty())
    }

    @Test
    fun theAmountBoxProductWorksOnlyOnAnExpenseWithoutLines() {
        // Income
        val income = open()
        income.setType(TransactionType.INCOME)
        income.setAmount("5*30")
        income.commitAmount()
        assertTrue(income.state.value.lines.isEmpty())
        assertEquals("150", income.state.value.amountText)

        // Refund
        val refund = open()
        refund.setRefund(true)
        refund.setAmount("5*30")
        refund.commitAmount()
        assertTrue(refund.state.value.lines.isEmpty())

        // Repeat
        val repeat = open()
        repeat.setRepeat(RepeatOption.MONTHLY)
        repeat.setAmount("5*30")
        repeat.commitAmount()
        assertTrue(repeat.state.value.lines.isEmpty())

        // Transfer
        val transfer = open()
        transfer.setType(TransactionType.TRANSFER)
        transfer.setAmount("5*30")
        transfer.commitAmount()
        assertTrue(transfer.state.value.lines.isEmpty())

        // An expense that already has lines keeps a plain total
        val (withLines, _) = oneLine("150", "150")
        withLines.setAmount("2*75")
        withLines.commitAmount()
        assertEquals(1, withLines.state.value.lines.size)
        assertEquals("150", withLines.state.value.amountText)
    }

    @Test
    fun anExpenseFromABillDoesNotTurnIntoALine() {
        val billExpense = EditFormState(loading = false, billId = 7, amountText = "5*30", fractionDigits = 2)
        val committed = billExpense.commitAmountToLine()
        assertFalse(committed.showLines)
        assertTrue(committed.lines.isEmpty())
        assertEquals("150", committed.amountText)
    }

    @Test
    fun savingAnAmountBoxProductStoresOneLineWithItsQuantity() {
        val vm = open()
        vm.setCategory(veg)
        vm.setAmount("5*30")
        vm.commitAmount()
        vm.setLineItem(vm.state.value.lines[0].uid, "Eggs")
        saveAndWait(vm)

        val saved = stored().single()
        assertEquals(15_000L, saved.amount)
        assertNull(saved.categoryId)
        val line = saved.lines.single()
        assertEquals("Eggs", line.item)
        assertEquals(5_000L, line.quantityMilli)
        assertEquals(veg, line.categoryId)
    }

    @Test
    fun theSheetResultReplacesTheLinesAmountQuantityAndUnit() {
        val (vm, uid) = oneLine("150", "5*30")
        vm.commitLineAmount(uid)

        vm.applyItemSheet(uid, ItemSheetResult("82.5", 2_500, "KG"))

        val line = vm.line(uid)
        assertEquals("82.5", line.amountText)
        assertEquals(2_500L, line.quantityMilli)
        assertEquals("KG", line.unit)
        assertNull(line.typedText)
    }

    // A quantity with more decimals than the currency

    @Test
    fun aThreeDecimalQuantityLineReopensAndSavesUnchanged() {
        val (vm, _) = oneLine("50", "0.125*400")
        saveAndWait(vm)
        val saved = stored().single()

        val again = open(handle(id = saved.id))
        val line = again.state.value.lines.single()
        assertEquals("0.125×400", line.amountText)
        assertEquals(5_000L, again.state.value.lineAmount(line))
        assertTrue(again.state.value.lineProblems().isEmpty())
        val sheet = ItemSheetState.forLine(line.amountText, line.quantityMilli, line.unit, again.state.value.fractionDigits)
        assertNull(sheet.amountError)
        assertEquals("400", sheet.rateText)
        assertTrue(sheet.canApply)

        saveAndWait(again)
        val after = stored().single().lines.single()
        assertEquals(5_000L, after.amount)
        assertEquals(125L, after.quantityMilli)
    }

    @Test
    fun aThreeDecimalQuantityIsReadButMoneyKeepsTheCurrencysDecimals() {
        assertEquals(5_000L, (LineQuantity.evaluate("0.125*400", 2) as ExpressionResult.Valid).minor)
        assertEquals(ExpressionResult.TooManyDecimals, LineQuantity.evaluate("12.345", 2))
        assertEquals(ExpressionResult.TooManyDecimals, LineQuantity.evaluate("2*4.005", 2))
        assertEquals(ExpressionResult.TooManyDecimals, LineQuantity.evaluate("0.125*400+1", 2))
        val sheet = ItemSheetState(fractionDigits = 2).withAmount("0.125*400")
        assertTrue(sheet.canApply)
        assertEquals("50", sheet.commitAmount().amountText)
    }

    @Test
    fun aThreeDecimalQuantityBeingTypedIsUnfinishedAndAHugeProductIsTooLarge() {
        assertEquals(ExpressionResult.Unfinished, LineQuantity.evaluate("1.255*", 2))
        assertEquals(ExpressionResult.Unfinished, LineQuantity.evaluate("1.255 ×", 2))
        assertEquals(ExpressionResult.TooLarge, LineQuantity.evaluate("1.255*900000000000", 2))
    }
}

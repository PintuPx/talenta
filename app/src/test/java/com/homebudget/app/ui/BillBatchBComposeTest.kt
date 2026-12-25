package com.homebudget.app.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Bill
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.bills.BillReviewScreen
import com.homebudget.app.ui.bills.BillReviewViewModel
import com.homebudget.app.ui.bills.BillsScreen
import com.homebudget.app.ui.bills.BillsViewModel
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.edit.BILL_FIELDS_FROM_BILL
import com.homebudget.app.ui.edit.BILL_MISMATCH
import com.homebudget.app.ui.edit.BillCardLine
import com.homebudget.app.ui.edit.BillCardState
import com.homebudget.app.ui.edit.DiscardedEntryStore
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditTransactionForm
import com.homebudget.app.ui.edit.EditTransactionScreen
import com.homebudget.app.ui.edit.EditTransactionViewModel
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/** Shared setup: a posted bill (scanned or manual) with two groups, and the view models around it. */
abstract class BillBatchBBase : RestoreComposeBase() {
    protected var accountId = 0L
    protected var groceries = 0L
    protected var stationery = 0L

    protected val bills: BillRepository by lazy { repos.bills() }
    protected val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "b${System.nanoTime()}.preferences_pb") })
    }

    protected fun seed() = runBlocking {
        accountId = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
        groceries = repos.categories().save(Category(name = "Groceries", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
        stationery = repos.categories().save(Category(name = "Stationery", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
    }

    protected fun postedBill(scanned: Boolean, receipt: String? = null, keepUntil: LocalDateTime? = null, merchant: String = "Fake Mart"): Long = runBlocking {
        val id = bills.createDraft(if (scanned) "fake.jpg" else null, accountId)
        bills.approve(
            Bill(
                id = id, merchant = merchant, billDate = LocalDateTime.of(2026, 11, 20, 10, 0), total = 1_000, accountId = accountId,
                receiptNumber = receipt, keepUntil = keepUntil,
            ),
            listOf(
                BillItem(position = 0, description = "Rice", amount = 600, categoryId = groceries),
                BillItem(position = 1, description = "Pens", amount = 400, categoryId = stationery),
            ),
        )
        id
    }

    protected fun reviewVm(id: Long) = viewModels.track(BillReviewViewModel(
        SavedStateHandle(mapOf("id" to id)), bills, repos.accounts(), repos.categories(), settings,
        BillImageStore(ApplicationProvider.getApplicationContext<Context>()), UserMessages(),
        methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
    ))
}

/** Bill review: Receipt no. field, Keep for warranty switch, lock label, Stop keeping, and state after recreation. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class BillReviewKeepComposeTest : BillBatchBBase() {

    @Test
    fun theReceiptFieldIsLabelledAndKeepsWhatIsTyped() {
        seed()
        val id = postedBill(scanned = true)
        compose.setContent { AppTheme { BillReviewScreen(onDone = {}, onManageCategories = {}, vm = reviewVm(id)) } }
        waitForText("Receipt no. (optional)")
        compose.onNodeWithTag("billReceiptNumber").performTextInput("A-2291")
        compose.onNodeWithText("A-2291").assertIsDisplayed()
        compose.onNodeWithText("Keep for warranty").assertIsDisplayed()
    }

    @Test
    fun aReceiptNumberOf31CharactersShowsAFriendlyError() {
        seed()
        val id = postedBill(scanned = true)
        compose.setContent { AppTheme { BillReviewScreen(onDone = {}, onManageCategories = {}, vm = reviewVm(id)) } }
        waitForText("Receipt no. (optional)")
        compose.onNodeWithTag("billReceiptNumber").performTextInput("x".repeat(31))
        compose.onNodeWithText("A receipt number has at most 30 characters").assertIsDisplayed()
    }

    @Test
    fun theKeepSwitchShowsTheLockLabelAndStopKeepingAsksFirst() {
        seed()
        val id = postedBill(scanned = true, keepUntil = LocalDateTime.of(2031, 3, 12, 0, 0))
        val vm = reviewVm(id)
        compose.setContent { AppTheme { BillReviewScreen(onDone = {}, onManageCategories = {}, vm = vm) } }
        waitForText("Kept until", substring = true)
        compose.onNodeWithTag("billKeepLabel").assertIsDisplayed()

        compose.onNodeWithTag("billKeepSwitch").performClick()
        compose.onNodeWithText("Stop keeping this bill?").assertIsDisplayed()
        compose.onNodeWithText("It can then be deleted.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("billKeepLabel").assertIsDisplayed()

        compose.onNodeWithTag("billKeepSwitch").performClick()
        compose.onNodeWithText("Stop keeping").performClick()
        // The save runs on Room's transaction thread, which waitForIdle doesn't track: wait until it has finished.
        compose.waitUntil(5_000) { !vm.state.value.storedKept }
        compose.onAllNodesWithTag("billKeepLabel").assertCountEquals(0)
        assertEquals(null, runBlocking { db.billDao().getById(id) }!!.keepUntil)
    }

    @Test
    fun theStopKeepingQuestionAndTheTypedReceiptSurviveRecreation() {
        seed()
        val id = postedBill(scanned = true, keepUntil = LocalDateTime.of(2031, 3, 12, 0, 0))
        val vm = reviewVm(id)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AppTheme { BillReviewScreen(onDone = {}, onManageCategories = {}, vm = vm) } }
        waitForText("Receipt no. (optional)")
        compose.onNodeWithTag("billReceiptNumber").performTextInput("Z-1")
        compose.onNodeWithTag("billKeepSwitch").performClick()
        compose.onNodeWithText("Stop keeping this bill?").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Stop keeping this bill?").assertIsDisplayed()
        compose.onNodeWithText("Z-1").assertExists()
    }

    @Test
    fun theInvestmentNoticeShowsForABillOnAnInvestmentAccount() {
        seed()
        val fund = runBlocking { repos.accounts().save(Account(name = "Fund", type = AccountType.INVESTMENT)) }
        val id = postedBill(scanned = true)
        runBlocking { db.billDao().update(db.billDao().getById(id)!!.copy(accountId = fund)) }
        compose.setContent { AppTheme { BillReviewScreen(onDone = {}, onManageCategories = {}, vm = reviewVm(id)) } }
        waitForText("This bill is paid from an investment account.", substring = true)
        compose.onNodeWithText("Choose a bank, cash or card account.").assertIsDisplayed()
    }
}

/** Bills list: Bill No., lock label, and the Kept for warranty filter. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class BillsListKeptComposeTest : BillBatchBBase() {

    private fun vm() = viewModels.track(BillsViewModel(SavedStateHandle(), bills, repos.accounts(), BillImageStore(ApplicationProvider.getApplicationContext<Context>()), UserMessages(), settings))

    @Test
    fun rowsShowTheBillNumberAndLockLabelAndTheKeptFilterListsOnlyKeptBills() {
        seed()
        postedBill(scanned = true, receipt = "1042", keepUntil = LocalDateTime.of(2031, 3, 12, 0, 0), merchant = "Kept Shop")
        postedBill(scanned = false, merchant = "Plain Shop")
        compose.setContent { AppTheme { BillsScreen(onBack = {}, onOpenBill = {}, vm = vm()) } }

        waitForText("Kept Shop")
        compose.onNodeWithText("Plain Shop").assertIsDisplayed()
        compose.onNodeWithText("Kept until", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Bill No. 1042", substring = true).assertIsDisplayed()

        compose.onNodeWithText("Kept for warranty").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Plain Shop")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Kept Shop").assertIsDisplayed()
        compose.onNodeWithText("Kept until", substring = true).assertIsDisplayed()

        compose.onNodeWithText("All").performClick()
        waitForText("Plain Shop")
    }
}

/** The bill card, the read-only bill fields and the Delete message on the Expense screen. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2400dp")
class BillCardComposeTest : BillBatchBBase() {
    private val bank = Account(1, "Bank", AccountType.CURRENT)
    private val food = Category(10, "Groceries", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)
    private val pens = Category(11, "Stationery", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)

    private fun lines(n: Int) = (1..n).map {
        BillCardLine("Item $it", if (it == 2) pens.id else food.id, 100L * it, thisExpense = it != 2)
    }

    private fun billState(lineCount: Int, mismatch: Boolean = false) = EditFormState(
        loading = false, editingId = 4, accountId = 1, categoryId = 10, amountText = "6", payee = "Fake Mart", billId = 7,
        allAccounts = listOf(bank), allCategories = listOf(food, pens), optionalExpanded = true, currencySymbol = "₹",
        billCard = BillCardState(
            billId = 7, merchant = "Fake Mart", date = LocalDate.of(2026, 11, 20), accountId = 1, total = 2_100, linkedExpenses = 2,
            receiptNumber = "1042", keepUntil = LocalDate.of(2031, 3, 12), lines = lines(lineCount), mismatch = mismatch,
        ),
    )

    private fun show(state: androidx.compose.runtime.MutableState<EditFormState>, onOpenBill: (Long) -> Unit = {}) {
        compose.setContent {
            AppTheme {
                EditTransactionForm(
                    state = state.value,
                    actions = harnessActions(get = { state.value }, set = { state.value = it }).copy(onOpenBill = onOpenBill),
                )
            }
        }
    }

    @Test
    fun theCardShowsTheBillAndItsFirstFiveLinesWithShowAll() {
        var opened = 0L
        val s = mutableStateOf(billState(7))
        show(s) { opened = it }

        compose.onNodeWithTag("billCard").assertIsDisplayed()
        compose.onNode(hasText("Fake Mart") and hasAnyAncestor(hasTestTag("billCard"))).assertIsDisplayed()
        compose.onNodeWithText("Linked to 2 expenses").assertIsDisplayed()
        compose.onNodeWithText("Bill No. 1042", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Kept until", substring = true).assertIsDisplayed()
        compose.onNodeWithText("bill total").assertIsDisplayed()
        compose.onAllNodesWithText("Groceries · this expense").assertCountEquals(4)
        compose.onAllNodesWithTag("billCardLine").assertCountEquals(5)
        compose.onNodeWithText("Created from a bill", substring = true).assertDoesNotExist()

        compose.onNodeWithTag("billCardShowAll").performClick()
        compose.onAllNodesWithTag("billCardLine").assertCountEquals(7)
        compose.onNodeWithText("Show less").assertExists()
        compose.onNodeWithTag("billCardShowAll").performClick()
        compose.onAllNodesWithTag("billCardLine").assertCountEquals(5)

        compose.onNodeWithTag("editBill").performClick()
        assertEquals(7L, opened)
    }

    @Test
    fun aBillWithFiveLinesOrFewerHasNoShowAll() {
        val s = mutableStateOf(billState(3))
        show(s)
        compose.onAllNodesWithTag("billCardShowAll").assertCountEquals(0)
        compose.onAllNodesWithTag("billCardLine").assertCountEquals(3)
    }

    @Test
    fun theBillFieldsAreReadOnlyWithTheReasonWhileForAndNoteStayEditable() {
        val s = mutableStateOf(billState(2))
        show(s)
        val reason = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, BILL_FIELDS_FROM_BILL)
        compose.onNodeWithTag("amount").assert(reason)
        compose.onNodeWithTag("category").assert(reason)
        compose.onNodeWithTag("date").assert(reason)
        compose.onNodeWithTag("time").assert(reason)
        compose.onNodeWithTag("payee").assert(reason)
        compose.onNodeWithTag("date").performClick()
        compose.onNodeWithText("OK").assertDoesNotExist()
        compose.onNodeWithTag("payee").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText))

        compose.onNodeWithTag("note").performScrollTo().performTextInput("typed")
        assertEquals("typed", s.value.note)
    }

    @Test
    fun theMismatchNoticeShowsOnlyWhenTheExpenseDiffers() {
        val s = mutableStateOf(billState(2, mismatch = true))
        show(s)
        compose.onNodeWithText(BILL_MISMATCH).assertIsDisplayed()
        s.value = billState(2, mismatch = false)
        compose.waitForIdle()
        compose.onNodeWithText(BILL_MISMATCH).assertDoesNotExist()
    }

    @Test
    fun aPlaceholderShowsWhileTheBillLoadsAndTheFieldsAreLocked() {
        val s = mutableStateOf(billState(2).copy(billCard = null, billLoading = true))
        show(s)
        compose.onNodeWithTag("billCardLoading").assertIsDisplayed()
        compose.onNodeWithTag("amount").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, BILL_FIELDS_FROM_BILL))
    }

    @Test
    fun aMissingBillShowsNoCardNoChipAndEditableFields() {
        val s = mutableStateOf(billState(2).copy(billCard = null, billMissing = true))
        show(s)
        compose.onAllNodesWithTag("billCard").assertCountEquals(0)
        compose.onNodeWithText("Created from a bill", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("payee").performTextInput("x")
        assertEquals("xFake Mart", s.value.payee)
    }

    @Test
    fun deleteOnABillExpenseShowsTheBillMessageWithEditBillAndCancel() {
        seed()
        val billId = postedBill(scanned = true)
        val tx = runBlocking { repos.transactions().observeAll().first() }.first { it.categoryId == groceries }
        val vm = viewModels.track(EditTransactionViewModel(
            SavedStateHandle(mapOf("id" to tx.id, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to 0L, "repeat" to false, "restoreToken" to 0L)),
            repos.transactions(),
            RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks),
            repos.accounts(), repos.categories(), settings, UserMessages(), repos.monthLocks, repos.expenseFamily, bills, DiscardedEntryStore(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        var opened = 0L
        compose.setContent {
            AppTheme { EditTransactionScreen(onDone = {}, onDuplicate = {}, onManageCategories = {}, onOpenBill = { opened = it }, vm = vm) }
        }
        waitForText("Edit bill")
        compose.onNodeWithTag("delete").performClick()
        compose.onNodeWithText(BillRepository.PART_OF_A_BILL).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText(BillRepository.PART_OF_A_BILL).assertDoesNotExist()
        assertTrue(runBlocking { repos.transactions().observeAll().first() }.size == 2)

        compose.onNodeWithTag("delete").performClick()
        compose.onNodeWithTag("deleteEditBill").performClick()
        assertEquals(billId, opened)
    }
}

/** The Expense screen's Duplicate icon asks first once the note was edited (0.4.0 F3-4). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class EditTransactionDuplicateScreenComposeTest : BillBatchBBase() {

    @Test
    fun duplicateOnTheScreenAsksAfterEditingTheNote() {
        seed()
        val id = runBlocking {
            repos.transactions().save(
                com.homebudget.app.domain.model.Transaction(
                    type = com.homebudget.app.domain.model.TransactionType.EXPENSE, amount = 500, accountId = accountId,
                    categoryId = groceries, payee = "Shop A", occurredAt = LocalDateTime.of(2026, 11, 1, 9, 30),
                ),
            )
        }
        val vm = viewModels.track(EditTransactionViewModel(
            SavedStateHandle(mapOf("id" to id, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to 0L, "repeat" to false, "restoreToken" to 0L)),
            repos.transactions(),
            RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks),
            repos.accounts(), repos.categories(), settings, UserMessages(), repos.monthLocks, repos.expenseFamily, bills, DiscardedEntryStore(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        var duplicatedOf = -1L
        compose.setContent {
            AppTheme {
                EditTransactionScreen(onDone = {}, onDuplicate = { duplicatedOf = it }, onManageCategories = {}, onOpenBill = {}, vm = vm)
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Duplicate transaction")).fetchSemanticsNodes().isNotEmpty() &&
                !vm.state.value.loading
        }
        vm.setNote("Typed note")
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Duplicate transaction").performClick()
        compose.onNodeWithText("Discard changes?").assertIsDisplayed()
        compose.onNodeWithTag("keepEditing").performClick()

        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        assertEquals("Typed note", vm.state.value.note)
        assertEquals(-1L, duplicatedOf)
    }
}

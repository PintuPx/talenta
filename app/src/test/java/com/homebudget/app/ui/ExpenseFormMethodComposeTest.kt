package com.homebudget.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.payment.StoredPair
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.validation.TxField
import com.homebudget.app.ui.edit.BILL_FIELDS_FROM_BILL
import com.homebudget.app.ui.edit.BillCardState
import com.homebudget.app.ui.edit.CHOOSE_METHOD
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditTransactionForm
import com.homebudget.app.ui.edit.METHOD_NOT_COPIED
import com.homebudget.app.ui.edit.READ_ONLY_MONTH_CLOSED
import com.homebudget.app.ui.edit.SET_ON_EACH_EXPENSE
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The Account and Purpose fields inside the Expense screen (B11.md § 3.5). Made-up data. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class ExpenseFormMethodComposeTest {
    @get:Rule val compose = createComposeRule()

    private val bank = Account(1, "Fake bank", AccountType.SAVINGS)
    private val cash = Account(2, "Fake cash", AccountType.CASH)
    private val old = Account(3, "Fake old", AccountType.SAVINGS, archived = true)
    private val food = Category(10, "Groceries", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)
    private val salary = Category(11, "Salary", CategoryKind.INCOME, "work", 0xFF2E7D32)
    private val upi = PaymentMethod(id = 20, name = "UPI app X", type = PaymentMethodType.UPI, accountIds = setOf(1L))
    private val card = PaymentMethod(id = 21, name = "Card Y", type = PaymentMethodType.CARD, accountIds = setOf(1L))

    private fun form() = EditFormState(
        loading = false, accountId = 1, paymentMethodId = 20, allAccounts = listOf(bank, cash, old),
        allCategories = listOf(food, salary), paymentMethods = listOf(upi, card),
        purposes = listOf(Purpose(id = 30, name = "Fake Trip")), optionalExpanded = true, currencySymbol = "₹",
        today = LocalDate.of(2026, 11, 20),
    )

    private val picks = mutableListOf<Pair<Long, Long?>>()
    private val plainPicks = mutableListOf<Long>()

    private fun show(state: EditFormState, fontScale: Float = 1f): MutableState<EditFormState> {
        val holder = mutableStateOf(state)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AppTheme {
                    EditTransactionForm(
                        state = holder.value,
                        actions = harnessActions(get = { holder.value }, set = { holder.value = it }).copy(
                            onAccount = { plainPicks += it },
                            onPickAccount = { account, method -> picks += account to method },
                        ),
                    )
                }
            }
        }
        return holder
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun reads(reason: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, reason)

    @Test
    fun anExpenseShowsTheMethodInTheAccountFieldAndPicksAccountAndMethodTogether() {
        show(form())
        compose.onNodeWithText("UPI app X").assertExists()
        compose.onNodeWithText("From Fake bank").assertExists()

        node("account").performScrollTo().performClick()
        node("accountChoice_1_21").performClick()

        assertEquals(listOf<Pair<Long, Long?>>(1L to 21L), picks)
        assertTrue(plainPicks.isEmpty())
    }

    @Test
    fun archivedStoredAccountStaysInTheAccountList() {
        show(form().copy(accountId = 1, storedPair = StoredPair(null, 3)))

        node("account").performScrollTo().performClick()
        node("accountChoice_3").performClick()

        assertEquals(listOf<Pair<Long, Long?>>(3L to null), picks)
    }

    @Test
    fun aMissingMethodIsSaidUnderTheField() {
        show(form().copy(paymentMethodId = null, methodRequired = true, errors = mapOf(TxField.ACCOUNT to CHOOSE_METHOD)))
        compose.onNodeWithText(CHOOSE_METHOD).assertExists()
    }

    @Test
    fun incomeAndTransferShowAccountsOnlyAndNoPurpose() {
        show(form().copy(type = TransactionType.INCOME, paymentMethodId = null))

        node("purpose").assertDoesNotExist()
        node("setOnEachExpense").assertDoesNotExist()
        node("account").performScrollTo().performClick()
        node("accountChoice_1").assertDoesNotExist()
        compose.onNodeWithText("Fake cash").performClick()

        assertEquals(listOf(2L), plainPicks)
        assertTrue(picks.isEmpty())
    }

    @Test
    fun aTransferShowsFromAccountWithAccountsOnlyAndNoPurpose() {
        show(form().copy(type = TransactionType.TRANSFER, paymentMethodId = null))

        compose.onNodeWithText("From account").assertExists()
        compose.onNodeWithText("UPI app X").assertDoesNotExist()
        node("purpose").assertDoesNotExist()
        node("setOnEachExpense").assertDoesNotExist()
        node("account").performScrollTo().performClick()
        node("accountChoice_1").assertDoesNotExist()
        node("accountChoice_1_21").assertDoesNotExist()
        compose.onNodeWithText("Fake cash").performClick()

        assertEquals(listOf(2L), plainPicks)
        assertTrue(picks.isEmpty())
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun aPurposeProblemAloneIsBroughtIntoViewOnAShortScreen() {
        val problem = "This purpose is inactive. Choose another one or clear it."
        val holder = show(form().copy(purposeId = 30))
        node("purpose").assertIsNotDisplayed()

        holder.value = holder.value.copy(errors = mapOf(TxField.PURPOSE to problem))
        compose.waitForIdle()

        node("purpose").assertIsDisplayed()
        compose.onNodeWithText(problem, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun saveWaitsWhileAPurposeIsBeingSaved() {
        val holder = show(form().copy(amountText = "5", categoryId = 10))
        node("save").assertIsEnabled()

        holder.value = holder.value.copy(changingPurpose = true)

        node("save").assertIsNotEnabled()
    }

    @Test
    fun aRepeatingExpenseHidesPurposeAndSaysWhereToSetIt() {
        show(form().copy(repeat = RepeatOption.MONTHLY))

        node("purpose").assertDoesNotExist()
        compose.onNodeWithText(SET_ON_EACH_EXPENSE).assertExists()
        compose.onNodeWithText("Fake bank").assertExists()
        compose.onNodeWithText("UPI app X").assertDoesNotExist()
    }

    @Test
    fun aCopySaysWhatWasLeftOut() {
        show(form().copy(paymentMethodId = null, methodNotCopied = true, purposeNotCopied = true))
        compose.onNodeWithText(METHOD_NOT_COPIED).assertExists()
        compose.onNodeWithText("Purpose wasn't copied because it isn't available here.").assertExists()
    }

    @Test
    fun anEntryWithItsPurposeCopiedHasNoPurposeNote() {
        show(form().copy(purposeId = 30, purposeNotCopied = false))
        compose.onNodeWithText("Purpose wasn't copied because it isn't available here.").assertDoesNotExist()
    }

    @Test
    fun aClosedMonthReadsItsReasonOnBothFields() {
        show(form().copy(editingId = 5, monthLocked = true, purposeId = 30))

        for (tag in listOf("account", "purpose")) {
            node(tag).performScrollTo().assert(reads(READ_ONLY_MONTH_CLOSED))
            node(tag).performClick()
        }
        node("accountChoice_1_21").assertDoesNotExist()
        node("purposeSearch").assertDoesNotExist()
    }

    @Test
    fun purposeIsReadOnlyOnAnExpenseOfAScannedBill() {
        show(
            form().copy(
                editingId = 5, billId = 7, purposeId = 30,
                billCard = BillCardState(
                    billId = 7, merchant = "Fake Mart", date = LocalDate.of(2026, 11, 20), accountId = 1, total = 1_000,
                    linkedExpenses = 1, receiptNumber = null, keepUntil = null, lines = emptyList(), mismatch = false,
                ),
            ),
        )

        node("purpose").performScrollTo().assert(reads(BILL_FIELDS_FROM_BILL)).performClick()
        node("purposeSearch").assertDoesNotExist()
        node("account").performScrollTo().assert(reads(BILL_FIELDS_FROM_BILL))
    }

    @Test
    fun bothFieldsAreThereAtTheLargestFont() {
        show(form().copy(purposeId = 30), fontScale = 2f)
        node("account").performScrollTo().assertIsDisplayed()
        node("purpose").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("From Fake bank", useUnmergedTree = true).assertExists()
    }
}

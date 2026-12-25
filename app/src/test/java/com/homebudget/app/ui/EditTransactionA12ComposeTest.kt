package com.homebudget.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.ui.edit.BillDateDialogContent
import com.homebudget.app.ui.edit.BillDateOkButton
import com.homebudget.app.ui.edit.billOffsetOf
import com.homebudget.app.ui.edit.EditFormActions
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditTransactionForm
import com.homebudget.app.ui.edit.RepeatedPayment
import com.homebudget.app.ui.edit.SaveDialog
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Record payment layout, the repeating editor, Raise, the balance-date warning and the Help icons (A12.1-A12.5). Made-up data. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class EditTransactionA12ComposeTest {
    @get:Rule val compose = createComposeRule()

    private val bank = Account(1, "Fake bank", AccountType.CURRENT)
    private val card = Account(
        2, "Fake card", AccountType.CREDIT_CARD,
        card = CardDetails(balanceDate = LocalDate.of(2026, 11, 10), cycle = BillingCycle(15, 20)),
    )
    private val food = Category(10, "Groceries", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)
    private val salary = Category(11, "Salary", CategoryKind.INCOME, "work", 0xFF2E7D32)

    private fun base() = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(bank, card), allCategories = listOf(food, salary),
        optionalExpanded = true, currencySymbol = "₹", today = LocalDate.of(2026, 11, 20),
    )

    private fun rule() = base().copy(recurringId = 3, repeat = RepeatOption.MONTHLY, categoryId = 10, amountText = "150")

    private fun payment(owed: Long = 845_000, accountId: Long? = 1) = base().copy(
        type = TransactionType.TRANSFER, cardPaymentFor = 2, toAccountId = 2, accountId = accountId,
        balances = mapOf(1L to 1_000_000L, 2L to -owed),
    )

    private fun show(
        holder: MutableState<EditFormState>,
        onSave: () -> Unit = {},
        extra: (EditFormActions) -> EditFormActions = { it },
    ) {
        compose.setContent {
            AppTheme { EditTransactionForm(state = holder.value, actions = extra(harnessActions({ holder.value }, { holder.value = it }, onSave))) }
        }
    }

    // A12.1 Record payment

    @Test
    fun recordPaymentHasNoTypeSelectorAndAFixedCard() {
        show(mutableStateOf(payment()))
        compose.onNodeWithText("Expense").assertDoesNotExist()
        compose.onNodeWithText("Paid from").assertExists()
        compose.onNodeWithText("To account").assertExists()
        compose.onNodeWithTag("repeat").assertDoesNotExist()
        compose.onNodeWithText("Balance ", substring = true).assertExists()
        compose.onNodeWithText("Owed ", substring = true).assertExists()
        compose.onNodeWithText("Save payment").assertExists()
    }

    @Test
    fun paymentTypeAndRepeatThisPaymentRunTheirActions() {
        val done = mutableListOf<String>()
        show(
            mutableStateOf(payment().copy(paymentType = CardPaymentType.STATEMENT_DUE)),
            extra = { it.copy(onPaymentType = { t -> done += t.name }, onRepeatPayment = { done += "repeat" }) },
        )
        compose.onNodeWithTag("paymentType_FULL_OUTSTANDING").performScrollTo().performClick()
        compose.onNodeWithTag("repeatThisPayment").performScrollTo().performClick()
        assertEquals(listOf("FULL_OUTSTANDING", "repeat"), done)
    }

    @Test
    fun remindMeSaysWhenNotificationsAreOffOnlyWhileItIsOn() {
        val holder = mutableStateOf(base().copy(repeat = RepeatOption.MONTHLY, notificationsOn = false))
        var opened = 0
        show(holder, extra = { it.copy(onNotificationSettings = { opened++ }) })
        compose.onNodeWithTag("remindMe").assertExists()
        compose.onNodeWithTag("notificationsOff").assertDoesNotExist()
        holder.value = holder.value.copy(reminderDays = 3)
        compose.waitForIdle()
        compose.onNodeWithTag("notificationsOff").assertExists()
        compose.onNodeWithTag("notificationSettings").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun aNewRepeatingCardPaymentOffersOnlyAskMeFirst() {
        show(mutableStateOf(base().copy(type = TransactionType.TRANSFER, toAccountId = 2, repeat = RepeatOption.MONTHLY, amountText = "150")))
        compose.onNodeWithTag("whenAsk").assertExists()
        compose.onNodeWithTag("whenAuto").assertDoesNotExist()
    }

    @Test
    fun aRepeatedPaymentQuestionWithoutItsDetailsClosesItself() {
        var closed = 0
        show(mutableStateOf(payment().copy(pendingDialog = SaveDialog.REPEATED_PAYMENT)), extra = { it.copy(onDismissDialog = { closed++ }) })
        compose.waitForIdle()
        assertEquals(1, closed)
        compose.onNodeWithText("Save this payment again?").assertDoesNotExist()
    }

    @Test
    fun theRepeatedPaymentQuestionNamesTheEarlierPayment() {
        var saved = 0
        show(
            mutableStateOf(
                payment().copy(
                    pendingDialog = SaveDialog.REPEATED_PAYMENT,
                    repeatedPayment = RepeatedPayment(500_000, "Fake bank", "Fake card", LocalDate.of(2026, 11, 20).atTime(9, 0)),
                ),
            ),
            extra = { it.copy(onConfirmRepeatedPayment = { saved++ }) },
        )
        compose.onNodeWithText("Save this payment again?").assertExists()
        compose.onNodeWithText("from Fake bank to Fake card was already saved on", substring = true).assertExists()
        compose.onNodeWithTag("repeatedPaymentSave").performClick()
        assertEquals(1, saved)
    }

    @Test
    fun saveIsDisabledWithoutASourceAndEnabledWithOne() {
        show(mutableStateOf(payment(accountId = null)))
        compose.onNodeWithTag("save").assertIsNotEnabled()
        compose.onNodeWithText("Choose the account you pay from").assertExists()
    }

    @Test
    fun saveIsEnabledWithASource() {
        show(mutableStateOf(payment()))
        compose.onNodeWithTag("save").assertIsEnabled()
    }

    @Test
    fun noQualifyingSourceSaysSo() {
        show(mutableStateOf(payment(accountId = null).copy(allAccounts = listOf(card))))
        compose.onNodeWithText("No account can pay this card. Add a Cash, Savings, Current or Other account first.").assertExists()
    }

    @Test
    fun balanceDateWarningShowsOnlyBeforeTheBalanceDate() {
        show(mutableStateOf(base().copy(accountId = 2, date = LocalDate.of(2026, 11, 1))))
        compose.onNodeWithTag("balanceDateWarning").assertExists()
    }

    @Test
    fun noBalanceDateWarningOnOrAfterTheBalanceDate() {
        show(mutableStateOf(base().copy(accountId = 2, date = LocalDate.of(2026, 11, 10))))
        compose.onNodeWithTag("balanceDateWarning").assertDoesNotExist()
    }

    // A12.2 Repeating editor

    @Test
    fun ruleEditorShowsFixedVariableBillDateWhenDueAndPauseDelete() {
        show(mutableStateOf(rule()))
        compose.onNodeWithText("Fixed").assertExists()
        compose.onNodeWithText("Variable").assertExists()
        compose.onNodeWithTag("billDate").assertExists()
        compose.onNodeWithText("No bill date").assertExists()
        compose.onNodeWithText("Ask me first").assertExists()
        compose.onNodeWithText("Automatically add").assertExists()
        compose.onNodeWithText("Waits for you to raise it.").assertExists()
        compose.onNodeWithTag("pause").assertExists()
        compose.onNodeWithTag("delete").assertExists()
        compose.onNodeWithText("Save repeating transaction").assertExists()
    }

    @Test
    fun variableLabelsTheAmountAsAnEstimateAndShowsTheInfoLine() {
        show(mutableStateOf(rule().copy(amountMode = AmountMode.VARIABLE)))
        compose.onNodeWithText("Estimate (optional)").assertExists()
        compose.onNodeWithTag("variableInfo").assertExists()
    }

    @Test
    fun fixedAndAutoShowNoInfoLine() {
        show(mutableStateOf(rule()))
        compose.onNodeWithTag("variableInfo").assertDoesNotExist()
    }

    @Test
    fun incomeRuleHasNoBillDateAndNoForSection() {
        show(mutableStateOf(rule().copy(type = TransactionType.INCOME, categoryId = 11)))
        compose.onNodeWithTag("billDate").assertDoesNotExist()
        compose.onNodeWithText("For (optional)").assertDoesNotExist()
    }

    @Test
    fun pausedRuleShowsTheBannerWithItsDateAndResume() {
        var resumed = 0
        show(mutableStateOf(rule().copy(paused = true, pausedSince = LocalDate.of(2026, 11, 10))), extra = { it.copy(onResume = { resumed++ }) })
        compose.onNodeWithText("Paused since Tue, 10 Nov 2026").assertExists()
        compose.onNodeWithText("Nothing is due while paused.").assertExists()
        compose.onNodeWithTag("resume").performClick()
        assertEquals(1, resumed)
        compose.onNodeWithTag("pause").assertDoesNotExist()
        compose.onNodeWithTag("delete").assertExists()
    }

    @Test
    fun automaticallyAddWithVariableShowsTheMessageAndDisablesSave() {
        show(mutableStateOf(rule().copy(amountMode = AmountMode.VARIABLE, executionMode = ExecutionMode.AUTO)))
        compose.onNodeWithTag("autoNeedsFixed").assertExists()
        compose.onNodeWithTag("save").assertIsNotEnabled()
    }

    @Test
    fun refundRuleCannotChooseVariable() {
        show(mutableStateOf(rule().copy(isRefund = true)))
        compose.onNodeWithTag("amountVariable").assertIsNotEnabled()
    }

    @Test
    fun nextDateErrorIsShownUnderTheDate() {
        show(mutableStateOf(rule().copy(scheduleError = "Pick a date after Tue, 10 Nov 2026.")))
        compose.onNodeWithText("Pick a date after Tue, 10 Nov 2026.").assertExists()
    }

    @Test
    fun editConfirmationShowsItsTextAndSaves() {
        var confirmed = 0
        val text = "From Sun, 28 Feb 2027: ₹200.00. Earlier dates keep ₹123.45."
        show(
            mutableStateOf(rule().copy(pendingDialog = SaveDialog.RULE_CHANGES, ruleConfirmText = text)),
            extra = { it.copy(onConfirmRuleChanges = { confirmed++ }) },
        )
        compose.onNodeWithText("Save changes?").assertExists()
        compose.onNodeWithText(text).assertExists()
        compose.onNodeWithTag("ruleChangesSave").performClick()
        assertEquals(1, confirmed)
    }

    @Test
    fun billDateDialogReportsTheDays() {
        // The dialog body is rendered without its AlertDialog window (Robolectric never idles with a text field in one).
        var picked: Int? = -1
        compose.setContent {
            AppTheme {
                val none = remember { mutableStateOf(true) }
                val days = remember { mutableStateOf("") }
                Column {
                    BillDateDialogContent(
                        none = none.value, onNoneChange = { none.value = it },
                        days = days.value, onDaysChange = { days.value = it }, maxDays = 28,
                    )
                    BillDateOkButton(onClick = { picked = billOffsetOf(none.value, days.value) })
                }
            }
        }
        compose.onNodeWithText("Days before the due date").performClick()
        compose.onNodeWithTag("billDays").performTextInput("10")
        compose.onNodeWithTag("billDateOk").performClick()
        assertEquals(10, picked)
    }

    // A12.3 Raise

    @Test
    fun raiseHasNoTypeSelectorNoRepeatAndShowsItsCaption() {
        show(mutableStateOf(base().copy(raiseRuleId = 4, raiseCaption = "House rent · Due Thu, 5 Nov 2026 · Every month", categoryId = 10)))
        compose.onNodeWithText("Expense").assertDoesNotExist()
        compose.onNodeWithTag("repeat").assertDoesNotExist()
        compose.onNodeWithTag("raiseCaption").assertExists()
        compose.onNodeWithText("Save expense").assertExists()
    }

    @Test
    fun raiseInAClosedDueMonthSaysItIsAddedToTheCurrentMonth() {
        show(mutableStateOf(base().copy(raiseRuleId = 4, raiseDueMonthClosed = true, categoryId = 10)))
        compose.onNodeWithTag("raiseClosedNote").assertExists()
    }

    // A12.5 Help icons

    @Test
    fun helpIconsSitBesideFixedVariableWhenDueAndBillDate() {
        show(mutableStateOf(rule()))
        compose.onNodeWithContentDescription("Help: Fixed / Variable").assertExists()
        compose.onNodeWithContentDescription("Help: When due").assertExists()
        compose.onNodeWithContentDescription("Help: Bill date").assertExists()
        compose.onNodeWithText("Optional: when the bill usually arrives.").assertExists()
    }

    @Test
    fun incomeRuleHasNoBillDateHelp() {
        show(mutableStateOf(rule().copy(type = TransactionType.INCOME, categoryId = 11)))
        compose.onNodeWithContentDescription("Help: Bill date").assertDoesNotExist()
    }

    @Test
    fun openingAndClosingHelpKeepsEveryValueAndNeverSaves() {
        var saves = 0
        val h = mutableStateOf(rule().copy(note = "Made-up note", amountText = "99", amountMode = AmountMode.VARIABLE))
        show(h, onSave = { saves++ })
        val before = h.value
        compose.onNodeWithContentDescription("Help: When due").performClick()
        compose.onNodeWithTag("helpSheetBody").assertExists()
        compose.onNodeWithTag("helpSheetClose").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("helpSheetBody").assertDoesNotExist()
        assertEquals(before, h.value)
        assertEquals(0, saves)
        assertFalse(h.value.saving)
        assertTrue(h.value.amountText == "99")
    }

    @Test
    fun halfFilledExpenseKeepsEveryValueAfterOpeningTheRefundHelp() {
        var saves = 0
        val h = mutableStateOf(base().copy(amountText = "12", note = "Made-up note", categoryId = 10))
        show(h, onSave = { saves++ })
        val before = h.value
        compose.onNodeWithContentDescription("Help: Refunds").performScrollTo().performClick()
        compose.onNodeWithTag("helpSheetBody").assertExists()
        compose.onNodeWithTag("helpSheetClose").performClick()
        compose.waitForIdle()
        assertEquals(before, h.value)
        assertEquals(0, saves)
    }
}

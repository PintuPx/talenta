package com.homebudget.app.ui.edit

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.finance.CardCycleSpending
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.domain.finance.PeriodSummary
import com.homebudget.app.domain.finance.StatementUnavailable
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The statement figures and the payment type on Record payment and on the repeating form (0.6.0). Made-up data. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class CardPaymentPanelComposeTest {
    @get:Rule val compose = createComposeRule()
    private var chosen: CardPaymentType? = null

    private fun figures(statement: Long = 2_000_000, paid: Long = 1_500_000, left: Long = 500_000, owed: Long = 800_000) =
        CardStatementFigures.Available(LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 30), statement, paid, left, owed, spending = null)

    private fun state(figures: CardStatementFigures, today: LocalDate = LocalDate.of(2026, 11, 20)) = EditFormState(
        loading = false, type = TransactionType.TRANSFER, cardPaymentFor = 2, toAccountId = 2, today = today,
        cardStatement = figures, paymentType = CardPaymentType.STATEMENT_DUE,
    )

    private fun show(state: EditFormState, onRepeatForm: Boolean = false) = compose.setContent {
        AppTheme {
            Column {
                if (!onRepeatForm) CardPaymentPanel(state)
                CardPaymentTypeField(state, EditFormActions(onPaymentType = { chosen = it }), locked = false, onRepeatForm = onRepeatForm)
            }
        }
    }

    @Test
    fun showsTheFiguresTheirHelpAndTheSuggestedAmount() {
        show(state(figures()))
        for (text in listOf("Statement due · 30 Nov", "₹20,000.00", "₹15,000.00", "₹5,000.00", "₹8,000.00", "Suggested amount · ₹5,000.00")) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        }
        for (title in listOf("Statement balance", "Paid so far", "Left to pay", "Payment type")) {
            compose.onNodeWithContentDescription("Help: $title").assertIsDisplayed()
        }
        compose.onNodeWithTag("paymentType_STATEMENT_DUE").assertIsSelected()
        compose.onNodeWithTag("paymentType_FULL_OUTSTANDING").assertIsNotSelected().performClick()
        assertEquals(CardPaymentType.FULL_OUTSTANDING, chosen)
    }

    @Test
    fun saysWasDueAfterTheDueDate() {
        show(state(figures(), LocalDate.of(2026, 12, 1)))
        compose.onNodeWithText("Was due 30 Nov").assertIsDisplayed()
    }

    @Test
    fun aPaidStatementGivesTheReasonInsteadOfAnAmount() {
        show(state(figures(paid = 2_000_000, left = 0, owed = 300_000)))
        compose.onNodeWithText("Statement paid. New purchases may remain").assertIsDisplayed()
        compose.onNodeWithText("Nothing is left to pay on the statement.").assertIsDisplayed()
    }

    @Test
    fun aPaidStatementWithNothingOwedMentionsNoPurchases() {
        show(state(figures(paid = 2_000_000, left = 0, owed = 0)))
        compose.onNodeWithText("Statement paid").assertIsDisplayed()
    }

    @Test
    fun aRefundThatCoversTheRestLeavesNothingToPay() {
        for (day in listOf(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 12, 1))) {
            assertEquals("$day", null, state(figures(owed = 0), day).cardWasDue)
        }
        show(state(figures(owed = 0)))
        compose.onNodeWithText("No balance due").assertIsDisplayed()
        compose.onNodeWithText("Nothing is owed on this card.").assertIsDisplayed()
        compose.onNodeWithText("Statement due · 30 Nov").assertDoesNotExist()
        compose.onNodeWithText("₹5,000.00", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun withoutABillingCycleTheReasonIsShown() {
        show(state(CardStatementFigures.Unavailable(StatementUnavailable.NO_BILLING_CYCLE, 800_000)))
        compose.onNodeWithTag("paymentTypeReason").assertIsDisplayed()
        compose.onNodeWithText("₹8,000.00", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun cycleSpendingIsNetWithItsNoteAndNothingIsLostAtTheLargestFont() {
        val spending = CardCycleSpending(LocalDate.of(2026, 10, 16), LocalDate.of(2026, 11, 15), PeriodSummary(0, 2_100_000, 100_000))
        val shown = state(figures(statement = 2_345_678).copy(spending = spending))
        compose.setContent {
            AppTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { Column { CardPaymentPanel(shown) } }
            }
        }
        for (text in listOf("Cycle spending", "₹20,000.00", "₹23,456.78", "Purchases in the last statement's cycle; not the amount left to pay.")) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun theRepeatingFormExplainsTheChoice() {
        show(state(figures()), onRepeatForm = true)
        compose.onNodeWithText("Uses the unpaid amount from the closed statement.").assertIsDisplayed()
        compose.onNodeWithText("Suggested amount", substring = true).assertDoesNotExist()
    }
}

package com.homebudget.app.ui.accounts.card

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.domain.finance.StatementUnavailable
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.accounts.AccountWithBalance
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** What an active card's row says in each state, and its actions (0.6.0). Made-up data. */
@RunWith(AndroidJUnit4::class)
class CardAccountRowComposeTest {
    @get:Rule val compose = createComposeRule()

    private fun row(statement: CardStatementFigures?, owed: Long = 800_000, wasDue: LocalDate? = null, balance: Long = -owed) =
        AccountWithBalance(Account(4, "Fake card", AccountType.CREDIT_CARD), balance, owed = owed, statement = statement, wasDue = wasDue)

    private fun figures(statement: Long, paid: Long, left: Long, owed: Long) =
        CardStatementFigures.Available(LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 30), statement, paid, left, owed, spending = null)

    @Test
    fun textOfEveryState() {
        val open = figures(2_000_000, 1_500_000, 500_000, 800_000)
        assertEquals(
            CardRowText("Statement due · 30 Nov", statementBalance = 2_000_000, owedNow = 800_000, amount = 500_000, label = "Left to pay"),
            cardRowText(row(open)),
        )
        assertEquals("Was due 30 Nov" to true, cardRowText(row(open, wasDue = open.dueDate))!!.let { it.status to it.overdue })
        assertNull("the same amount is not shown twice", cardRowText(row(figures(500_000, 0, 500_000, 500_000)))!!.owedNow)
        assertEquals(
            CardRowText("Statement paid", amount = 300_000, label = "Owed now"),
            cardRowText(row(figures(2_000_000, 2_000_000, 0, 300_000))),
        )
        assertEquals(CardRowText("Statement paid", amount = 0, label = "Left to pay"), cardRowText(row(figures(2_000_000, 2_000_000, 0, 0))))
        assertEquals(
            CardRowText("No balance due", statementBalance = 0, amount = 0, label = "Left to pay"),
            cardRowText(row(figures(0, 0, 0, 0), owed = 0)),
        )
        assertEquals(
            CardRowText("In credit", amount = 60_000, label = "Credit amount"),
            cardRowText(row(figures(0, 60_000, 0, 0), owed = 0, balance = 60_000)),
        )
        // A refund after the statement covers what payments left of it: nothing is owed.
        assertEquals(
            CardRowText("No balance due", statementBalance = 2_000_000, amount = 0, label = "Left to pay"),
            cardRowText(row(figures(2_000_000, 1_500_000, 500_000, 0), owed = 0)),
        )
        val noCycle = CardStatementFigures.Unavailable(StatementUnavailable.NO_BILLING_CYCLE, 800_000)
        assertEquals(CardRowText("Set the statement day on this card", amount = 800_000, label = "Amount owed"), cardRowText(row(noCycle)))
        assertNull("not an active card", cardRowText(row(null)))
    }

    @Test
    fun atTheLargestFontTheAmountIsUnderTheName() {
        val shown = row(figures(12_345_678, 0, 12_345_678, 12_345_678))
        compose.setContent {
            AppTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    CardAccountRow(shown, cardRowText(shown)!!, isDefault = false, onOpen = {}, onEdit = {}, onSetDefault = null, onRecordPayment = {})
                }
            }
        }
        val name = compose.onNodeWithText("Fake card", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val amount = compose.onNodeWithTag("cardAmount_4", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("name=$name amount=$amount", amount.top >= name.bottom)
    }

    @Test
    fun everyActionIsReachableAndTheButtonsDontOpenTheRow() {
        val done = mutableListOf<String>()
        val shown = row(figures(2_000_000, 1_500_000, 500_000, 800_000))
        compose.setContent {
            AppTheme {
                CardAccountRow(
                    shown, cardRowText(shown)!!, isDefault = false, onOpen = { done += "open" }, onEdit = { done += "edit" },
                    onSetDefault = { done += "default" }, onRecordPayment = { done += "pay" },
                )
            }
        }
        compose.onNodeWithContentDescription("Left to pay ₹5,000.00").assertIsDisplayed()
        compose.onNodeWithContentDescription("Record payment, Fake card").performClick()
        compose.onNodeWithTag("cardMenu_4").performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithTag("cardMenu_4").performClick()
        compose.onNodeWithText("Set as default").performClick()
        compose.onNodeWithText("Fake card").performClick()
        assertEquals(listOf("pay", "edit", "default", "open"), done)
    }
}

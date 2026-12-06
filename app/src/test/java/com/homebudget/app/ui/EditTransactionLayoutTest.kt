package com.homebudget.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.edit.EditFormActions
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditTransactionForm
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Save sits right under the required fields; optional fields scroll below it, or everything scrolls as one list. */
@RunWith(AndroidJUnit4::class)
class EditTransactionLayoutTest {

    @get:Rule val compose = createComposeRule()

    private val cash = Account(1, "Cash", AccountType.CASH)
    private val bank = Account(2, "Bank", AccountType.CREDIT_CARD)
    private val food = Category(10, "Groceries", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)

    private fun expense() = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(cash), allCategories = listOf(food),
        note = "Made-up note",
    )

    private fun show(state: EditFormState, actions: EditFormActions = EditFormActions()) {
        compose.setContent { AppTheme { EditTransactionForm(state = state, actions = actions) } }
    }

    private fun top(tagOrText: String, tag: Boolean) =
        (if (tag) compose.onNodeWithTag(tagOrText) else compose.onNodeWithText(tagOrText))
            .fetchSemanticsNode().positionInRoot.y

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun saveIsShownWithoutScrollingOnASmallScreen() {
        show(expense())
        compose.onNodeWithTag("save").assertIsDisplayed()
        compose.onNodeWithText("For (optional)").performScrollTo()
        compose.onNodeWithTag("payee").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Note (optional)").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("save").assertIsDisplayed() // Save does not scroll away with the optional fields
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun transferKeepsToAccountAndSaveInTheFixedPart() {
        show(
            EditFormState(
                loading = false, type = TransactionType.TRANSFER, accountId = 1, toAccountId = 2,
                allAccounts = listOf(cash, bank), allCategories = listOf(food),
            )
        )
        compose.onNodeWithText("To account").assertIsDisplayed()
        compose.onNodeWithTag("save").assertIsDisplayed()
        compose.onNodeWithText("Save transfer").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun veryLargeFontMakesOneListInRequiredSaveOptionalOrder() {
        RuntimeEnvironment.setFontScale(2f)
        show(expense())
        compose.waitForIdle()

        val dateTop = top("Date", tag = false)
        val saveTop = top("save", tag = true)
        val payeeTop = top("payee", tag = true)
        assertTrue("Save is below date and time", saveTop > dateTop)
        assertTrue("Save is above the optional fields", saveTop < payeeTop)

        // Nothing is cut off: every node can be scrolled to.
        compose.onNodeWithTag("amount").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("save").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("payee").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Note (optional)").performScrollTo().assertIsDisplayed()
        // One list: scrolling to the note moved Save up with everything else.
        assertTrue(top("save", tag = true) < saveTop)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun saveWithEmptyAmountShowsTheAmountError() {
        var saved = 0
        compose.setContent {
            var state by remember { mutableStateOf(expense()) }
            AppTheme {
                EditTransactionForm(
                    state = state,
                    actions = EditFormActions(onSave = {
                        saved++
                        state = state.copy(errors = mapOf(com.homebudget.app.domain.validation.TxField.AMOUNT to "Enter an amount"))
                    }),
                )
            }
        }
        compose.onNodeWithTag("save").performClick()
        compose.onNodeWithText("Enter an amount").assertIsDisplayed()
        assertEquals(1, saved)
    }
}

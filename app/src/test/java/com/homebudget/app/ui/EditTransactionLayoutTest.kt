package com.homebudget.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.validation.TxField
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
import org.robolectric.annotation.GraphicsMode

/**
 * The Expense screen is one scrolling list: required fields, then the collapsible Optional information.
 * The action bar is always pinned below the list, above the keyboard.
 */
@RunWith(AndroidJUnit4::class)
class EditTransactionLayoutTest {

    @get:Rule val compose = createComposeRule()

    private val cash = Account(1, "Cash", AccountType.CASH)
    private val bank = Account(2, "Bank", AccountType.CREDIT_CARD)
    private val food = Category(10, "Groceries", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)

    private fun expense(expanded: Boolean = false) = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(cash, bank), allCategories = listOf(food),
        note = "Made-up note", optionalExpanded = expanded,
    )

    /** The form with its state held in the test, changed by the harness actions. */
    private fun show(initial: EditFormState, onSave: () -> Unit = {}, onDelete: () -> Unit = {}) {
        compose.setContent {
            var state by remember { mutableStateOf(initial) }
            HarnessForm(get = { state }, set = { state = it }, onSave = onSave, onDelete = onDelete)
        }
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun scrollFormToTheEnd() {
        repeat(5) { compose.onNodeWithTag("form").performTouchInput { swipeUp() } }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun shortFormShowsTheBarPinnedFromTheStart() {
        show(expense())
        compose.onNodeWithTag("actionBar").assertIsDisplayed()
        compose.onNodeWithTag("save").assertIsDisplayed()
        compose.onNodeWithText("Save expense").assertIsDisplayed()
        compose.onNodeWithTag("delete").assertDoesNotExist() // a new entry has nothing to delete
        // Pinned at the bottom of the screen, below the whole required section.
        assertTrue(bounds("actionBar").top > bounds("category").bottom)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun barHasSaveAndDeleteWhenEditingAnEntryOrARule() {
        var deleted = 0
        show(expense().copy(editingId = 5), onDelete = { deleted++ })
        compose.onNodeWithText("Save changes").assertIsDisplayed()
        compose.onNodeWithTag("delete").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, deleted) }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun ruleBarSaysSaveRepeatingTransactionAndHasDelete() {
        show(expense().copy(recurringId = 3, repeat = com.homebudget.app.domain.recurring.RepeatOption.MONTHLY))
        compose.onNodeWithText("Save repeating transaction").assertIsDisplayed()
        compose.onNodeWithTag("delete").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths; the default mode measures text as 0 wide
    fun deleteAndSaveShareOneRowWhenBothLabelsFit() {
        show(expense().copy(editingId = 5))
        val delete = bounds("delete")
        val save = bounds("save")
        assertTrue("same row", delete.top == save.top)
        assertTrue("Delete left of Save", delete.right <= save.left)
    }

    @Test
    @Config(qualifiers = "w320dp-h1600dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths; the default mode measures text as 0 wide
    fun deleteAndSaveStackWhenTheLabelsDoNotFitSideBySide() {
        // Decided by the real text width, not a fixed font scale: a long label at a large font on a narrow phone.
        RuntimeEnvironment.setFontScale(2f)
        show(expense().copy(editingId = 5))
        compose.waitForIdle()
        val delete = bounds("delete")
        val save = bounds("save")
        assertTrue("Save above Delete: save=$save delete=$delete", save.bottom <= delete.top)
        assertEquals(save.width, delete.width, 1f)
    }

    @Test
    @Config(qualifiers = "w320dp-h1600dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ruleBarKeepsSavePinnedBelowPauseAndDelete() {
        // M050-23 owner note 7: Save pinned at the bottom with Pause and Delete above it, at any font size.
        RuntimeEnvironment.setFontScale(2f)
        show(expense().copy(recurringId = 3, repeat = com.homebudget.app.domain.recurring.RepeatOption.MONTHLY))
        compose.waitForIdle()
        val pause = bounds("pause")
        val delete = bounds("delete")
        val save = bounds("save")
        assertTrue("Pause and Delete above Save: delete=$delete save=$save", delete.bottom <= save.top && pause.bottom <= save.top)
        assertTrue("Pause and Delete share a row", pause.top == delete.top)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun transferKeepsToAccountAndSaveLabel() {
        show(expense().copy(type = TransactionType.TRANSFER, toAccountId = 2))
        compose.onNodeWithText("To account").assertIsDisplayed()
        compose.onNodeWithText("Save transfer").assertIsDisplayed()
        compose.onNodeWithTag("category").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h1600dp")
    fun requiredFieldsComeBeforeTheOptionalSection() {
        // A tall screen, so every field is on screen at once and positions can be compared.
        show(expense(expanded = true))
        val order = listOf("amount", "category", "optionalHeader", "payee", "note", "refundRow")
        val y = order.associateWith { bounds(it).top }
        order.zipWithNext().forEach { (a, b) -> assertTrue("$a above $b", y.getValue(a) < y.getValue(b)) }
        // The account and date rows are required fields too and sit before the Optional information.
        assertTrue(compose.onNodeWithText("Account").fetchSemanticsNode().boundsInRoot.top < y.getValue("optionalHeader"))
        assertTrue(compose.onNodeWithText("Date").fetchSemanticsNode().boundsInRoot.top < y.getValue("optionalHeader"))
    }

    @Test
    @Config(qualifiers = "w360dp-h1600dp")
    fun noEmptyBlockBetweenTheRequiredFieldsAndOptionalInformation() {
        show(expense())
        compose.onNodeWithTag("actionBarSlot").assertDoesNotExist()
        // Only the list's normal 12 dp spacing between the last required row and the header.
        val gap = bounds("optionalHeader").top - bounds("date").bottom
        val spacing = with(compose.density) { 12.dp.toPx() }
        assertTrue("gap=$gap", gap <= spacing + 1f)
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun longRequiredSectionStillShowsTheBarFromTheStart() {
        RuntimeEnvironment.setFontScale(2f)
        show(expense(expanded = true))
        compose.waitForIdle()
        // At the largest font the required fields fill the screen, and Save is there all the same.
        compose.onNodeWithTag("actionBar").assertIsDisplayed()
        compose.onNodeWithTag("save").assertIsDisplayed()
        val barTop = bounds("actionBar").top

        // Pinned: it stays where it is while the optional fields scroll under it.
        scrollFormToTheEnd()
        compose.onNodeWithTag("actionBar").assertIsDisplayed()
        assertEquals(barTop, bounds("actionBar").top, 0.5f)
        // Both buttons are shown whole (stacked at this font size), nothing is cut off.
        compose.onNodeWithText("Save expense").assertIsDisplayed()
        // The last optional field is reachable and ends above the bar.
        assertTrue(bounds("refundRow").bottom <= bounds("actionBar").top + 0.5f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun lastOptionalFieldEndsAboveThePinnedBar() {
        show(expense(expanded = true).copy(billId = null))
        scrollFormToTheEnd()
        assertTrue(bounds("refundRow").bottom <= bounds("actionBar").top + 0.5f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun collapsingKeepsTheValuesAndSaveStillSendsThem() {
        var saved: String? = null
        compose.setContent {
            var state by remember { mutableStateOf(expense(expanded = true)) }
            HarnessForm(get = { state }, set = { state = it }, onSave = { saved = state.payee })
        }
        compose.onNodeWithTag("payee").performScrollTo().performTextInput("Shop A")
        compose.onNodeWithTag("optionalHeader").performClick()
        compose.onNodeWithTag("payee").assertDoesNotExist()
        compose.onNodeWithTag("note").assertDoesNotExist()

        compose.onNodeWithTag("save").performClick()
        compose.runOnIdle { assertEquals("Shop A", saved) }

        compose.onNodeWithTag("optionalHeader").performClick()
        compose.onNodeWithTag("payee").performScrollTo().assertTextContains("Shop A")
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp")
    fun optionalHeaderAnnouncesItsState() {
        show(expense(expanded = false))
        val collapsed = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed")
        compose.onNodeWithTag("optionalHeader").assert(collapsed)
        compose.onNodeWithTag("payee").assertDoesNotExist()
        compose.onNodeWithTag("optionalHeader").performClick()
        compose.onNodeWithTag("optionalHeader").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        compose.onNodeWithTag("payee").assertExists()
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
                        state = state.copy(errors = mapOf(TxField.AMOUNT to "Enter an amount"))
                    }),
                )
            }
        }
        compose.onNodeWithTag("save").performClick()
        compose.onNodeWithText("Enter an amount").assertIsDisplayed()
        assertEquals(1, saved)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun aSaveFailureIsShownInsideTheBar() {
        show(expense().copy(generalError = "Made-up failure"))
        compose.onNodeWithText("Made-up failure").assertIsDisplayed()
    }
}

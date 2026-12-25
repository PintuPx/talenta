package com.homebudget.app.ui

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.runtime.CompositionLocalProvider
import com.homebudget.app.domain.family.ExpensePerson
import com.homebudget.app.domain.help.HelpCategory
import com.homebudget.app.domain.help.HelpSelection
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.BackGuard
import com.homebudget.app.ui.common.help.LocalEnabledHelpCategories
import com.homebudget.app.domain.family.ExpensePersonTag
import com.homebudget.app.domain.family.ExpenseTag
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.READ_ONLY_MONTH_CLOSED
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Refund row, tag chips, closed month, the amount field next to pickers, and surviving recreation. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class EditTransactionOptionalFieldsTest {

    @get:Rule val compose = createComposeRule()

    private val cash = Account(1, "Cash", AccountType.CASH)
    private val food = Category(10, "Groceries", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)

    private fun expense() = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(cash), allCategories = listOf(food),
        optionalExpanded = true, currencySymbol = "₹",
    )

    private fun show(holder: androidx.compose.runtime.MutableState<EditFormState>) {
        compose.setContent { HarnessForm(get = { holder.value }, set = { holder.value = it }) }
    }

    private fun showWithHelp(holder: androidx.compose.runtime.MutableState<EditFormState>, enabled: Set<HelpCategory>) {
        compose.setContent {
            CompositionLocalProvider(LocalEnabledHelpCategories provides enabled) {
                HarnessForm(get = { holder.value }, set = { holder.value = it })
            }
        }
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    // Refund row

    @Test
    fun refundRowGoesOffOnOffAndStaysVisible() {
        val h = mutableStateOf(expense())
        show(h)
        compose.onNodeWithTag("refundRow").assertExists().assertIsOff()
        compose.onNodeWithText("Save expense").assertExists()

        compose.onNodeWithTag("refundRow").performClick()
        compose.onNodeWithTag("refundRow").assertExists().assertIsOn()
        compose.onNodeWithText("Save refund").assertExists()

        compose.onNodeWithTag("refundRow").performClick()
        compose.onNodeWithTag("refundRow").assertExists().assertIsOff()
        compose.onNodeWithText("Save expense").assertExists()
    }

    @Test
    fun refundRowIsTheLastOptionalFieldAndOneSwitchForTalkBack() {
        val h = mutableStateOf(expense().copy(note = "Made-up note"))
        show(h)
        assertTrue(bounds("refundRow").top > bounds("note").bottom - 1f)
        compose.onNodeWithTag("refundRow").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        compose.onNodeWithText("This is a refund").assertExists()
    }

    @Test
    fun infoButtonOpensAndClosesTheHelpSheetWithoutTurningTheRefundOn() {
        val h = mutableStateOf(expense())
        show(h)
        compose.onNodeWithTag("helpSheetBody").assertDoesNotExist()
        compose.onNodeWithContentDescription("Help: Refunds").performClick()
        compose.onNodeWithTag("helpSheetBody").assertExists()
        compose.onNodeWithText("Money returned to you for a purchase. It increases the account balance and reduces spending in this group.").assertExists()
        compose.onNodeWithTag("refundRow").assertIsOff()
        assertEquals(false, h.value.isRefund)

        compose.onNodeWithTag("helpSheetClose").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("helpSheetBody").assertDoesNotExist()
        assertEquals(false, h.value.isRefund)
    }

    @Test
    fun refundHelpIconIsHiddenWhenFinancialConceptsHelpIsOff() {
        val h = mutableStateOf(expense())
        showWithHelp(h, HelpSelection.ALL - HelpCategory.FINANCIAL_CONCEPTS)
        compose.onNodeWithTag("refundRow").assertExists()
        compose.onNodeWithContentDescription("Help: Refunds").assertDoesNotExist()
    }

    @Test
    fun refundHelpIconIsShownWhenFinancialConceptsHelpIsOn() {
        val h = mutableStateOf(expense())
        showWithHelp(h, setOf(HelpCategory.FINANCIAL_CONCEPTS))
        compose.onNodeWithContentDescription("Help: Refunds").assertExists()
    }

    @Test
    fun savedRefundOpensOnWithAnEffectLineAndNoInfoButton() {
        val h = mutableStateOf(expense().copy(isRefund = true, amountText = "250", categoryId = 10))
        show(h)
        compose.onNodeWithTag("refundRow").assertIsOn()
        compose.onNodeWithContentDescription("Help: Refunds").assertDoesNotExist()
        compose.onNodeWithText("back to Cash and reduces spending in Groceries.", substring = true).assertExists()
        compose.onNodeWithText("Adds ", substring = true).assertExists()
    }

    @Test
    fun effectLineLeavesOutPartsNotChosenYet() {
        val h = mutableStateOf(expense().copy(isRefund = true, accountId = null))
        show(h)
        compose.onNodeWithText("Adds the amount back.").assertExists()
    }

    @Test
    fun noRefundRowOnAnExpenseFromABill() {
        val h = mutableStateOf(expense().copy(billId = 7))
        show(h)
        compose.onNodeWithTag("refundRow").assertDoesNotExist()
        compose.onNodeWithText("Created from a bill", substring = true).assertExists()
    }

    @Test
    fun billExpenseThatIsAlreadyARefundShowsTheRowSoItCanBeSwitchedOff() {
        val h = mutableStateOf(expense().copy(billId = 7, isRefund = true, initiallyRefund = true))
        show(h)
        compose.onNodeWithTag("refundRow").assertIsOn()
        compose.onNodeWithTag("refundRow").performClick()
        compose.onNodeWithTag("refundRow").assertIsOff()
    }

    @Test
    fun noRefundRowForIncomeOrTransfer() {
        val h = mutableStateOf(expense().copy(type = com.homebudget.app.domain.model.TransactionType.INCOME))
        show(h)
        compose.onNodeWithTag("refundRow").assertDoesNotExist()
    }

    // Tag chips

    @Test
    fun tagChipShowsItsActiveMemberCountAndThereIsNoSplitPreview() {
        val people = listOf("a", "b", "c").map { ExpensePerson(it, "Person $it", true) }
        val h = mutableStateOf(
            expense().copy(
                familyPeople = people,
                familyTags = listOf(ExpenseTag("t1", "Fam", true)),
                // The fourth link belongs to a member who is no longer active: not counted.
                familyTagLinks = listOf("a", "b", "c", "gone").map { ExpensePersonTag("t1", it) },
                selectedFamilyMemberUids = setOf("a", "b"),
                amountText = "300",
            )
        )
        show(h)
        compose.onNodeWithText("Fam (3)").assertExists()
        compose.onNodeWithText("Equal split preview", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Shares total", substring = true).assertDoesNotExist()
    }

    @Test
    fun removedMembersShareLineStays() {
        val h = mutableStateOf(
            expense().copy(
                familyPeople = listOf(ExpensePerson("a", "Person a", true)),
                selectedFamilyMemberUids = setOf("a", "gone"),
            )
        )
        show(h)
        compose.onNodeWithText("A removed member's share is kept on this entry.").assertExists()
    }

    // Closed month

    @Test
    fun closedMonthHidesTheBarAndMakesTheFormReadOnly() {
        val h = mutableStateOf(expense().copy(monthLocked = true, editingId = 4, payee = "Shop A"))
        show(h)
        compose.onNodeWithText("is closed", substring = true).assertExists()
        compose.onNodeWithTag("actionBar").assertDoesNotExist()
        compose.onNodeWithTag("save").assertDoesNotExist()
        compose.onNodeWithTag("delete").assertDoesNotExist()

        val reason = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, READ_ONLY_MONTH_CLOSED)
        compose.onNodeWithTag("amount").assert(reason)
        compose.onNodeWithTag("payee").assert(reason)
        compose.onNodeWithTag("category").assert(reason)

        compose.onNodeWithTag("category").performClick()
        compose.onNodeWithText("Choose category").assertDoesNotExist()
        compose.onNodeWithText("Income").assertIsNotEnabled()
        compose.onNodeWithTag("refundRow").assertIsNotEnabled()
    }

    @Test
    fun aNewEntryInAClosedMonthCanStillChangeItsDateButASavedOneCannot() {
        val h = mutableStateOf(expense().copy(monthLocked = true))
        show(h)
        val reason = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, READ_ONLY_MONTH_CLOSED)
        compose.onNodeWithTag("amount").assert(reason)
        compose.onNodeWithTag("date").assert(reason.not())
        compose.onNodeWithTag("date").performClick()
        compose.onNodeWithText("OK").assertExists()
        compose.onNodeWithText("Cancel").performClick()

        h.value = h.value.copy(editingId = 4)
        compose.waitForIdle()
        compose.onNodeWithTag("date").assert(reason)
        compose.onNodeWithTag("date").performClick()
        compose.onNodeWithText("OK").assertDoesNotExist()
    }

    // Amount field and the pickers

    @Test
    fun openingAPickerEndsTypingSoTheSumIsCommittedAndTheOperatorRowGoes() {
        val h = mutableStateOf(expense())
        show(h)
        compose.onNodeWithTag("amount").performClick()
        compose.onNodeWithTag("amount").performTextInput("10+2")
        compose.onNodeWithContentDescription("plus").assertExists()
        assertEquals("10+2", h.value.amountText)

        compose.onNodeWithTag("category").performClick()
        compose.waitForIdle()

        compose.runOnIdle { assertEquals("12", h.value.amountText) }
        compose.onNodeWithContentDescription("plus").assertDoesNotExist()
        compose.onNodeWithText("Choose category").assertExists()
    }

    @Test
    fun theResultSitsInsideTheFieldAndNothingMovesWhileTyping() {
        val h = mutableStateOf(expense())
        show(h)
        // The field is a pixel taller once focused (Material shows the prefix then); the result adds nothing more.
        compose.onNodeWithTag("amount").performClick()
        compose.waitForIdle()
        val amountBefore = bounds("amount")
        val categoryBefore = bounds("category")
        // Without a docked keyboard the operator row sits under the field while it has focus.
        val rowTop = bounds("operatorRowUnderField").top
        compose.onNodeWithTag("amount").performTextInput("300+50")
        compose.waitForIdle()

        val result = compose.onNode(hasText("= ", substring = true), useUnmergedTree = true)
        result.assertExists()
        val r = result.fetchSemanticsNode().boundsInRoot
        val during = bounds("amount")
        assertTrue("result inside the field", r.left >= during.left && r.right <= during.right && r.top >= during.top && r.bottom <= during.bottom)
        assertEquals("field height while typing", amountBefore.height, during.height, 0.5f)
        assertEquals("Category position while typing", categoryBefore.top, bounds("category").top, 0.5f)

        // Leaving the field commits the sum; the field is still the same size and Category takes the row's place.
        compose.onNodeWithTag("payee").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("350", h.value.amountText) }
        assertEquals("field height after leaving", amountBefore.height, bounds("amount").height, 0.5f)
        compose.onNodeWithTag("operatorRowUnderField").assertDoesNotExist()
        assertEquals("Category position after leaving", rowTop, bounds("category").top, 0.5f)
    }

    // Surviving recreation

    @Test
    fun categoryPanelWithATypedSearchStaysOpenAfterRecreation() {
        val h = mutableStateOf(expense())
        val tester = StateRestorationTester(compose)
        tester.setContent { HarnessForm(get = { h.value }, set = { h.value = it }) }
        compose.onNodeWithTag("category").performClick()
        compose.onNodeWithText("Choose category").assertExists()
        compose.onNodeWithContentDescription("Type to search").performClick()
        compose.onNodeWithText("Search categories").performTextInput("gro")
        compose.runOnIdle { assertEquals("gro", h.value.categoryQuery) }

        tester.emulateSavedInstanceStateRestore()

        // Still open, still in search mode (the title row is replaced by the search field while typing).
        compose.onNodeWithText("Search categories").assertExists()
        assertEquals("gro", h.value.categoryQuery)
    }

    @Test
    fun aTypedSumIsKeptAcrossRecreationAndCommittedWhenTheFieldLosesFocus() {
        val h = mutableStateOf(expense())
        val tester = StateRestorationTester(compose)
        tester.setContent { HarnessForm(get = { h.value }, set = { h.value = it }) }
        compose.onNodeWithTag("amount").performClick()
        compose.onNodeWithTag("amount").performTextInput("10+2")

        tester.emulateSavedInstanceStateRestore()

        // The field loses focus when the screen is recreated, so the sum is committed to its result. The
        // uncommitted sum itself survives in the saved state (see EditTransactionFormStateTest).
        assertEquals("12", h.value.amountText)
    }

    @Test
    fun discardDialogSurvivesRecreationAndKeepEditingClosesIt() {
        val tester = StateRestorationTester(compose)
        var left = 0
        tester.setContent {
            AppTheme {
                BackGuard(onBack = { BackDecision.ASK_DISCARD }, onLeave = { left++ }) { requestBack ->
                    Button(onClick = requestBack) { Text("Back") }
                }
            }
        }
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Discard changes?").assertExists()

        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Discard changes?").assertExists()

        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, left) }

        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle { assertEquals(1, left) }
    }

    @Test
    fun backLeavesAtOnceWhenNothingNeedsAsking() {
        var left = 0
        compose.setContent {
            AppTheme {
                BackGuard(onBack = { BackDecision.LEAVE }, onLeave = { left++ }) { requestBack ->
                    Button(onClick = requestBack) { Text("Back") }
                }
            }
        }
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, left) }
    }
}

package com.homebudget.app.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditLineState
import com.homebudget.app.ui.edit.SaveDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime

/** Item lines, the Missed item and Duplicate dialogs and the refund info icon on the Expense screen. Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class EditTransactionLinesComposeTest {

    @get:Rule val compose = createComposeRule()

    private val cash = Account(1, "Cash", AccountType.CASH)
    private val veg = Category(10, "Vegetables", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)
    private val dairy = Category(11, "Dairy", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)

    private fun expense() = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(cash), allCategories = listOf(veg, dairy),
        optionalExpanded = true, currencySymbol = "₹", amountText = "500",
    )

    private fun lines(vararg amounts: String) = amounts.mapIndexed { i, a ->
        EditLineState(uid = "u${i + 1}", item = "Item ${i + 1}", amountText = a, categoryId = 10)
    }

    private fun show(holder: MutableState<EditFormState>) {
        compose.setContent { HarnessForm(get = { holder.value }, set = { holder.value = it }) }
    }

    private fun text(t: String) = compose.onNodeWithText(t, substring = true)

    // Many lines: each card changes on its own

    @Test
    fun editingAndRemovingAmongManyLinesChangesTheRightLine() {
        val h = mutableStateOf(expense().copy(amountText = "40", lines = lines(*Array(40) { "1" })))
        show(h)

        compose.onNodeWithTag("line2Remove").performScrollTo().performClick()
        compose.onNodeWithTag("line2Item").performScrollTo().performTextReplacement("Renamed")

        compose.runOnIdle {
            assertEquals(39, h.value.lines.size)
            assertEquals("u3", h.value.lines[1].uid)
            assertEquals("Renamed", h.value.lines[1].item)
            assertEquals("Item 4", h.value.lines[2].item)
        }
        compose.onNodeWithTag("line2Item").assertTextContains("Renamed")
        compose.onNodeWithTag("line3Item").assertTextContains("Item 4")

        compose.onNodeWithTag("line39Amount").performScrollTo().performTextReplacement("2")
        compose.runOnIdle { assertEquals("2", h.value.lines.last().amountText) }
        compose.onNodeWithTag("linesFooter").performScrollTo()
        text("Lines match the total").assertExists()
    }

    // Add items and the reason line

    @Test
    fun addItemsShowsUnderGroupAndTurnsTheAmountIntoTheTotal() {
        val h = mutableStateOf(expense())
        show(h)
        compose.onNodeWithTag("addItems").assertExists()
        text("split into item lines").assertExists()
        compose.onNodeWithText("Amount").assertExists()

        compose.onNodeWithTag("addItems").performClick()
        compose.runOnIdle { assertEquals(1, h.value.lines.size) }
        compose.onNodeWithTag("addItems").assertDoesNotExist()
        compose.onNodeWithTag("category").assertDoesNotExist()
        compose.onNodeWithText("Total").assertExists()
    }

    @Test
    fun reasonLineReplacesAddItemsWhenRefundOrRepeatIsOn() {
        val reason = "Item lines aren't available for repeating entries or refunds."
        val refund = mutableStateOf(expense().copy(isRefund = true))
        show(refund)
        compose.onNodeWithText(reason).assertExists()
        compose.onNodeWithTag("addItems").assertDoesNotExist()
    }

    @Test
    fun reasonLineShowsForARepeatAndARule() {
        val reason = "Item lines aren't available for repeating entries or refunds."
        val rule = mutableStateOf(expense().copy(repeat = RepeatOption.MONTHLY, recurringId = 3))
        show(rule)
        compose.onNodeWithText(reason).assertExists()
        compose.onNodeWithTag("addItems").assertDoesNotExist()
    }

    @Test
    fun aBillExpenseShowsNeitherTheButtonNorTheReason() {
        val h = mutableStateOf(expense().copy(billId = 7))
        show(h)
        compose.onNodeWithTag("addItems").assertDoesNotExist()
        compose.onNodeWithTag("linesUnavailable").assertDoesNotExist()
    }

    @Test
    fun hiddenLinesLetTheGroupFieldShowAgain() {
        val h = mutableStateOf(expense().copy(lines = lines("500"), isRefund = true))
        show(h)
        compose.onNodeWithTag("category").assertExists()
        compose.onNodeWithTag("itemLines").assertDoesNotExist()
        compose.onNodeWithText("Amount").assertExists()
    }

    @Test
    fun addItemsIsAFullWidthButtonTappableUpToItsEdges() {
        val h = mutableStateOf(expense())
        show(h)
        val button = compose.onNodeWithTag("addItems")
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val width = button.fetchSemanticsNode().boundsInRoot.width
        val field = compose.onNodeWithTag("category").fetchSemanticsNode().boundsInRoot.width
        assertEquals("as wide as the fields", field, width, 1f)

        button.performTouchInput { click(Offset(4f, centerY)) }
        compose.runOnIdle { assertEquals(1, h.value.lines.size) }
    }

    @Test
    fun addItemsIsTappableAtItsFarEdgeToo() {
        val h = mutableStateOf(expense())
        show(h)
        compose.onNodeWithTag("addItems").performTouchInput { click(Offset(width - 4f, centerY)) }
        compose.runOnIdle { assertEquals(1, h.value.lines.size) }
    }

    // Lines

    @Test
    fun zeroLinesShowsAddItemsAndNoAddLine() {
        val h = mutableStateOf(expense())
        show(h)
        compose.onNodeWithTag("addItems").assertExists()
        compose.onNodeWithTag("addLine").assertDoesNotExist()
    }

    @Test
    fun addLineIsAFullWidthButtonWithOneOrManyLines() {
        val h = mutableStateOf(expense().copy(lines = lines("500")))
        show(h)
        for (count in listOf(1, 5)) {
            h.value = h.value.copy(lines = lines(*Array(count) { "100" }))
            compose.waitForIdle()
            val button = compose.onNodeWithTag("addLine")
            button.performScrollTo().assertIsEnabled().assertTextEquals("Add line")
            val width = button.fetchSemanticsNode().boundsInRoot.width
            val all = compose.onNodeWithTag("itemLines").fetchSemanticsNode().boundsInRoot.width
            assertEquals("full width with $count lines", all, width, 1f)
        }
    }

    @Test
    fun linesHaveNumberedLabelsAndRemoveButtons() {
        val h = mutableStateOf(expense().copy(lines = lines("300", "200")))
        show(h)
        text("Items · 2 lines").assertExists()
        for (n in 1..2) {
            compose.onNodeWithContentDescription("Line $n item").assertExists()
            compose.onNodeWithContentDescription("Line $n amount").assertExists()
            compose.onNodeWithContentDescription("Line $n group").assertExists()
            compose.onNodeWithContentDescription("Remove line $n").assertExists()
        }
        compose.onNodeWithContentDescription("Remove line 2").performClick()
        compose.runOnIdle { assertEquals(listOf("u1"), h.value.lines.map { it.uid }) }
    }

    @Test
    fun oneLineSaysOneLineAndAnAppAddedLineIsLabelled() {
        val h = mutableStateOf(expense().copy(lines = listOf(EditLineState("u1", item = "Missed item", amountText = "500", categoryId = 10, systemAdded = true))))
        show(h)
        text("Items · 1 line").assertExists()
        compose.onNodeWithText("Items · 1 lines").assertDoesNotExist()
        compose.onNodeWithText("Added by the app").assertExists()
    }

    @Test
    fun addLineAddsOneAndIsDisabledAtTheLimit() {
        val h = mutableStateOf(expense().copy(lines = lines("500")))
        show(h)
        compose.onNodeWithTag("addLine").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(2, h.value.lines.size) }

        h.value = h.value.copy(lines = (1..200).map { EditLineState("x$it", amountText = "1", categoryId = 10) })
        compose.waitForIdle()
        compose.onNodeWithTag("addLine").assertIsNotEnabled()
    }

    @Test
    fun aLinesInactiveGroupIsShownWithItsName() {
        val old = Category(12, "Old", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32, active = false)
        val h = mutableStateOf(
            expense().copy(
                allCategories = listOf(veg, dairy, old),
                lines = listOf(EditLineState("u1", amountText = "500", categoryId = 12)),
            ),
        )
        show(h)
        text("Old (inactive)").assertExists()
    }

    @Test
    fun lineErrorsShowOnTheLine() {
        val h = mutableStateOf(expense().copy(lines = lines("500"), lineErrors = mapOf("u1" to "Line 1: pick a group")))
        show(h)
        compose.onNodeWithText("Line 1: pick a group").assertExists()
    }

    @Test
    fun aClosedMonthMakesLinesReadOnly() {
        val h = mutableStateOf(expense().copy(lines = lines("500"), monthLocked = true, editingId = 4))
        show(h)
        compose.onNodeWithTag("addLine").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove line 1").assertDoesNotExist()
        compose.onNodeWithTag("addItems").assertDoesNotExist()
    }

    @Test
    fun aClosedMonthHidesAddItems() {
        val h = mutableStateOf(expense().copy(monthLocked = true, editingId = 4))
        show(h)
        compose.onNodeWithTag("addItems").assertDoesNotExist()
    }

    // Footer

    @Test
    fun footerSaysLessMoreOrMatch() {
        val h = mutableStateOf(expense().copy(lines = lines("300", "180")))
        show(h)
        text("Lines ₹480.00").assertExists()
        text("₹20.00 less than the total").assertExists()

        h.value = h.value.copy(lines = lines("300", "235"))
        compose.waitForIdle()
        text("₹35.00 more than the total").assertExists()

        h.value = h.value.copy(lines = lines("300", "200"))
        compose.waitForIdle()
        text("✓ Lines match the total").assertExists()

        h.value = h.value.copy(amountText = "")
        compose.waitForIdle()
        text("Lines ₹500.00").assertExists()
        compose.onNodeWithText("Lines match", substring = true).assertDoesNotExist()
    }

    // Missed item dialog

    @Test
    fun missedItemDialogNamesTheDifferenceGroupAndReason() {
        val h = mutableStateOf(expense().copy(lines = lines("300", "180"), pendingDialog = SaveDialog.MISSED_ITEM))
        show(h)
        compose.onNodeWithText("Add a Missed item?").assertExists()
        compose.onNodeWithText("The lines are ₹20.00 less than the total of ₹500.00.").assertExists()
        compose.onNodeWithText("Add a Missed item line of ₹20.00 in Vegetables (the group with the most lines)?").assertExists()
        compose.onNodeWithTag("missedAddAndSave").assertExists()
        compose.onNodeWithTag("missedAdd").assertExists()
        compose.onNodeWithTag("missedCancel").performClick()
        compose.runOnIdle { assertEquals(null, h.value.pendingDialog) }
    }

    @Test
    fun missedItemDialogReasonForTiedGroups() {
        val tied = listOf(
            EditLineState("a", amountText = "100", categoryId = 10), EditLineState("b", amountText = "100", categoryId = 11),
            EditLineState("c", amountText = "100", categoryId = 10), EditLineState("d", amountText = "100", categoryId = 11),
        )
        val h = mutableStateOf(expense().copy(lines = tied, pendingDialog = SaveDialog.MISSED_ITEM))
        show(h)
        text("(tied for most lines; its first line comes first)?").assertExists()
    }

    @Test
    fun overDialogShowsTheSumAndTheChoices() {
        val h = mutableStateOf(expense().copy(lines = lines("300", "235"), pendingDialog = SaveDialog.MISSED_ITEM))
        show(h)
        compose.onNodeWithText("Lines are more than the total").assertExists()
        compose.onNodeWithText("The lines are ₹35.00 more than the total of ₹500.00 (lines ₹535.00).").assertExists()
        compose.onNodeWithText("Use the lines' total").assertExists()
        compose.onNodeWithText("Cancel").assertExists()
    }

    @Test
    fun aStaleMissedItemDialogClosesItself() {
        val h = mutableStateOf(expense().copy(lines = lines("500"), pendingDialog = SaveDialog.MISSED_ITEM))
        show(h)
        compose.waitForIdle()
        compose.onNodeWithText("Add a Missed item?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(null, h.value.pendingDialog) }
    }

    // Duplicate dialog

    @Test
    fun duplicateDialogNamesTheTypeDateAndTimeAndSurvivesRotation() {
        val h = mutableStateOf(
            expense().copy(
                date = LocalDate.of(2026, 11, 20), time = LocalTime.of(9, 5), pendingDialog = SaveDialog.DUPLICATE, duplicateOfId = 4,
            ),
        )
        val tester = StateRestorationTester(compose)
        tester.setContent { HarnessForm(get = { h.value }, set = { h.value = it }) }
        val date = LocalDate.of(2026, 11, 20).format(com.homebudget.app.ui.common.DateFormats.date)
        val time = LocalTime.of(9, 5).format(com.homebudget.app.ui.common.DateFormats.time)
        val title = "Duplicate this expense on $date at $time?"
        compose.onNodeWithText(title).assertExists()

        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(title).assertExists()

        compose.onNodeWithTag("duplicateCancel").performClick()
        compose.onNodeWithText(title).assertDoesNotExist()
    }

    @Test
    fun duplicateDialogSaysIncomeForAnIncome() {
        val h = mutableStateOf(expense().copy(type = com.homebudget.app.domain.model.TransactionType.INCOME, pendingDialog = SaveDialog.DUPLICATE))
        show(h)
        text("Duplicate this income on").assertExists()
    }

    // Refund info icon

    @Test
    fun aboutRefundsIconIsCentredOnTheTitleAndClearOfTheNote() {
        show(mutableStateOf(expense().copy(lines = lines("500"))))
        assertRefundIconOnTheTitleLine()
    }

    @Test
    @Config(qualifiers = "w320dp-h1600dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text sizes, so a large font really is large
    fun aboutRefundsIconStaysOnTheTitleLineAtALargeFont() {
        RuntimeEnvironment.setFontScale(2f)
        show(mutableStateOf(expense().copy(lines = lines("500"))))
        compose.onNodeWithTag("refundRow").performScrollTo()
        assertRefundIconOnTheTitleLine()
    }

    private fun assertRefundIconOnTheTitleLine() {
        compose.waitForIdle()
        val title = compose.onNodeWithText("This is a refund", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val note = compose.onNodeWithTag("refundBlockedNote", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val icon = compose.onNodeWithContentDescription("Help: Refunds").fetchSemanticsNode().boundsInRoot
        assertEquals("icon centred on the title", title.center.y, icon.center.y, 1f)
        assertTrue("icon clear of the note: icon=$icon note=$note", !icon.overlaps(note))
        assertTrue("icon after the title", icon.left >= title.right - 1f)
    }

    @Test
    fun aboutRefundsIconSitsAfterTheTitleAndDoesNotToggleTheSwitch() {
        val h = mutableStateOf(expense())
        show(h)
        val title = compose.onNodeWithText("This is a refund", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val icon = compose.onNodeWithContentDescription("Help: Refunds").fetchSemanticsNode().boundsInRoot
        assertTrue("icon right after the title", icon.left >= title.right - 1f && icon.left - title.right < 24f)
        assertTrue("48 dp target", icon.width >= 47f && icon.height >= 47f)

        compose.onNodeWithContentDescription("Help: Refunds").performClick()
        // The explanation is the shared help sheet now; its text is the old inline text, unchanged.
        compose.onNodeWithTag("helpSheetBody").assertExists()
        compose.onNodeWithText("Money returned to you for a purchase. It increases the account balance and reduces spending in this group.").assertExists()
        compose.onNodeWithTag("refundRow").assertIsOff()
        assertEquals(false, h.value.isRefund)
    }
}

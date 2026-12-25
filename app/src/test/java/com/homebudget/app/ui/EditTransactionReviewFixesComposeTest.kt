package com.homebudget.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.BackGuardWithDuplicate
import com.homebudget.app.ui.common.rememberAmountInputController
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditLineState
import com.homebudget.app.ui.edit.REMOVE_ITEM_LINES_FIRST
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Duplicate asks before dropping edits, read-only amounts get no operator row, Refund and Repeat wait for item lines. Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class EditTransactionReviewFixesComposeTest {

    @get:Rule val compose = createComposeRule()

    private val cash = Account(1, "Cash", AccountType.CASH)
    private val veg = Category(10, "Vegetables", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)

    // F1-1 Duplicate

    private var duplicated = 0
    private var left = 0

    private fun showGuard(decision: BackDecision, canDuplicate: () -> Boolean = { true }) {
        duplicated = 0
        left = 0
        compose.setContent {
            AppTheme {
                val note by remember { mutableStateOf("Typed note") }
                BackGuardWithDuplicate(
                    onBack = { decision }, onLeave = { left++ }, onDuplicate = { duplicated++ }, canDuplicate = canDuplicate,
                ) { _, requestDuplicate ->
                    Column {
                        Text(note)
                        Button(onClick = requestDuplicate) { Text("Duplicate") }
                    }
                }
            }
        }
    }

    @Test
    fun duplicateAsksFirstAndKeepEditingStaysWithoutCopying() {
        showGuard(BackDecision.ASK_DISCARD)
        compose.onNodeWithText("Duplicate").performClick()
        compose.onNodeWithText("Discard changes?").assertExists()
        compose.runOnIdle { assertEquals(0, duplicated) }

        compose.onNodeWithTag("keepEditing").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.onNodeWithText("Typed note").assertExists()
        compose.runOnIdle { assertEquals(0, duplicated); assertEquals(0, left) }
    }

    @Test
    fun discardOpensTheCopyAndDoesNotJustLeave() {
        showGuard(BackDecision.ASK_DISCARD)
        compose.onNodeWithText("Duplicate").performClick()
        compose.onNodeWithTag("discard").performClick()
        compose.runOnIdle { assertEquals(1, duplicated); assertEquals(0, left) }
    }

    @Test
    fun discardFromDuplicateIsIgnoredWhileTheFormIsLoadingAndWorksOnceLoaded() {
        var loading = true
        showGuard(BackDecision.ASK_DISCARD, canDuplicate = { !loading })
        compose.onNodeWithText("Duplicate").performClick()
        compose.onNodeWithTag("discard").performClick()
        compose.onNodeWithText("Discard changes?").assertExists()
        compose.runOnIdle { assertEquals(0, duplicated); assertEquals(0, left) }

        loading = false
        compose.onNodeWithTag("discard").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, duplicated); assertEquals(0, left) }
    }

    @Test
    fun anUntouchedFormDuplicatesAtOnce() {
        showGuard(BackDecision.LEAVE)
        compose.onNodeWithText("Duplicate").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, duplicated) }
    }

    // F1-2 read-only amount

    @Test
    fun aReadOnlyAmountFieldShowsNoOperatorRow() {
        compose.setContent {
            val controller = rememberAmountInputController()
            AppTheme {
                Column {
                    AmountField(
                        value = "5", onValueChange = {}, onCommit = {}, label = "Total", prefix = "R", error = null, preview = null,
                        decimalKeyboard = true, controller = controller, testTag = "ro", readOnly = true,
                    )
                    AmountOperatorRow(controller)
                }
            }
        }
        compose.onNodeWithTag("ro").performClick()
        compose.onNodeWithContentDescription("plus").assertDoesNotExist()
    }

    // F1-4 Refund and Repeat

    private fun withLines() = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(cash), allCategories = listOf(veg),
        optionalExpanded = true, currencySymbol = "R", amountText = "500",
        lines = listOf(EditLineState(uid = "u1", item = "Item 1", amountText = "500", categoryId = 10)),
    )

    @Test
    fun refundAndRepeatAreDisabledWithAnExplanationWhileItemLinesExist() {
        val h = mutableStateOf(withLines())
        compose.setContent { HarnessForm(get = { h.value }, set = { h.value = it }) }

        compose.onNodeWithTag("refundRow").assertIsNotEnabled()
        compose.onNodeWithTag("refundBlockedNote", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("repeatBlockedNote").assertExists()
        // The Repeat field can't be tapped and says why.
        compose.onNodeWithTag("repeat").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        compose.onNodeWithTag("repeat").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, REMOVE_ITEM_LINES_FIRST))

        compose.onNodeWithTag("line1Remove").performClick()

        compose.onNodeWithTag("refundRow").assertIsEnabled()
        compose.onNodeWithTag("refundBlockedNote", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("repeatBlockedNote").assertDoesNotExist()
        compose.onNodeWithTag("repeat").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }
}

package com.homebudget.app.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditLineState
import com.homebudget.app.ui.edit.READ_ONLY_MONTH_CLOSED
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The closed-date notice on an editable entry, and the item lines' amounts and group names. Made-up data. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2400dp")
class EditTransactionBugFixesComposeTest {
    @get:Rule val compose = createComposeRule()

    private val veg = Category(10, "Vegetables", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)
    private val old = Category(12, "Old", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32, active = false)

    private fun expense() = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(Account(1, "Cash", AccountType.CASH)),
        allCategories = listOf(veg, old), currencySymbol = "₹", amountText = "200",
    )

    private fun show(state: EditFormState) {
        val holder = mutableStateOf(state)
        compose.setContent { HarnessForm(get = { holder.value }, set = { holder.value = it }) }
    }

    @Test
    fun aClosedDateOnAnEditableEntryShowsTheNoticeAndKeepsTheFormAndSave() {
        show(expense().copy(editingId = 4, categoryId = 10, dateMonthClosed = true))
        compose.onNodeWithText("is closed", substring = true).assertExists()
        compose.onNodeWithTag("save").assertExists()
        val readOnly = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, READ_ONLY_MONTH_CLOSED)
        compose.onNodeWithTag("date").assert(readOnly.not())
        compose.onNodeWithTag("amount").assert(readOnly.not())
    }

    @Test
    fun linesShowTheirGroupNamesAndAFooterThatAddsEveryKindOfAmount() {
        show(
            expense().copy(
                lines = listOf(
                    EditLineState(uid = "u1", amountText = "0.125×400", categoryId = 10, quantityMilli = 125),
                    EditLineState(uid = "u2", amountText = "100+50", categoryId = 12),
                ),
            ),
        )
        compose.onNodeWithText("Vegetables").assertExists()
        compose.onNodeWithText("Old (inactive)").assertExists()
        compose.onNodeWithText("Lines ₹200.00").assertExists()
        compose.onNodeWithText("✓ Lines match the total").assertExists()
        compose.onNodeWithText("decimal", substring = true).assertDoesNotExist()
    }
}

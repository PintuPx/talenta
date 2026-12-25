package com.homebudget.app.ui.edit

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.HarnessForm
import com.homebudget.app.ui.common.LineStock
import com.homebudget.app.ui.common.LineStockUi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The date of an open expense moved into a closed month and back (B16 Acceptance 57). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class ClosedMonthStockPartComposeTest {
    @get:Rule val compose = createComposeRule()

    private val form = mutableStateOf(
        EditFormState(
            loading = false, accountId = 1, allAccounts = listOf(Account(1, "Cash", AccountType.CASH)),
            allCategories = listOf(Category(10, "Pantry", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32, trackStock = true)),
            currencySymbol = "₹", amountText = "100",
            lines = listOf(EditLineState(uid = "u1", item = "Rice", amountText = "100", categoryId = 10)),
            stock = LineStockUi(
                marks = mapOf("u1" to StockMark("rice", "Fake rice", checkQuantity = false)),
                parts = mapOf("u1" to LineStock.Linked("Fake rice", checkQuantity = false)),
            ),
        ),
    )

    private fun monthClosed(closed: Boolean) = compose.runOnIdle { form.value = form.value.copy(dateMonthClosed = closed) }
    private fun openMark() = compose.onNodeWithContentDescription("Stock: Fake rice. Opens item details")

    @Test
    fun theMarkOnlyInformsWhileTheDateIsInAClosedMonth() {
        compose.setContent { HarnessForm(get = { form.value }, set = { form.value = it }) }
        openMark().performScrollTo().assertHasClickAction()
        monthClosed(true)
        openMark().assertDoesNotExist()
        compose.onNodeWithContentDescription("Stock: Fake rice").performScrollTo().assertHasNoClickAction()
        monthClosed(false)
        openMark().performScrollTo().assertHasClickAction()
    }

    @Test
    fun theItemSheetOffersNoStockChoiceWhileTheDateIsInAClosedMonth() {
        compose.setContent { HarnessForm(get = { form.value }, set = { form.value = it }) }
        monthClosed(true)
        compose.onNodeWithTag("line1ItemDetails").performScrollTo().performClick()
        // In the sheet, and as the mark on the line behind it.
        compose.onAllNodesWithText("Stock: Fake rice").assertCountEquals(2)
        compose.onNodeWithText("Choose another item").assertDoesNotExist()
        monthClosed(false)
        compose.onNodeWithText("Choose another item").assertExists()
        compose.onNodeWithText("Added to Fake rice when you save").assertExists()
    }
}

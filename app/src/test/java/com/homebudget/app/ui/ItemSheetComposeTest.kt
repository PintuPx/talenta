package com.homebudget.app.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditLineState
import com.homebudget.app.ui.edit.EditTransactionForm
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The item icon, the item sheet and the quantity label on lines of the Expense screen. Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class ItemSheetComposeTest {

    @get:Rule val compose = createComposeRule()

    private val cash = Account(1, "Cash", AccountType.CASH)
    private val veg = Category(10, "Vegetables", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)

    private fun form(vararg lines: EditLineState) = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(cash), allCategories = listOf(veg),
        optionalExpanded = true, currencySymbol = "₹", amountText = "500", lines = lines.toList(),
    )

    private fun line(n: Int, amount: String, quantityMilli: Long? = null, unit: String? = null) =
        EditLineState(uid = "u$n", item = "Item $n", amountText = amount, categoryId = 10, quantityMilli = quantityMilli, unit = unit)

    private fun show(holder: MutableState<EditFormState>) {
        compose.setContent {
            AppTheme {
                val actions = harnessActions(get = { holder.value }, set = { holder.value = it }).copy(
                    onApplyItemSheet = { uid, result ->
                        val s = holder.value
                        holder.value = s.copy(
                            lines = s.lines.map {
                                if (it.uid == uid) it.copy(amountText = result.amountText, quantityMilli = result.quantityMilli, unit = result.unit) else it
                            },
                        )
                    },
                )
                EditTransactionForm(state = holder.value, actions = actions)
            }
        }
    }

    @Test
    fun everyLineHasAnItemIconWithItsOwnTalkBackLabel() {
        show(mutableStateOf(form(line(1, "150"), line(2, "80"))))
        compose.onNodeWithContentDescription("Item details for line 1").assertExists()
        compose.onNodeWithContentDescription("Item details for line 2").assertExists()
    }

    @Test
    fun aLineWithAQuantityShowsTheSuffixNextToItsAmount() {
        show(mutableStateOf(form(line(1, "150", 5_000, "PCS"), line(2, "189", 2_100, null), line(3, "40"))))
        compose.onNodeWithTag("line1Quantity").assertExists()
        compose.onNodeWithText("· 5 pcs").assertExists()
        compose.onNodeWithText("· 2.1").assertExists()
        compose.onNodeWithTag("line3Quantity").assertDoesNotExist()
    }

    @Test
    fun theIconOpensTheSheetWithItsFieldsAndTheEquation() {
        show(mutableStateOf(form(line(1, "82.5", 2_500, "KG"))))
        compose.onNodeWithContentDescription("Item details for line 1").performClick()

        compose.onNodeWithText("Item 1 · line 1").assertIsDisplayed()
        compose.onNodeWithTag("itemSheetQuantity").assertExists()
        compose.onNodeWithText("Rate (per kg)").assertExists()
        compose.onNodeWithText("Amount (what you paid)").assertExists()
        compose.onNodeWithTag("itemSheetUnit_PCS").assertExists()
        compose.onNodeWithTag("itemSheetUnit_PACK").assertExists()
        compose.onNodeWithTag("itemSheetUnit_KG").assertExists()
        compose.onNodeWithTag("itemSheetUnit_G").assertExists()
        compose.onNodeWithTag("itemSheetUnit_L").assertExists()
        compose.onNodeWithTag("itemSheetUnit_ML").assertExists()
        compose.onNodeWithTag("itemSheetEquation").assertExists()
        compose.onNodeWithText("2.5 × ₹33.00 = ₹82.50").assertExists()
        compose.onNodeWithText("Clear quantity").assertExists()
        compose.onNodeWithText("Done").assertExists()
    }

    @Test
    fun aLineWithoutAnItemNameIsTitledItem() {
        show(mutableStateOf(form(line(1, "150").copy(item = ""))))
        compose.onNodeWithContentDescription("Item details for line 1").performClick()
        compose.onNodeWithText("Item · line 1").assertExists()
    }

    @Test
    fun aNewQuantityChangesTheAmountAndDoneAppliesIt() {
        val h = mutableStateOf(form(line(1, "82.5", 2_500, "KG")))
        show(h)
        compose.onNodeWithContentDescription("Item details for line 1").performClick()

        compose.onNodeWithTag("itemSheetQuantity").performTextReplacement("3")
        compose.onNodeWithText("3 × ₹33.00 = ₹99.00").assertExists()
        // The form is untouched until Done.
        compose.runOnIdle { assertEquals("82.5", h.value.lines[0].amountText) }

        compose.onNodeWithTag("itemSheetDone").performClick()
        compose.runOnIdle {
            val l = h.value.lines[0]
            assertEquals("99", l.amountText)
            assertEquals(3_000L, l.quantityMilli)
            assertEquals("KG", l.unit)
        }
        compose.onNodeWithTag("itemSheet").assertDoesNotExist()
    }

    @Test
    fun clearQuantityThenDoneKeepsTheAmountAndDropsQuantityAndUnit() {
        val h = mutableStateOf(form(line(1, "150", 5_000, "PCS")))
        show(h)
        compose.onNodeWithContentDescription("Item details for line 1").performClick()

        compose.onNodeWithTag("itemSheetClear").performClick()
        compose.onNodeWithTag("itemSheetDone").performClick()

        compose.runOnIdle {
            val l = h.value.lines[0]
            assertEquals("150", l.amountText)
            assertNull(l.quantityMilli)
            assertNull(l.unit)
        }
    }

    @Test
    fun aQuantityTheUnitDoesNotAllowShowsItsMessageAndDisablesDone() {
        show(mutableStateOf(form(line(1, "150", 5_000, "PCS"))))
        compose.onNodeWithContentDescription("Item details for line 1").performClick()

        compose.onNodeWithTag("itemSheetQuantity").performTextReplacement("2.5")
        compose.onNodeWithText("pcs needs a whole number").assertExists()
        compose.onNodeWithTag("itemSheetDone").assertIsNotEnabled()

        compose.onNodeWithTag("itemSheetQuantity").performTextReplacement("0")
        compose.onNodeWithText("Use a quantity above 0, up to 3 decimals").assertExists()
    }

    @Test
    fun aClosedMonthShowsTheSheetReadOnlyWithoutDoneOrClear() {
        val h = mutableStateOf(form(line(1, "150", 5_000, "PCS")).copy(editingId = 5, monthLocked = true))
        show(h)
        compose.onNodeWithContentDescription("Item details for line 1").performClick()

        compose.onNodeWithTag("itemSheetClose").assertExists()
        compose.onNodeWithTag("itemSheetDone").assertDoesNotExist()
        compose.onNodeWithTag("itemSheetClear").assertDoesNotExist()
    }
}

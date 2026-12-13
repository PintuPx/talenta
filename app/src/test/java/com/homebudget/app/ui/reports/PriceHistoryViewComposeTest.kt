package com.homebudget.app.ui.reports

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.report.ItemPriceHistory
import com.homebudget.app.domain.report.PriceHistory
import com.homebudget.app.domain.report.PurchaseSource
import com.homebudget.app.domain.report.PurchasedLine
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Item prices: price per unit, the purchase list and the Open bill / Open expense buttons. Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class PriceHistoryViewComposeTest {

    @get:Rule val compose = createComposeRule()

    private val money = MoneyFormatter(MoneyFormatter.DEFAULT_CURRENCY)
    private val nov10 = LocalDate.of(2026, 11, 10)
    private val nov18 = LocalDate.of(2026, 11, 18)

    private fun sugar(): ItemPriceHistory = PriceHistory.build(
        listOf(
            PurchasedLine("Sugar", 9_000, nov10, "Corner Shop", 2_000, "KG", PurchaseSource.Expense(41)),
            PurchasedLine("Sugar", 9_600, nov18, "Fresh Mart", 2_000, "KG", PurchaseSource.Bill(7)),
        ),
    ).single()

    private fun show(item: ItemPriceHistory, selected: Int? = null, opened: MutableList<PurchaseSource?> = mutableListOf()) {
        compose.setContent {
            AppTheme {
                LazyColumn { priceHistoryItems(item, selected, onSelect = {}, onOpenPurchase = { opened += it }) }
            }
        }
    }

    @Test
    fun theHeaderSaysWhatThePriceIsPer() {
        show(sugar())
        compose.onNodeWithText("Sugar · per kg").assertExists()
        assertEquals("Sugar · per kg", itemTitle(sugar()))
    }

    @Test
    fun aHistoryWithNoUnitHasNoSuffix() {
        val rice = PriceHistory.build(listOf(PurchasedLine("Rice", 5_000, nov10, "Corner Shop"))).single()
        assertEquals("Rice", itemTitle(rice))
        show(rice)
        compose.onNodeWithText("Rice").assertExists()
        assertNull(priceUnitLabel(rice.unit))
    }

    @Test
    fun unitLabelsAreInPlainWords() {
        assertEquals("kg", priceUnitLabel(com.homebudget.app.domain.inventory.StockUnit.KG))
        assertEquals("L", priceUnitLabel(com.homebudget.app.domain.inventory.StockUnit.L))
        assertEquals("pc", priceUnitLabel(com.homebudget.app.domain.inventory.StockUnit.PCS))
        assertEquals("pack", priceUnitLabel(com.homebudget.app.domain.inventory.StockUnit.PACK))
    }

    @Test
    fun theExplanationUsesPlainWordsAboutPricePerUnit() {
        show(sugar())
        compose.onNodeWithText("Price per kg, L, pc or pack (g and ml count per kg and L). Lines without a quantity count as 1.").assertExists()
    }

    @Test
    fun purchasesAreListedNewestFirstWithShopAmountLineAndQuantity() {
        show(sugar())
        compose.onNodeWithText("Purchases").assertExists()
        compose.onAllNodesWithText("\"Sugar\" · 2 kg", useUnmergedTree = true).assertCountEquals(2)
        // Points are oldest first, so index 1 (18 Nov) is listed above index 0 (10 Nov).
        val newest = compose.onNodeWithTag("purchase1").fetchSemanticsNode().positionInRoot.y
        val oldest = compose.onNodeWithTag("purchase0").fetchSemanticsNode().positionInRoot.y
        assertTrue(newest < oldest)
    }

    @Test
    fun aLongPurchaseHistoryComposesOnlyTheRowsOnScreen() {
        val lines = (0 until 300).map {
            PurchasedLine("Sugar", 9_000, nov10.minusDays(it.toLong()), "Corner Shop", 2_000, "KG", PurchaseSource.Expense(41))
        }
        show(PriceHistory.build(lines).single())

        // Index 299 is the newest and on screen; index 0 is the oldest, far below it.
        compose.onNodeWithTag("purchase299").assertExists()
        compose.onNodeWithTag("purchase0").assertDoesNotExist()
    }

    @Test
    fun aPurchaseRowCanBeOpenedAndSaysSoForTalkBack() {
        val opened = mutableListOf<PurchaseSource?>()
        show(sugar(), opened = opened)

        val bill = "Open bill from Fresh Mart, ${nov18.format(DateFormats.date)}, ${money.format(9_600)}"
        compose.onNodeWithContentDescription(bill).performClick()
        val expense = "Open expense from Corner Shop, ${nov10.format(DateFormats.date)}, ${money.format(9_000)}"
        compose.onNodeWithContentDescription(expense).performClick()

        assertEquals(listOf<PurchaseSource?>(PurchaseSource.Bill(7), PurchaseSource.Expense(41)), opened)
    }

    @Test
    fun theSelectedPointShowsOpenBillOrOpenExpense() {
        val opened = mutableListOf<PurchaseSource?>()
        show(sugar(), selected = 1, opened = opened)
        compose.onNodeWithText("Open bill").performClick()
        assertEquals(listOf<PurchaseSource?>(PurchaseSource.Bill(7)), opened)
        compose.onNodeWithText("Open expense").assertDoesNotExist()
    }

    @Test
    fun theSelectedExpensePurchaseShowsOpenExpense() {
        show(sugar(), selected = 0)
        compose.onNodeWithText("Open expense").assertExists()
        compose.onNodeWithText("Open bill").assertDoesNotExist()
    }

    @Test
    fun aPurchaseWithoutASourceCannotBeOpened() {
        val item = PriceHistory.build(listOf(PurchasedLine("Rice", 5_000, nov10, "Corner Shop"))).single()
        show(item, selected = 0)
        compose.onNodeWithText("Open bill").assertDoesNotExist()
        compose.onNodeWithText("Open expense").assertDoesNotExist()
        assertNull(purchaseOpenDescription(item.points[0]) { money.format(it) })
    }

    @Test
    fun theOpenDescriptionLeavesOutAMissingShop() {
        val p = PriceHistory.build(listOf(PurchasedLine("Rice", 5_000, nov10, "", source = PurchaseSource.Bill(3)))).single().points[0]
        assertEquals("Open bill, ${nov10.format(DateFormats.date)}, ${money.format(5_000)}", purchaseOpenDescription(p) { money.format(it) })
    }
}

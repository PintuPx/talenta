package com.homebudget.app.ui.stock

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.Forecast
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.StockActivity
import com.homebudget.app.domain.inventory.StockActivityKind
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockItemRef
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.inventory.Suggestion
import com.homebudget.app.domain.inventory.UseRate
import com.homebudget.app.domain.report.PurchaseSource
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import com.homebudget.app.ui.household.stockItem
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The item page and its dialogs (B16 Acceptance 16 to 23, 48). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class StockItemScreenComposeTest : HouseholdComposeTestBase() {
    private val listOpened = mutableListOf<String>()
    private val purchasesOpened = mutableListOf<PurchaseSource>()
    private var backs = 0
    private val counted = LocalDate.of(2026, 12, 10).atTime(9, 0)

    private fun itemModel(item: StockItemDetails): StockItemViewModel {
        stock.put(item)
        val handle = SavedStateHandle(mapOf("uid" to item.ref.uid))
        return track(StockItemViewModel(stock, shopping, categories, messages, space, today, handle))
    }

    private fun showItem(item: StockItemDetails = stockItem("rice"), fontScale: Float = 1f): StockItemViewModel {
        val vm = itemModel(item)
        show(fontScale) {
            StockItemScreen(
                onBack = { backs++ }, onOpenListItem = { listOpened += it }, onOpenPurchase = { purchasesOpened += it }, vm = vm,
            )
        }
        until { !vm.state.value.loading }
        return vm
    }

    private val rice = stockItem(
        "rice", recordedMilli = 10_000, estimateMilli = 5_000, lastCountedAt = counted, lowStockMilli = 2_000, keepDays = 30,
        use = UseRate(LocalDate.of(2026, 12, 10), Quantity(500_000, StockUnit.G), 1),
    ).copy(
        forecast = Forecast(5_000, 10, LocalDate.of(2026, 12, 30), LocalDate.of(2026, 12, 26)),
        suggestion = Suggestion.Amount(Quantity(13_000, StockUnit.KG)),
    )

    @Test
    fun theEstimateUseAndForecastAreShownTogether() {
        showItem(rice)
        listOf("About 5 kg", "In stock", "Estimate. Confirm by counting", "500 g a day", "About 10 days", "Lasts until", "Buy by", "13 kg")
            .forEach { text(it).assertIsDisplayed() }
        text(LocalDate.of(2026, 12, 30).format(DateFormats.date)).assertIsDisplayed()
        text("Last counted " + counted.toLocalDate().format(DateFormats.date)).assertIsDisplayed()
    }

    @Test
    fun withoutUseThereAreNoDaysAndNoForecast() {
        showItem(stockItem("rice", lastCountedAt = counted))
        text("Add daily use to estimate").assertIsDisplayed()
        listOf("Lasts for", "Forecast", "Buy by", "Suggested quantity").forEach(::assertGone)
    }

    @Test
    fun aKeepTimeBelowTheLowLevelGivesAMessageAndNoQuantity() {
        showItem(rice.copy(suggestion = Suggestion.BelowLowLevel))
        text("Keep enough for is below the low stock level").assertIsDisplayed()
        text("Set quantity").assertIsDisplayed()
        assertGone("0 kg")
    }

    @Test
    fun onlyAnUnverifiedItemAsksWhetherItIsAStockItem() {
        val vm = showItem(stockItem("rice").copy(verified = false))
        text("New item from a purchase. Is this a stock item?").assertIsDisplayed()
        tap("Verify")
        until { "verify rice" in stock.calls }
        stock.put(stockItem("rice"))
        until { vm.state.value.item?.verified == true }
        assertGone("New item from a purchase. Is this a stock item?")
    }

    @Test
    fun nothingCanBeWastedOrReturnedFromAnEmptyStock() {
        showItem(stockItem("rice", recordedMilli = 0, lastCountedAt = counted))
        text("Out of stock").assertIsDisplayed()
        text("Wasted").assertIsNotEnabled()
        text("Returned").assertIsNotEnabled()
        text("Set stock").assertIsEnabled()
    }

    @Test
    fun aPurchaseSinceTheCountOpensItsEntry() {
        val bought = StockActivity(
            kind = StockActivityKind.BOUGHT, at = LocalDate.of(2026, 12, 15).atTime(10, 0), quantityMilli = 2_000,
            unit = StockUnit.KG, source = PurchaseSource.Expense(7),
        )
        showItem(stockItem("rice", lastCountedAt = counted).copy(sinceCount = listOf(bought)))
        text("1 purchase").assertIsDisplayed()
        tap("Fake rice · 2 kg")
        until { purchasesOpened.isNotEmpty() }
        assertEquals(listOf<PurchaseSource>(PurchaseSource.Expense(7)), purchasesOpened)
    }

    @Test
    fun anItemOnTheShoppingListIsOpenedThere() {
        showItem(stockItem("rice", onListUid = "listed"))
        assertGone("Add to shopping list")
        tap("On shopping list")
        until { listOpened.isNotEmpty() }
        assertEquals(listOf("listed"), listOpened)
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun archiveAsksFirst() {
        showItem()
        tap("Archive")
        text("Archive item?").assertIsDisplayed()
        assertTrue(stock.calls.isEmpty())
        tap("Cancel")
        assertGone("Archive item?")
        assertTrue(stock.calls.isEmpty())
    }

    private val basmati = StockItemRef("basmati", "Fake basmati", StockUnit.KG)

    @Test
    fun choosingAnotherItemInTheMenuAsksForTheAmountWhenBothWereCounted() {
        stock.candidates = listOf(basmati)
        stock.bothCounted = true
        val vm = showItem()
        tapIcon("More actions")
        tap("Same as another item")
        tapWithoutDrawing(hasText("Fake basmati")) {
            assertEquals(ItemDialogKind.MERGE_AMOUNT, vm.dialog.value?.kind)
            assertEquals("basmati", vm.dialog.value?.targetUid)
            vm.dismiss()
        }
        assertTrue(stock.merges.isEmpty())
    }

    @Test
    fun choosingAnotherItemMergesAtOnceAndClosesThePageWhenNotBothWereCounted() {
        stock.candidates = listOf(basmati)
        showItem()
        tapIcon("More actions")
        tap("Same as another item")
        tap("Fake basmati")
        until { backs == 1 }
        assertEquals(listOf<Pair<String, Quantity?>>("basmati" to null), stock.merges)
    }

    /** The question without its AlertDialog window (Robolectric never idles with a text field in one). */
    private fun askTheAmount(): StockItemViewModel {
        stock.candidates = listOf(basmati)
        stock.bothCounted = true
        val vm = itemModel(stockItem("rice"))
        collect(vm.state)
        waitFor { vm.state.value.item != null }
        vm.open(ItemDialogKind.MERGE)
        vm.chooseMergeTarget(basmati)
        show {
            val state by vm.state.collectAsState()
            val d = state.dialog
            if (d?.kind == ItemDialogKind.MERGE_AMOUNT) {
                Column {
                    MergeAmountText(d, state.item!!, vm)
                    MergeAmountSave(vm)
                    MergeAmountCancelOrSkip(vm)
                }
            }
        }
        text("Fake rice and Fake basmati were both counted. Enter what you have of both together.").assertIsDisplayed()
        assertTrue(stock.merges.isEmpty())
        return vm
    }

    @Test
    fun mergingTwoCountedItemsAsksForTheAmount() {
        val vm = askTheAmount()
        text("Amount now (kg)").performTextInput("4")
        tap("Save")
        until { stock.merges.isNotEmpty() }
        assertEquals(listOf<Pair<String, Quantity?>>("basmati" to Quantity(4_000, StockUnit.KG)), stock.merges)
        until { vm.state.value.closed }
    }

    @Test
    fun skippingTheAmountMergesWithoutACount() {
        askTheAmount()
        tap("Skip")
        until { stock.merges.isNotEmpty() }
        assertEquals(listOf<Pair<String, Quantity?>>("basmati" to null), stock.merges)
    }

    @Test
    fun cancellingTheAmountMergesNothing() {
        val vm = askTheAmount()
        tap("Cancel")
        until { vm.state.value.dialog == null }
        assertGone("Amount now (kg)")
        assertTrue(stock.merges.isEmpty())
        assertFalse(vm.state.value.closed)
    }

    @Test
    fun theLargestFontKeepsEveryActionReachable() {
        showItem(rice, fontScale = 2f)
        listOf("About 5 kg", "Set stock", "Wasted", "Returned", "Add to shopping list", "Archive")
            .forEach { text(it).performScrollTo().assertIsDisplayed() }
    }

    @Test
    fun aReadErrorOffersTryAgainInsteadOfClosing() {
        showItem(rice)
        stock.failReads = true
        text("Could not load your stock").assertIsDisplayed()
        assertEquals(0, backs)
        stock.failReads = false
        tap("Try again")
        text("About 5 kg").assertIsDisplayed()
        assertEquals(0, backs)
    }
}

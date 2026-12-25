package com.homebudget.app.ui.stock

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import com.homebudget.app.ui.household.stockItem
import com.homebudget.app.ui.household.stockRow
import com.homebudget.app.ui.household.suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Stock list and Set stock from its menu (B16 Acceptance 4, 7, 8, 12, 13, 24, 25). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class StockListScreenComposeTest : HouseholdComposeTestBase() {
    private val opened = mutableListOf<String>()
    private val listOpened = mutableListOf<String>()
    private var suggestionsOpened = 0
    private val menu = listOf("View details", "Set stock", "Edit daily use", "Add to shopping list", "Mark out of stock")

    private fun showList(fontScale: Float = 1f): StockListViewModel {
        val vm = track(StockListViewModel(stock, shopping, categories, messages, space, today, SavedStateHandle()))
        show(fontScale) {
            StockListScreen(
                onBack = {}, onAddItem = {}, onOpenItem = { opened += it }, onEditUse = {}, onOpenListItem = { listOpened += it },
                onSuggestions = { suggestionsOpened++ }, onTrackSettings = {}, vm = vm,
            )
        }
        until { !vm.state.value.loading }
        return vm
    }

    @Test
    fun aTapOpensTheItemAndALongPressOnlyTheMenu() {
        stock.rows.value = listOf(stockRow("rice"))
        showList()
        tap("Fake rice")
        compose.waitForIdle()
        assertEquals(listOf("rice"), opened)
        assertGone("View details")
        text("Fake rice").performTouchInput { longClick() }
        menu.forEach { text(it).assertIsDisplayed() }
        assertEquals(listOf("rice"), opened)
    }

    @Test
    fun theThreeDotsAndTalkBackOfferTheSameActions() {
        stock.rows.value = listOf(stockRow("rice"))
        showList()
        assertEquals(menu, talkBackActions("Fake rice"))
        tapIcon("Actions for Fake rice")
        menu.forEach { text(it).assertIsDisplayed() }
        assertTrue(opened.isEmpty())
    }

    @Test
    fun anItemOnTheListIsOpenedThereAndNotAddedAgain() {
        stock.rows.value = listOf(stockRow("rice", onListUid = "listed"))
        showList()
        tapIcon("Actions for Fake rice")
        assertGone("Add to shopping list")
        tap("Open in shopping list")
        until { listOpened.isNotEmpty() }
        assertEquals(listOf("listed"), listOpened)
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun unknownIsNotZeroAndAnEstimatedZeroMayHaveRunOut() {
        stock.rows.value = listOf(
            stockRow("rice", milli = null, status = StockStatus.NOT_COUNTED),
            stockRow("milk", unit = StockUnit.L, milli = 0, status = StockStatus.LOW, estimated = true, hasUse = true, mayHaveRunOut = true),
        )
        showList()
        text("Fake rice").assertTextContains("Unknown").assertTextContains("Not counted")
        text("Fake milk").assertTextContains("Low stock").assertTextContains("May have run out")
    }

    @Test
    fun suggestionsShowTheirNumberWhateverIsSearched() {
        stock.rows.value = listOf(stockRow("rice"), stockRow("milk"))
        stock.suggestions.value = listOf(suggestion("rice"), suggestion("milk"))
        val vm = showList()
        vm.setQuery("zzz")
        text("No items match").assertIsDisplayed()
        tap("Suggestions (2)")
        until { suggestionsOpened == 1 }
        stock.suggestions.value = emptyList()
        until { vm.state.value.suggestions == 0 }
        assertGone("Suggestions (0)")
        assertGone("Suggestions (2)")
    }

    @Test
    fun theSortIsChosenInADialogAndShown() {
        stock.rows.value = listOf(stockRow("b", milli = 9_000), stockRow("a", milli = 1_000))
        val vm = showList()
        text("Sort: Stock, high to low").assertIsDisplayed()
        tapIcon("Sort")
        text("Sort by").assertIsDisplayed()
        tap("Name, A to Z")
        text("Sort: Name, A to Z").assertIsDisplayed()
        assertEquals(listOf("a", "b"), vm.state.value.rows.map { it.uid })
        assertGone("Sort by")
    }

    @Test
    fun anEmptyStockExplainsHowItemsGetThere() {
        showList()
        text("No stock items yet").assertIsDisplayed()
        text("Track stock settings").assertIsDisplayed()
        assertGone("Search stock items")
    }

    @Test
    fun aFailedLoadCanBeTriedAgain() {
        stock.rows.value = listOf(stockRow("rice"))
        stock.failReads = true
        showList()
        text("Could not load your stock").assertIsDisplayed()
        stock.failReads = false
        tap("Try again")
        text("Fake rice").assertIsDisplayed()
    }

    @Test
    fun setStockStartsEmptyRefusesNothingTypedAndSavesACount() {
        stock.rows.value = listOf(stockRow("rice"))
        stock.put(stockItem("rice"))
        val vm = showList()
        tapIcon("Actions for Fake rice")
        tap("Set stock")
        text("This corrects your stock. It doesn't create an expense.").assertIsDisplayed()
        tap("Save")
        until { vm.setStock.state.value?.draft?.error != null }
        text(vm.setStock.state.value!!.draft.error!!).assertIsDisplayed()
        assertTrue(stock.counts.isEmpty())
        text("New amount").performTextInput("3")
        tap("Save")
        until { stock.counts.isNotEmpty() }
        assertEquals(listOf(Quantity(3_000, StockUnit.KG)), stock.counts)
        until { vm.setStock.state.value == null }
        assertGone("New amount")
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun theLargestFontKeepsNameAmountAndMenuReachable() {
        stock.rows.value = listOf(stockRow("rice", "Fake rice with a very long name for one line", estimated = true, hasUse = true, lastsDays = 10))
        showList(fontScale = 2f)
        text("Fake rice with a very long name for one line").assertIsDisplayed().assertTextContains("About 5 kg")
        tapIcon("Actions for Fake rice with a very long name for one line")
        text("Mark out of stock").assertIsDisplayed()
    }
}

package com.homebudget.app.ui.stock

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.StockSort
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.ui.household.HouseholdViewModelTestBase
import com.homebudget.app.ui.household.stockItem
import com.homebudget.app.ui.household.stockRow
import com.homebudget.app.ui.household.suggestion
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The Stock list and its Set stock sheet (B16 Acceptance 1 to 7, 9, 13, 15, 24 to 29, 51). */
@RunWith(AndroidJUnit4::class)
class StockListViewModelTest : HouseholdViewModelTestBase() {

    private fun vm(handle: SavedStateHandle = SavedStateHandle()): StockListViewModel {
        val vm = track(StockListViewModel(stock, shopping, categories, messages, space, today, handle))
        collect(vm.state)
        collect(vm.setStock.state)
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun StockListViewModel.names() = state.value.rows.map { it.name }

    private fun fiveItems() {
        stock.rows.value = listOf(
            stockRow("oil", "Cooking oil", StockUnit.L, 1_000, StockStatus.LOW, ShoppingPriority.NEEDED),
            stockRow("soap", "Dishwashing liquid", StockUnit.L, 0, StockStatus.OUT, ShoppingPriority.MUST_BUY),
            stockRow("rice", "Rice", StockUnit.KG, 1_500, StockStatus.LOW, estimated = true, lastsDays = 3, hasUse = true),
            stockRow("sugar", "Sugar", StockUnit.KG, 2_000),
            stockRow("tea", "Tea", StockUnit.G, null, StockStatus.NOT_COUNTED),
        )
    }

    @Test
    fun theDefaultIsStockHighToLowWithinEachKind() {
        fiveItems()
        val vm = vm()
        eventually { assertEquals(StockSort.STOCK_HIGH_TO_LOW, vm.state.value.sort) }
        eventually { assertEquals(listOf("Sugar", "Rice", "Cooking oil", "Dishwashing liquid", "Tea"), vm.names()) }
        vm.setSort(StockSort.STOCK_LOW_TO_HIGH)
        eventually { assertEquals(listOf("Dishwashing liquid", "Rice", "Sugar", "Cooking oil", "Tea"), vm.names()) }
        vm.setSort(StockSort.PRIORITY)
        eventually { assertEquals(listOf("Dishwashing liquid", "Cooking oil", "Rice", "Sugar", "Tea"), vm.names()) }
    }

    @Test
    fun quantitiesAndTheSecondLineSayWhatIsKnown() {
        fiveItems()
        stock.rows.value = stock.rows.value + listOf(
            stockRow("ran", "Flour", milli = 0, status = StockStatus.LOW, estimated = true, lastsDays = 0, hasUse = true, mayHaveRunOut = true),
            // A saved use of 0: a use is saved, so nothing asks for one.
            stockRow("rare", "Yeast", hasUse = true),
            stockRow("new", "Salt", milli = null, status = StockStatus.NOT_COUNTED, hasUse = true),
        )
        val rows = vm().state.value.rows.associateBy { it.uid }
        assertEquals("About 1.5 kg", rows.getValue("rice").quantity)
        assertEquals("About 3 days left", rows.getValue("rice").secondLine)
        assertEquals("2 kg", rows.getValue("sugar").quantity)
        assertEquals("Add daily use to estimate", rows.getValue("sugar").secondLine)
        assertEquals("0", rows.getValue("soap").quantity)
        assertEquals("Set stock to update quantity", rows.getValue("soap").secondLine)
        assertEquals("Unknown", rows.getValue("tea").quantity)
        assertEquals("May have run out", rows.getValue("ran").secondLine)
        assertEquals(StockStatus.LOW, rows.getValue("ran").status)
        assertEquals("Not used regularly", rows.getValue("rare").secondLine)
        assertEquals("Set stock to start", rows.getValue("new").secondLine)
    }

    @Test
    fun searchChipAndSortWorkTogetherAndSuggestionsIgnoreThem() {
        fiveItems()
        stock.suggestions.value = listOf(suggestion("rice"), suggestion("oil"))
        val vm = vm()
        eventually { assertEquals("5 tracked items", vm.state.value.countText) }
        vm.setFilter(StockFilter.LOW)
        vm.setSort(StockSort.NAME_A_TO_Z)
        eventually { assertEquals(listOf("Cooking oil", "Rice"), vm.names()) }
        eventually { assertEquals("2 of 5 items", vm.state.value.countText) }
        vm.setQuery("ric")
        eventually { assertEquals(listOf("Rice"), vm.names()) }
        eventually { assertEquals(2, vm.state.value.suggestions) }
        vm.setFilter(StockFilter.OUT)
        eventually { assertTrue(vm.names().isEmpty()) }
        vm.clearFilters()
        eventually { assertEquals(5, vm.names().size) }
        eventually { assertEquals(StockSort.NAME_A_TO_Z, vm.state.value.sort) }
    }

    @Test
    fun theChoiceSurvivesProcessDeath() {
        fiveItems()
        val handle = SavedStateHandle()
        vm(handle).apply {
            setQuery("oil")
            setFilter(StockFilter.LOW)
            setSort(StockSort.PRIORITY)
        }
        val again = vm(handle)
        eventually { assertEquals("oil", again.state.value.query) }
        eventually { assertEquals(StockFilter.LOW, again.state.value.filter) }
        eventually { assertEquals(StockSort.PRIORITY, again.state.value.sort) }
    }

    @Test
    fun aFailedLoadCanBeTriedAgain() {
        fiveItems()
        stock.failReads = true
        val vm = vm()
        eventually { assertNotNull(vm.state.value.error) }
        stock.failReads = false
        vm.tryAgain()
        waitFor { vm.state.value.error == null }
        eventually { assertEquals(5, vm.names().size) }
    }

    @Test
    fun addToListSaysOnTheListWhetherItWasThereOrNot() {
        vm().addToList("rice")
        assertEquals(listOf("addStockItem rice"), shopping.calls)
        assertEquals("On the shopping list", shown.single().text)
    }

    @Test
    fun outOfStockHasOneUndoForBoth() {
        val vm = vm()
        vm.markOutOfStock("rice")
        assertEquals("Marked out of stock and added to the shopping list", shown.last().text)
        tapLastAction()
        assertEquals(listOf("outOfStock rice", "undoOutOfStock count-rice"), stock.calls)
        // An entry was there already.
        stock.outOfStockAdds = false
        vm.markOutOfStock("oil")
        assertEquals("Marked out of stock", shown.last().text)
    }

    @Test
    fun aRefusedActionIsShown() {
        val vm = vm()
        stock.refusal = "Fake refusal."
        vm.markOutOfStock("rice")
        assertEquals("Fake refusal.", shown.single().text)
        assertNull(shown.single().actionLabel)
    }

    // ---- Set stock ----

    private fun openSetStock(handle: SavedStateHandle = SavedStateHandle(), onListUid: String? = null): StockListViewModel {
        stock.put(stockItem("rice", estimateMilli = 1_500, onListUid = onListUid))
        val vm = vm(handle)
        vm.setStock.open("rice")
        waitFor { vm.setStock.state.value != null }
        return vm
    }

    @Test
    fun theAmountStartsEmptyAndEmptyOrNegativeIsRefused() {
        val vm = openSetStock()
        eventually { assertEquals("", vm.setStock.state.value!!.draft.amount) }
        eventually { assertEquals(StockUnit.KG, vm.setStock.state.value!!.unit) }
        listOf("", "-1", "x").forEach {
            vm.setStock.setAmount(it)
            vm.setStock.save()
            eventually { assertNotNull(it, vm.setStock.state.value!!.draft.error) }
        }
        assertTrue(stock.counts.isEmpty())
    }

    @Test
    fun aCountIsStoredInItsOwnUnitAndCanBeUndone() {
        val vm = openSetStock()
        vm.setStock.setUnit(StockUnit.G)
        vm.setStock.setAmount("500")
        vm.setStock.save()
        assertEquals(listOf(Quantity(500_000, StockUnit.G)), stock.counts)
        eventually { assertNull(vm.setStock.state.value) }
        assertEquals("Stock set to 500 g", shown.single().text)
        tapLastAction()
        assertEquals("removeCount count-rice", stock.calls.last())
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun zeroOnlyOffersTheShoppingList() {
        val vm = openSetStock()
        vm.setStock.setAmount("0")
        vm.setStock.save()
        assertTrue(shopping.calls.isEmpty())
        assertEquals("Add to shopping list", shown.single().actionLabel)
        tapLastAction()
        assertEquals(listOf("addStockItem rice"), shopping.calls)
    }

    @Test
    fun zeroOffersNothingWhenTheItemIsListed() {
        val vm = openSetStock(onListUid = "listed")
        vm.setStock.setAmount("0")
        vm.setStock.save()
        assertNull(shown.single().actionLabel)
    }

    @Test
    fun twoQuickTapsMakeOneCount() {
        val gate = CompletableDeferred<Unit>()
        stock.gate = gate
        val vm = openSetStock()
        vm.setStock.setAmount("2")
        vm.setStock.save()
        vm.setStock.save()
        gate.complete(Unit)
        assertEquals(1, stock.counts.size)
    }

    @Test
    fun cancelChangesNothingAndARefusalKeepsTheSheet() {
        val vm = openSetStock()
        vm.setStock.setAmount("2")
        stock.refusal = "Fake refusal."
        vm.setStock.save()
        eventually { assertEquals("Fake refusal.", vm.setStock.state.value!!.draft.error) }
        eventually { assertEquals("2", vm.setStock.state.value!!.draft.amount) }
        vm.setStock.dismiss()
        eventually { assertNull(vm.setStock.state.value) }
        assertTrue(stock.calls.isEmpty())
    }

    @Test
    fun theSheetSurvivesProcessDeathButNotAChangeOfSpace() {
        val handle = SavedStateHandle()
        openSetStock(handle).setStock.setAmount("3")
        val again = vm(handle)
        eventually { assertEquals("3", again.setStock.state.value!!.draft.amount) }
        space.current.value = Space.PRIVATE
        eventually { assertNull(again.setStock.state.value) }
    }

    @Test
    fun theSearchBoxHasEachKeyAtOnceAndSurvivesProcessDeath() {
        val handle = SavedStateHandle()
        val vm = vm(handle)
        listOf("r", "ri", "ric").forEach {
            vm.setQuery(it)
            assertEquals(it, vm.searchText)
        }
        assertEquals("ric", vm(handle).searchText)
        vm.clearFilters()
        assertEquals("", vm.searchText)
    }

    /** Set stock is saved and held; [meanwhile] happens before the save ends. */
    private fun saveHeld(refusal: String?, meanwhile: SetStockController.() -> Unit): StockListViewModel {
        val vm = openSetStock()
        val gate = CompletableDeferred<Unit>()
        stock.gate = gate
        stock.refusal = refusal
        vm.setStock.setAmount("1")
        vm.setStock.save()
        vm.setStock.meanwhile()
        gate.complete(Unit)
        return vm
    }

    @Test
    fun aRefusedSaveDoesNotReopenAClosedSheet() {
        val vm = saveHeld("Fake refusal.") { dismiss() }
        waitFor { shown.isNotEmpty() }
        assertEquals("Fake refusal.", shown.single().text)
        assertNull(vm.setStock.typed.value)
        assertTrue(stock.counts.isEmpty())
    }

    @Test
    fun aRefusedSaveKeepsWhatWasTypedMeanwhile() {
        val vm = saveHeld("Fake refusal.") { setAmount("25") }
        waitFor { vm.setStock.typed.value?.error != null }
        assertEquals("25", vm.setStock.typed.value!!.amount)
        assertEquals("Fake refusal.", vm.setStock.typed.value!!.error)
    }

    @Test
    fun aSaveThatEndsLateLeavesAnotherItemsSheetOpen() {
        val vm = saveHeld(null) { open("milk") }
        waitFor { stock.counts.isNotEmpty() && shown.isNotEmpty() }
        assertEquals("milk", vm.setStock.typed.value?.uid)
    }
}

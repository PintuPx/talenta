package com.homebudget.app.ui.stock

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.AddStockResult
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Adding something already at home (B16 Acceptance 14). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class AddStockItemScreenComposeTest : HouseholdComposeTestBase() {
    private var done = 0
    private val existing = mutableListOf<String>()

    private fun showAdd(): AddStockItemViewModel {
        val vm = track(AddStockItemViewModel(stock, categories, messages, space, SavedStateHandle()))
        show { AddStockItemScreen(onDone = { done++ }, onExisting = { existing += it }, vm = vm) }
        return vm
    }

    private fun fill(vm: AddStockItemViewModel) {
        text("Item name *").performTextInput("Fake rice")
        vm.setUnit(StockUnit.KG)
        text("Current quantity *").performTextInput("5")
    }

    @Test
    fun theMissingFieldsSayWhatIsWrong() {
        val vm = showAdd()
        text("Enter 0 if none remains.").assertIsDisplayed()
        tap("Save item")
        until { vm.state.value.nameError != null }
        val state = vm.state.value
        listOfNotNull(state.nameError, state.unitError, state.quantityError).distinct().forEach { text(it).assertIsDisplayed() }
        assertTrue(stock.added.isEmpty())
        assertEquals(0, done)
    }

    @Test
    fun aNewItemIsSavedAndTheScreenCloses() {
        val vm = showAdd()
        fill(vm)
        tap("Save item")
        until { done == 1 }
        assertEquals("Fake rice", stock.added.single().name)
        assertTrue(existing.isEmpty() && shopping.calls.isEmpty())
    }

    @Test
    fun aNameAlreadyInStockOpensThatItem() {
        stock.addResult = AddStockResult.Existing("rice")
        val vm = showAdd()
        fill(vm)
        tap("Save item")
        until { existing.isNotEmpty() }
        assertEquals(listOf("rice"), existing)
        assertEquals(0, done)
    }

    @Test
    fun backAsksWhenSomethingWasTyped() {
        showAdd()
        text("Item name *").performTextInput("Fake rice")
        tapIcon("Back")
        text("Discard changes?").assertIsDisplayed()
        assertEquals(0, done)
    }

    private fun showForLine(added: MutableList<String>): AddStockItemViewModel {
        val handle = SavedStateHandle(mapOf("name" to "Fake rice", "unit" to "KG", "categoryId" to 0L))
        val vm = track(AddStockItemViewModel(stock, categories, messages, space, handle))
        show { AddStockItemScreen(onDone = { done++ }, onExisting = { existing += it }, onAdded = { added += it }, vm = vm) }
        return vm
    }

    @Test
    fun addToStockFromALineHandsTheNewItemBackOnce() {
        stock.addResult = AddStockResult.Added("new", tracked = true)
        val added = mutableListOf<String>()
        showForLine(added)
        text("Fake rice").assertIsDisplayed()
        text("Current quantity *").performTextInput("5")
        tap("Save item")
        until { added.isNotEmpty() }
        assertEquals(listOf("new"), added)
        assertEquals(0, done)
        assertTrue(existing.isEmpty())
    }

    @Test
    fun leavingAnUntouchedLineFormAsksNothingAndAddsNothing() {
        val added = mutableListOf<String>()
        showForLine(added)
        tapIcon("Back")
        until { done == 1 }
        assertTrue(added.isEmpty() && stock.added.isEmpty())
    }
}

package com.homebudget.app.ui.stock

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.inventory.AddStockResult
import com.homebudget.app.domain.inventory.NewStockItem
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.ui.household.HouseholdViewModelTestBase
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** + on the Stock list, and Add to stock on a line (B16 Acceptance 14, 38, 49, 53, 54). */
@RunWith(AndroidJUnit4::class)
class AddStockItemViewModelTest : HouseholdViewModelTestBase() {

    private fun vm(handle: SavedStateHandle = SavedStateHandle()): AddStockItemViewModel {
        val vm = track(AddStockItemViewModel(stock, categories, messages, space, handle))
        collect(vm.state)
        return vm
    }

    private fun AddStockItemViewModel.fill(name: String = "Fake rice", quantity: String = "5") {
        setName(name)
        setUnit(StockUnit.KG)
        setQuantity(quantity)
    }

    @Test
    fun nameUnitAndQuantityAreNeeded() {
        val vm = vm()
        vm.save()
        eventually { assertNotNull(vm.state.value.nameError) }
        eventually { assertNotNull(vm.state.value.unitError) }
        vm.setName("Fake rice")
        vm.setUnit(StockUnit.KG)
        vm.save()
        eventually { assertNotNull(vm.state.value.quantityError) }
        assertTrue(stock.added.isEmpty())
    }

    @Test
    fun theItemIsSavedWithItsFirstCountAndNothingElse() {
        val vm = vm()
        vm.fill(name = " Fake rice ")
        vm.save()
        assertEquals(listOf(NewStockItem("Fake rice", StockUnit.KG, null, 5_000)), stock.added)
        assertEquals("Item added", shown.single().text)
        assertTrue(shopping.calls.isEmpty())
        eventually { assertTrue(vm.state.value.closed) }
        eventually { assertNull(vm.state.value.existingUid) }
    }

    @Test
    fun zeroIsAFirstCountToo() {
        val vm = vm()
        vm.fill(quantity = "0")
        vm.save()
        assertEquals(0L, stock.added.single().quantityMilli)
    }

    @Test
    fun anUntrackedCategoryIsSaid() {
        stock.addResult = AddStockResult.Added("new", tracked = false)
        val vm = vm()
        vm.fill()
        vm.save()
        assertEquals("Item added. Purchases don't update this item", shown.single().text)
    }

    @Test
    fun anExistingNameOpensThatItem() {
        stock.addResult = AddStockResult.Existing("rice")
        val vm = vm()
        vm.fill()
        vm.save()
        eventually { assertEquals("rice", vm.state.value.existingUid) }
        eventually { assertTrue(vm.state.value.closed) }
        assertTrue(shown.isEmpty())
    }

    @Test
    fun twoQuickTapsAddOneItem() {
        val gate = CompletableDeferred<Unit>()
        stock.gate = gate
        val vm = vm()
        vm.fill()
        vm.save()
        vm.save()
        gate.complete(Unit)
        vm.save()
        assertEquals(1, stock.added.size)
    }

    @Test
    fun aRefusalKeepsTheForm() {
        stock.refusal = "Fake refusal."
        val vm = vm()
        vm.fill()
        vm.save()
        eventually { assertEquals("Fake refusal.", vm.state.value.error) }
        eventually { assertEquals("Fake rice", vm.state.value.fields.name) }
        eventually { assertFalse(vm.state.value.closed) }
    }

    @Test
    fun theFormSurvivesProcessDeathButNotAChangeOfSpace() {
        val handle = SavedStateHandle()
        vm(handle).fill()
        val again = vm(handle)
        eventually { assertEquals("Fake rice", again.state.value.fields.name) }
        assertTrue(again.dirty)
        space.current.value = Space.PRIVATE
        eventually { assertTrue(again.state.value.closed) }
        again.save()
        assertTrue(stock.added.isEmpty())
    }

    private fun lineArgs() = SavedStateHandle(mapOf("name" to " Fake rice ", "unit" to "KG", "categoryId" to 7L))

    @Test
    fun aLineFillsNameUnitAndCategoryButNeverTheQuantity() {
        val vm = vm(lineArgs())
        eventually { assertEquals(AddStockFields("Fake rice", "KG", 7, ""), vm.state.value.fields) }
        assertFalse(vm.dirty)
        vm.save()
        eventually { assertNotNull(vm.state.value.quantityError) }
        assertTrue(stock.added.isEmpty())
        vm.setQuantity("2")
        vm.save()
        assertEquals(listOf(NewStockItem("Fake rice", StockUnit.KG, 7, 2_000)), stock.added)
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun aLineWithoutUnitOrCategoryLeavesThemEmpty() {
        val vm = vm(SavedStateHandle(mapOf("name" to "Fake rice", "unit" to "", "categoryId" to 0L)))
        eventually { assertEquals(AddStockFields(name = "Fake rice"), vm.state.value.fields) }
    }

    @Test
    fun whatWasTypedWinsOverTheLineAfterProcessDeath() {
        val handle = lineArgs()
        vm(handle).setName("Fake brown rice")
        val again = vm(handle)
        eventually { assertEquals("Fake brown rice", again.state.value.fields.name) }
        assertTrue(again.dirty)
    }

    @Test
    fun theNewItemIsHandedBack() {
        stock.addResult = AddStockResult.Added("new", tracked = true)
        val vm = vm(lineArgs())
        vm.setQuantity("0")
        vm.save()
        eventually { assertEquals("new", vm.state.value.addedUid) }
        eventually { assertNull(vm.state.value.existingUid) }
    }

    @Test
    fun eachKeyIsInTheFieldAtOnce() {
        val vm = track(AddStockItemViewModel(stock, categories, messages, space, SavedStateHandle()))
        listOf("1", "12", "12.5").forEach {
            vm.setQuantity(it)
            assertEquals(it, vm.state.value.fields.quantity)
        }
    }
}

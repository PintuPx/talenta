package com.homebudget.app.ui.shopping

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.ui.household.HouseholdViewModelTestBase
import com.homebudget.app.ui.household.entry
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Add and edit a shopping list item (B17 Acceptance 1 to 4, 9, 11, 16). */
@RunWith(AndroidJUnit4::class)
class ShoppingItemViewModelTest : HouseholdViewModelTestBase() {

    private fun vm(handle: SavedStateHandle): ShoppingItemViewModel {
        val vm = track(ShoppingItemViewModel(shopping, categories, messages, space, handle))
        collect(vm.state)
        return vm
    }

    private fun new(handle: SavedStateHandle = SavedStateHandle()) = vm(handle)
    private fun edit(uid: String) = vm(SavedStateHandle(mapOf("uid" to uid)))

    @Test
    fun aNewItemStartsOnNeededAndIsSavedOnce() {
        val vm = new()
        eventually { assertEquals(ShoppingPriority.NEEDED, vm.state.value.priority) }
        eventually { assertFalse(vm.state.value.editing) }
        vm.setName("  Fake milk ")
        vm.setQuantity("2")
        vm.setUnit(StockUnit.L)
        vm.setPriority(ShoppingPriority.MUST_BUY)
        vm.setBuyBy(LocalDate.of(2026, 12, 24))
        vm.save()

        val saved = shopping.saved.single()
        assertEquals("", saved.uid)
        assertEquals("Fake milk", saved.name)
        assertEquals(2_000L, saved.quantityMilli)
        assertEquals(StockUnit.L, saved.unit)
        assertEquals(ShoppingPriority.MUST_BUY, saved.priority)
        assertEquals(LocalDate.of(2026, 12, 24), saved.buyBy)
        assertNull(saved.stockItemUid)
        eventually { assertTrue(vm.state.value.closed) }
    }

    @Test
    fun aMissingNameIsRefusedAtTheField() {
        val vm = new()
        vm.setName("   ")
        vm.save()
        eventually { assertNotNull(vm.state.value.nameError) }
        assertTrue(shopping.saved.isEmpty())
        vm.setName("Fake bread")
        eventually { assertNull(vm.state.value.nameError) }
    }

    @Test
    fun aUnitNeedsAQuantityAndTheQuantityMustFitTheUnit() {
        val vm = new()
        vm.setName("Fake rice")
        vm.setUnit(StockUnit.G)
        vm.save()
        eventually { assertNotNull(vm.state.value.quantityError) }
        listOf("1.5", "0", "-1", "abc", "1.2345").forEach {
            vm.setQuantity(it)
            eventually { assertNull(vm.state.value.quantityError) }
            vm.save()
            eventually { assertNotNull(it, vm.state.value.quantityError) }
        }
        assertTrue(shopping.saved.isEmpty())
        vm.setQuantity("500")
        vm.save()
        assertEquals(500_000L, shopping.saved.single().quantityMilli)
    }

    @Test
    fun aQuantityWithoutAUnitMayHaveDecimals() {
        val vm = new()
        vm.setName("Fake cloth")
        vm.setQuantity("1.5")
        vm.save()
        assertEquals(1_500L, shopping.saved.single().quantityMilli)
        assertNull(shopping.saved.single().unit)
    }

    @Test
    fun twoQuickTapsAddOneItem() {
        val gate = CompletableDeferred<Unit>()
        shopping.gate = gate
        val vm = new()
        vm.setName("Fake eggs")
        vm.save()
        eventually { assertTrue(vm.state.value.saving) }
        vm.save()
        gate.complete(Unit)
        assertEquals(1, shopping.saved.size)
        eventually { assertTrue(vm.state.value.closed) }
    }

    @Test
    fun editingShowsTheSavedValuesAndChangesTheSameItem() {
        shopping.list.value = listOf(
            entry("a", "Fake oil", 1_500, StockUnit.L, ShoppingPriority.NICE_TO_HAVE, LocalDate.of(2026, 12, 21)),
        )
        val vm = edit("a")
        val state = vm.state.value
        assertTrue(state.editing)
        assertEquals("Fake oil", state.fields.name)
        assertEquals("1.5", state.fields.quantity)
        assertEquals(StockUnit.L, state.unit)
        assertEquals(ShoppingPriority.NICE_TO_HAVE, state.priority)
        assertEquals(LocalDate.of(2026, 12, 21), state.buyBy)
        assertFalse(vm.dirty)

        vm.setName("Fake olive oil")
        assertTrue(vm.dirty)
        vm.save()
        assertEquals("a", shopping.saved.single().uid)
        assertEquals("Fake olive oil", shopping.list.value.single().name)
    }

    @Test
    fun theStockLinkSentIsTheOneOfTheStoredItem() {
        shopping.list.value = listOf(entry("a", stockItemUid = "old"))
        val vm = edit("a")
        // The stock item was merged into another one while the form was open.
        shopping.list.value = listOf(entry("a", stockItemUid = "main"))
        vm.setQuantity("3")
        vm.save()
        assertEquals("main", shopping.saved.single().stockItemUid)
    }

    @Test
    fun anItemDeletedMeanwhileIsNotAddedAgain() {
        shopping.list.value = listOf(entry("a"))
        val vm = edit("a")
        shopping.list.value = emptyList()
        vm.setName("Fake changed")
        vm.save()
        assertTrue(shopping.saved.isEmpty())
        eventually { assertEquals("This item was deleted.", vm.state.value.error) }
        eventually { assertEquals("Fake changed", vm.state.value.fields.name) }
        eventually { assertFalse(vm.state.value.closed) }
    }

    @Test
    fun anUnknownItemClosesTheForm() {
        val vm = edit("gone")
        eventually { assertTrue(vm.state.value.closed) }
        assertEquals(1, shown.size)
    }

    @Test
    fun aRefusedSaveKeepsWhatWasTyped() {
        shopping.refusal = "Fake refusal."
        val vm = new()
        vm.setName("Fake soap")
        vm.save()
        eventually { assertEquals("Fake refusal.", vm.state.value.error) }
        eventually { assertEquals("Fake soap", vm.state.value.fields.name) }
        eventually { assertFalse(vm.state.value.saving) }
        eventually { assertFalse(vm.state.value.closed) }
        shopping.refusal = null
        vm.save()
        assertEquals(1, shopping.saved.size)
    }

    @Test
    fun typedValuesComeBackAfterProcessDeath() {
        val handle = SavedStateHandle()
        val first = new(handle)
        first.setName("Fake sugar")
        first.setQuantity("2")
        first.setPriority(ShoppingPriority.MUST_BUY)

        val second = new(handle)
        eventually { assertEquals("Fake sugar", second.state.value.fields.name) }
        eventually { assertEquals("2", second.state.value.fields.quantity) }
        eventually { assertEquals(ShoppingPriority.MUST_BUY, second.state.value.priority) }
        assertTrue(second.dirty)
    }

    @Test
    fun changingTheSpaceClosesTheFormAndSavesNothing() {
        val vm = new()
        vm.setName("Fake private thing")
        space.current.value = Space.PRIVATE
        eventually { assertTrue(vm.state.value.closed) }
        vm.save()
        assertTrue(shopping.saved.isEmpty())
    }

    @Test
    fun deleteCanBeUndoneWithEveryValue() {
        val item = entry("a", "Fake tea", 250_000, StockUnit.G, ShoppingPriority.MUST_BUY, LocalDate.of(2026, 12, 22), "stock", 7)
        shopping.list.value = listOf(item)
        val vm = edit("a")
        vm.delete()
        assertTrue(shopping.list.value.isEmpty())
        eventually { assertTrue(vm.state.value.closed) }
        assertEquals("Item deleted", shown.single().text)
        assertEquals("Undo", shown.single().actionLabel)
        tapLastAction()
        assertEquals(listOf(item), shopping.list.value)
    }

    @Test
    fun aRefusedDeleteKeepsTheFormOpen() {
        shopping.list.value = listOf(entry("a"))
        val vm = edit("a")
        shopping.refusal = "Fake refusal."
        vm.delete()
        eventually { assertEquals("Fake refusal.", vm.state.value.error) }
        eventually { assertFalse(vm.state.value.closed) }
        assertTrue(shown.isEmpty())
    }

    @Test
    fun anItemThatCantBeReadSaysSoAndClosesTheScreen() {
        shopping.list.value = listOf(entry("a"))
        shopping.failReads = true
        val vm = edit("a")
        eventually { assertTrue(vm.state.value.closed) }
        assertEquals("Could not load the shopping list", shown.single().text)
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun eachKeyIsInTheFieldAtOnce() {
        val vm = track(ShoppingItemViewModel(shopping, categories, messages, space, SavedStateHandle()))
        // Read without a collector: the field never waits for categories.
        listOf("F", "Fa", "Fak").forEach {
            vm.setName(it)
            assertEquals(it, vm.state.value.fields.name)
        }
    }
}

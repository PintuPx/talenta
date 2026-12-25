package com.homebudget.app.ui.stock

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.ui.household.HouseholdViewModelTestBase
import com.homebudget.app.ui.household.suggestion
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Suggestions (B17 § 5b). */
@RunWith(AndroidJUnit4::class)
class SuggestionsViewModelTest : HouseholdViewModelTestBase() {

    private fun vm(handle: SavedStateHandle = SavedStateHandle()): SuggestionsViewModel {
        val vm = track(SuggestionsViewModel(stock, shopping, categories, messages, space, today, handle))
        collect(vm.state)
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun SuggestionsViewModel.row(uid: String) = state.value.rows.first { it.uid == uid }

    @Test
    fun nothingIsTickedAtFirst() {
        stock.suggestions.value = listOf(suggestion("rice"), suggestion("oil"))
        val vm = vm()
        eventually { assertEquals(0, vm.state.value.selected) }
        vm.add()
        assertTrue(shopping.calls.isEmpty())
        vm.toggle("rice")
        eventually { assertEquals(1, vm.state.value.selected) }
        vm.toggle("rice")
        eventually { assertEquals(0, vm.state.value.selected) }
    }

    @Test
    fun theRowSaysWhyAndUntilWhen() {
        val day = today.today.value
        stock.suggestions.value = listOf(
            suggestion("low", buyBy = day.minusDays(1)),
            suggestion("soon", shownMilli = 3_000, lowStockMilli = 0, lastsDays = 1),
            suggestion(
                "counted", unit = StockUnit.PACK, shownMilli = 1_000, estimated = false, lowStockMilli = 1_000,
                lastsDays = null, hasUse = false, quantityMilli = null,
            ),
        )
        val vm = vm()
        eventually { assertEquals("About 1.5 kg left, low level 2 kg", vm.row("low").reason) }
        eventually { assertEquals("Buy by today", vm.row("low").buyByText) }
        eventually { assertNull(vm.row("low").hint) }
        eventually { assertEquals("About 1 day left", vm.row("soon").reason) }
        eventually { assertNull(vm.row("soon").buyByText) }
        eventually { assertEquals("1 pack left, low level 1 pack", vm.row("counted").reason) }
        eventually { assertEquals("Add daily use to estimate", vm.row("counted").hint) }
        eventually { assertNull(vm.row("counted").quantityMilli) }
    }

    @Test
    fun stepsFollowTheUnitAndNeverTick() {
        stock.suggestions.value = listOf(
            suggestion("kg", quantityMilli = 1_300),
            suggestion("g", unit = StockUnit.G, quantityMilli = 250_000),
            suggestion("pcs", unit = StockUnit.PCS, quantityMilli = null),
        )
        val vm = vm()
        vm.more("kg")
        eventually { assertEquals(1_500L, vm.row("kg").quantityMilli) }
        vm.less("kg")
        eventually { assertEquals(1_000L, vm.row("kg").quantityMilli) }
        vm.less("kg")
        vm.less("kg")
        eventually { assertEquals(500L, vm.row("kg").quantityMilli) }
        eventually { assertFalse(vm.row("kg").canLess) }
        vm.less("g")
        eventually { assertEquals(200_000L, vm.row("g").quantityMilli) }
        vm.more("pcs")
        eventually { assertEquals(1_000L, vm.row("pcs").quantityMilli) }
        eventually { assertEquals(0, vm.state.value.selected) }
        assertTrue(stock.calls.isEmpty())
    }

    @Test
    fun aTypedQuantityFollowsTheUnitAndEmptyMeansNone() {
        stock.suggestions.value = listOf(suggestion("pcs", unit = StockUnit.PCS, quantityMilli = 4_000))
        val vm = vm()
        vm.startTyping("pcs")
        eventually { assertEquals("4", vm.state.value.choices.typed) }
        vm.setTyped("1.5")
        vm.acceptTyped()
        eventually { assertNotNull(vm.state.value.choices.typedError) }
        vm.setTyped("6")
        vm.acceptTyped()
        eventually { assertEquals(6_000L, vm.row("pcs").quantityMilli) }
        vm.startTyping("pcs")
        vm.setTyped("")
        vm.acceptTyped()
        eventually { assertNull(vm.row("pcs").quantityMilli) }
        vm.startTyping("pcs")
        vm.setTyped("9")
        vm.cancelTyping()
        eventually { assertNull(vm.row("pcs").quantityMilli) }
    }

    @Test
    fun tickedItemsAreAddedTogetherWithTheirDates() {
        val day = today.today.value
        stock.suggestions.value = listOf(
            suggestion("rice", buyBy = day),
            suggestion("soap", unit = StockUnit.PCS, quantityMilli = null),
            suggestion("oil"),
        )
        val vm = vm()
        vm.toggle("rice")
        vm.toggle("soap")
        vm.add()
        val sent = shopping.ticked.single().associateBy { it.stockItemUid }
        assertEquals(setOf("rice", "soap"), sent.keys)
        assertEquals(13_000L, sent.getValue("rice").quantityMilli)
        assertEquals(StockUnit.KG, sent.getValue("rice").unit)
        assertEquals(day, sent.getValue("rice").buyBy)
        // No quantity, so no unit either.
        assertNull(sent.getValue("soap").quantityMilli)
        assertNull(sent.getValue("soap").unit)
        assertEquals(2, sent.values.map { it.uid }.toSet().size)
        assertEquals("2 items added to the shopping list", shown.single().text)
        eventually { assertEquals(0, vm.state.value.selected) }
        assertTrue(stock.calls.isEmpty())
    }

    @Test
    fun anItemAlreadyListedIsCounted() {
        stock.suggestions.value = listOf(suggestion("rice"), suggestion("oil"))
        shopping.alreadyListed = 1
        val vm = vm()
        vm.toggle("rice")
        vm.toggle("oil")
        vm.add()
        assertEquals("1 item added to the shopping list. 1 was already on the list", shown.single().text)
    }

    @Test
    fun twoQuickTapsAddOnce() {
        stock.suggestions.value = listOf(suggestion("rice"))
        val gate = CompletableDeferred<Unit>()
        shopping.gate = gate
        val vm = vm()
        vm.toggle("rice")
        vm.add()
        eventually { assertTrue(vm.state.value.saving) }
        vm.add()
        gate.complete(Unit)
        assertEquals(1, shopping.ticked.size)
        eventually { assertFalse(vm.state.value.saving) }
    }

    @Test
    fun aFailureKeepsTicksAndQuantities() {
        stock.suggestions.value = listOf(suggestion("rice"))
        shopping.refusal = "Fake refusal."
        val vm = vm()
        vm.toggle("rice")
        vm.more("rice")
        vm.add()
        assertEquals("Fake refusal.", shown.single().text)
        eventually { assertTrue(vm.row("rice").ticked) }
        eventually { assertEquals(13_500L, vm.row("rice").quantityMilli) }
    }

    @Test
    fun anItemNoLongerSuggestedLosesItsTickForGood() {
        val rice = suggestion("rice")
        stock.suggestions.value = listOf(rice, suggestion("oil"))
        val vm = vm()
        vm.toggle("rice")
        stock.suggestions.value = listOf(suggestion("oil"))
        stock.suggestions.value = listOf(rice, suggestion("oil"))
        eventually { assertEquals(0, vm.state.value.selected) }
    }

    @Test
    fun choicesSurviveProcessDeathButNotAChangeOfSpace() {
        stock.suggestions.value = listOf(suggestion("rice"))
        val handle = SavedStateHandle()
        vm(handle).apply {
            toggle("rice")
            more("rice")
        }
        val again = vm(handle)
        eventually { assertTrue(again.row("rice").ticked) }
        eventually { assertEquals(13_500L, again.row("rice").quantityMilli) }
        space.current.value = Space.PRIVATE
        eventually { assertEquals(0, again.state.value.selected) }
        eventually { assertEquals(13_000L, again.row("rice").quantityMilli) }
    }

    @Test
    fun aSuggestionThatVanishedAroundAFailedLoadStaysUnticked() {
        stock.suggestions.value = listOf(suggestion("rice"), suggestion("milk"))
        val vm = vm()
        vm.toggle("rice")
        vm.toggle("milk")
        stock.failReads = true
        waitFor { vm.state.value.error != null }
        stock.suggestions.value = listOf(suggestion("milk"))
        stock.failReads = false
        vm.tryAgain()
        waitFor { vm.state.value.error == null && vm.state.value.rows.size == 1 }
        stock.suggestions.value = listOf(suggestion("rice"), suggestion("milk"))
        waitFor { vm.state.value.rows.size == 2 }
        eventually { assertEquals(listOf("milk"), vm.state.value.rows.filter { it.ticked }.map { it.uid }) }
    }

    @Test
    fun eachKeyOfAQuantityIsInTheFieldAtOnce() {
        stock.suggestions.value = listOf(suggestion("rice"))
        val vm = vm()
        vm.startTyping("rice")
        listOf("1", "12", "12.5").forEach {
            vm.setTyped(it)
            assertEquals(it, vm.typing.value.typed)
        }
    }
}

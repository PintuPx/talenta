package com.homebudget.app.ui.shopping

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.domain.shopping.TimingLabel
import com.homebudget.app.ui.household.HouseholdViewModelTestBase
import com.homebudget.app.ui.household.entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The shopping list (B17 Acceptance 5, 7, 8, 14, 15, 18). */
@RunWith(AndroidJUnit4::class)
class ShoppingListViewModelTest : HouseholdViewModelTestBase() {

    private fun vm(handle: SavedStateHandle = SavedStateHandle()): ShoppingListViewModel {
        val vm = track(ShoppingListViewModel(shopping, categories, today, handle))
        collect(vm.state)
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun ShoppingListViewModel.uids() = state.value.rows.map { it.uid }

    @Test
    fun rowsShowQuantityCategoryAndPriority() {
        val dairy = addCategory("Fake dairy", iconKey = "groceries")
        shopping.list.value = listOf(
            entry("a", quantityMilli = 2_000, unit = StockUnit.L, groupId = dairy),
            entry("b", priority = ShoppingPriority.MUST_BUY),
        )
        val rows = vm().state.value.rows.associateBy { it.uid }
        assertEquals("2 L · Fake dairy", rows.getValue("a").details)
        assertEquals("groceries", rows.getValue("a").iconKey)
        assertEquals("", rows.getValue("b").details)
        assertNull(rows.getValue("b").iconKey)
        assertEquals(ShoppingPriority.MUST_BUY, rows.getValue("b").priority)
    }

    @Test
    fun theLabelFollowsTheItemsOwnDateAndTheDayChange() {
        val day = today.today.value
        shopping.list.value = listOf(
            entry("late", buyBy = day.minusDays(1)),
            entry("today", buyBy = day),
            entry("tomorrow", buyBy = day.plusDays(1)),
            entry("week", buyBy = day.plusDays(7)),
            entry("later", buyBy = day.plusDays(8)),
            entry("none"),
        )
        val vm = vm()
        fun labels() = vm.state.value.rows.associate { it.uid to it.timing }
        assertEquals(
            mapOf(
                "late" to TimingLabel.TODAY,
                "today" to TimingLabel.TODAY,
                "tomorrow" to TimingLabel.THIS_WEEK,
                "week" to TimingLabel.THIS_WEEK,
                "later" to null,
                "none" to null,
            ),
            labels(),
        )
        // Past midnight with the list open.
        today.set(day.plusDays(1))
        waitFor { labels()["tomorrow"] == TimingLabel.TODAY }
        eventually { assertEquals(TimingLabel.THIS_WEEK, labels()["later"]) }
    }

    @Test
    fun searchAndPriorityWorkTogetherAndTheCountSaysHowMany() {
        shopping.list.value = listOf(
            entry("a", "Fake Milk"),
            entry("b", "Fake milk powder", priority = ShoppingPriority.MUST_BUY),
            entry("c", "Fake bread"),
        )
        val vm = vm()
        eventually { assertEquals("3 items", vm.state.value.countText) }
        vm.setQuery(" mil ")
        eventually { assertEquals(setOf("a", "b"), vm.uids().toSet()) }
        vm.setFilter(ShoppingPriority.NEEDED)
        eventually { assertEquals(listOf("a"), vm.uids()) }
        eventually { assertEquals("1 of 3 items", vm.state.value.countText) }
        vm.setQuery("zzz")
        eventually { assertTrue(vm.uids().isEmpty()) }
        // Not the empty list: there are items, only none that match.
        eventually { assertEquals(3, vm.state.value.total) }
        eventually { assertTrue(vm.state.value.filtering) }
        vm.clearFilters()
        eventually { assertEquals(3, vm.uids().size) }
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun oneItemIsNotCalledItems() {
        shopping.list.value = listOf(entry("a"))
        eventually { assertEquals("1 item", vm().state.value.countText) }
    }

    @Test
    fun theSelectionSurvivesProcessDeathAndAFilter() {
        shopping.list.value = listOf(entry("a"), entry("b", priority = ShoppingPriority.MUST_BUY), entry("c"))
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.toggle("a")
        first.toggle("b")
        first.toggle("c")
        first.toggle("c")
        eventually { assertEquals(setOf("a", "b"), first.state.value.selected) }
        first.setFilter(ShoppingPriority.MUST_BUY)
        eventually { assertEquals(setOf("a", "b"), first.state.value.selected) }

        val second = vm(handle)
        eventually { assertEquals(setOf("a", "b"), second.state.value.selected) }
        eventually { assertEquals(ShoppingPriority.MUST_BUY, second.state.value.filter) }
    }

    @Test
    fun anItemThatComesBackIsNotTicked() {
        val a = entry("a")
        shopping.list.value = listOf(a, entry("b"))
        val vm = vm()
        vm.toggle("a")
        shopping.list.value = listOf(entry("b"))
        waitFor { vm.state.value.selected.isEmpty() }
        shopping.list.value = listOf(a, entry("b"))
        waitFor { vm.uids().size == 2 }
        eventually { assertTrue(vm.state.value.selected.isEmpty()) }
    }

    @Test
    fun aFailedLoadCanBeTriedAgain() {
        shopping.failReads = true
        shopping.list.value = listOf(entry("a"))
        val vm = vm()
        eventually { assertNotNull(vm.state.value.error) }
        shopping.failReads = false
        vm.tryAgain()
        waitFor { vm.state.value.error == null }
        eventually { assertEquals(listOf("a"), vm.uids()) }
    }

    @Test
    fun anItemThatVanishedAroundAFailedLoadStaysUnticked() {
        val a = entry("a")
        shopping.list.value = listOf(a, entry("b"))
        val vm = vm()
        vm.toggle("a")
        vm.toggle("b")
        shopping.failReads = true
        waitFor { vm.state.value.error != null }
        shopping.list.value = listOf(entry("b"))
        shopping.failReads = false
        vm.tryAgain()
        waitFor { vm.state.value.error == null && vm.uids() == listOf("b") }
        eventually { assertEquals(setOf("b"), vm.state.value.selected) }
        shopping.list.value = listOf(a, entry("b"))
        waitFor { vm.uids().size == 2 }
        // Create expense gets only what is still ticked.
        eventually { assertEquals(setOf("b"), vm.state.value.selected) }
    }

    @Test
    fun theSearchBoxHasEachKeyAtOnceAndSurvivesProcessDeath() {
        val handle = SavedStateHandle()
        shopping.failReads = true
        val vm = track(ShoppingListViewModel(shopping, categories, today, handle))
        listOf("m", "mi", "mil").forEach {
            vm.setQuery(it)
            assertEquals(it, vm.searchText)
        }
        assertEquals("mil", track(ShoppingListViewModel(shopping, categories, today, handle)).searchText)
        vm.clearFilters()
        assertEquals("", vm.searchText)
    }
}

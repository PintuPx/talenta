package com.homebudget.app.ui.shopping

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import com.homebudget.app.ui.household.entry
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The shopping list and its item form (B17 Acceptance 1, 2, 4, 6, 7, 12 to 16, 18). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class ShoppingScreensComposeTest : HouseholdComposeTestBase() {
    private val opened = mutableListOf<String>()
    private var adds = 0
    private var expenseFor: List<String>? = null
    private var done = 0

    private fun showList(fontScale: Float = 1f): ShoppingListViewModel {
        val vm = track(ShoppingListViewModel(shopping, categories, today, SavedStateHandle()))
        show(fontScale) {
            ShoppingListScreen(
                onBack = {}, onAddItem = { adds++ }, onOpenItem = { opened += it }, onCreateExpense = { expenseFor = it }, vm = vm,
            )
        }
        until { !vm.state.value.loading }
        return vm
    }

    private fun showItem(uid: String = ""): ShoppingItemViewModel {
        val vm = track(ShoppingItemViewModel(shopping, categories, messages, space, SavedStateHandle(mapOf("uid" to uid))))
        show { ShoppingItemScreen(onDone = { done++ }, vm = vm) }
        until { !vm.state.value.loading }
        return vm
    }

    private fun chip(label: String) = find(hasText(label) and isSelectable())

    @Test
    fun theCheckboxSelectsAndTheRestOfTheRowOpens() {
        shopping.list.value = listOf(entry("a"), entry("b"))
        val vm = showList()
        tapIcon("Select Fake a")
        until { vm.state.value.selected == setOf("a") }
        assertTrue(opened.isEmpty())
        tapIcon("Open Fake b")
        compose.waitForIdle()
        assertEquals(listOf("b"), opened)
        assertEquals(setOf("a"), vm.state.value.selected)
    }

    @Test
    fun theButtonAddsWithNothingTickedAndOffersAnExpenseWithTwo() {
        shopping.list.value = listOf(entry("a"), entry("b"))
        showList()
        tap("Add item")
        compose.waitForIdle()
        assertEquals(1, adds)
        tapIcon("Select Fake a")
        tapIcon("Select Fake b")
        text("2 selected").assertIsDisplayed()
        tap("Create expense (2)")
        compose.waitForIdle()
        assertEquals(setOf("a", "b"), expenseFor?.toSet())
        assertEquals(1, adds)
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun aRowSaysItsPriorityInWordsAndItsTiming() {
        shopping.list.value = listOf(entry("a", priority = ShoppingPriority.MUST_BUY, buyBy = today.today.value), entry("b"))
        showList()
        described("Open Fake a").assertTextContains("Must buy").assertTextContains("Today")
        described("Open Fake b").assertTextContains("Needed")
    }

    @Test
    fun anEmptyListHasNoSearchAndASearchWithoutAMatchSaysSo() {
        val vm = showList()
        text("Your shopping list is empty").assertIsDisplayed()
        text("Add item").assertIsDisplayed()
        assertGone("Search items")
        assertGone("All")

        shopping.list.value = listOf(entry("a"))
        described("Open Fake a").assertIsDisplayed()
        vm.setQuery("zzz")
        text("No items match").assertIsDisplayed()
        assertGone("Your shopping list is empty")
        tap("Clear filters")
        described("Open Fake a").assertIsDisplayed()
    }

    @Test
    fun aPriorityChipIsMarkedAsSelected() {
        shopping.list.value = listOf(entry("a"), entry("b", priority = ShoppingPriority.MUST_BUY))
        val vm = showList()
        chip("All").assertIsSelected()
        chip("Must buy").performClick()
        until { vm.state.value.filter == ShoppingPriority.MUST_BUY }
        chip("Must buy").assertIsSelected()
        text("1 of 2 items").assertIsDisplayed()
    }

    @Test
    fun aFailedLoadShowsTryAgainAndNoAddButton() {
        shopping.list.value = listOf(entry("a"))
        shopping.failReads = true
        showList()
        text("Could not load the shopping list").assertIsDisplayed()
        assertGone("Add item")
        shopping.failReads = false
        tap("Try again")
        described("Open Fake a").assertIsDisplayed()
    }

    @Test
    fun theLargestFontKeepsALongItemAndItsCheckboxReachable() {
        val long = "Fake item with a very long name that needs more than one line"
        shopping.list.value = listOf(entry("a", long, priority = ShoppingPriority.NICE_TO_HAVE))
        val vm = showList(fontScale = 2f)
        described("Open $long").assertIsDisplayed()
        tapIcon("Select $long")
        until { vm.state.value.selected == setOf("a") }
        text("Create expense (1)").assertIsDisplayed()
    }

    @Test
    fun savingWithoutANameShowsTheErrorAtTheField() {
        val vm = showItem()
        text("Add shopping list item").assertIsDisplayed()
        tap("Save item")
        until { vm.state.value.nameError != null }
        text(vm.state.value.nameError!!).assertIsDisplayed()
        assertTrue(shopping.saved.isEmpty())
        assertEquals(0, done)
    }

    @Test
    fun saveIsOffWhileItSaves() {
        val gate = CompletableDeferred<Unit>()
        shopping.gate = gate
        val vm = showItem()
        text("Item name *").performTextInput("Fake milk")
        tap("Save item")
        until { vm.state.value.saving }
        text("Save item").assertIsNotEnabled()
        gate.complete(Unit)
        until { done == 1 }
        assertEquals(1, shopping.saved.size)
    }

    @Test
    fun aNewItemStartsOnNeededAndThePriorityDialogExplainsEachChoice() {
        val vm = showItem()
        assertEquals(ShoppingPriority.NEEDED, vm.state.value.priority)
        tap("Priority")
        text("Low priority, can wait").assertIsDisplayed()
        find(hasText("Selected")).assertTextContains("Needed")
        tap("Must buy")
        until { vm.state.value.priority == ShoppingPriority.MUST_BUY }
        assertGone("Selected")
    }

    @Test
    fun deleteAsksFirst() {
        shopping.list.value = listOf(entry("a"))
        showItem("a")
        text("Edit shopping list item").assertIsDisplayed()
        tapIcon("Delete")
        text("Delete item?").assertIsDisplayed()
        assertTrue(shopping.calls.isEmpty())
        find(hasText("Delete") and hasClickAction()).performClick()
        until { done == 1 }
        assertEquals(listOf("delete a"), shopping.calls)
    }

    @Test
    fun backAsksOnlyWhenSomethingWasTyped() {
        showItem()
        text("Item name *").performTextInput("Fake milk")
        tapIcon("Back")
        text("Discard changes?").assertIsDisplayed()
        assertEquals(0, done)
    }

    @Test
    fun backLeavesAnUntouchedForm() {
        showItem()
        tapIcon("Back")
        until { done == 1 }
        assertGone("Discard changes?")
    }
}

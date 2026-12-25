package com.homebudget.app.ui.stock

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import com.homebudget.app.ui.household.suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Suggestions (B17 section 5b, checks 1 to 3, 5, 7, 9). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class SuggestionsScreenComposeTest : HouseholdComposeTestBase() {
    private val opened = mutableListOf<String>()

    private fun suggestionsModel() =
        track(SuggestionsViewModel(stock, shopping, categories, messages, space, today, SavedStateHandle()))

    private fun showSuggestions(fontScale: Float = 1f): SuggestionsViewModel {
        val vm = suggestionsModel()
        show(fontScale) { SuggestionsScreen(onBack = {}, onOpenItem = { opened += it }, vm = vm) }
        until { !vm.state.value.loading }
        return vm
    }

    private fun SuggestionsViewModel.row(uid: String) = state.value.rows.first { it.uid == uid }

    @Test
    fun nothingIsTickedAtFirstAndTheButtonCountsTheTicks() {
        stock.suggestions.value = listOf(suggestion("rice"), suggestion("milk"))
        showSuggestions()
        text("Add selected to shopping list").assertIsNotEnabled()
        tapIcon("Select Fake rice")
        tapIcon("Select Fake milk")
        text("Add selected to shopping list (2)").assertIsEnabled()
        tap("Add selected to shopping list (2)")
        until { shopping.ticked.isNotEmpty() }
        assertEquals(setOf("rice", "milk"), shopping.ticked.single().map { it.stockItemUid }.toSet())
        assertTrue(stock.calls.isEmpty())
    }

    @Test
    fun tickingSteppingAndOpeningNeverTriggerEachOther() {
        stock.suggestions.value = listOf(suggestion("rice", unit = StockUnit.PCS, quantityMilli = 3_000))
        val vm = showSuggestions()
        tapIcon("More Fake rice")
        until { vm.row("rice").quantityMilli == 4_000L }
        assertTrue(opened.isEmpty() && !vm.row("rice").ticked)
        tapIcon("Select Fake rice")
        until { vm.row("rice").ticked }
        assertEquals(4_000L, vm.row("rice").quantityMilli)
        tap("Fake rice")
        until { opened == listOf("rice") }
        assertTrue(vm.row("rice").ticked)
        assertEquals(4_000L, vm.row("rice").quantityMilli)
    }

    @Test
    fun lessStopsAtTheSmallestStepAndTheButtonsAreLargeEnough() {
        stock.suggestions.value = listOf(suggestion("rice", unit = StockUnit.PCS, quantityMilli = 2_000))
        val vm = showSuggestions()
        described("Less Fake rice").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).assertIsEnabled()
        described("More Fake rice").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        tapIcon("Less Fake rice")
        until { vm.row("rice").quantityMilli == 1_000L }
        described("Less Fake rice").assertIsNotEnabled()
    }

    @Test
    fun setQuantityStartsTypingForItsRow() {
        stock.suggestions.value = listOf(suggestion("rice", hasUse = false, lastsDays = null, quantityMilli = null))
        val vm = showSuggestions()
        tapWithoutDrawing(hasContentDescription("Set quantity")) {
            assertEquals("rice", vm.typing.value.typingUid)
            vm.cancelTyping()
        }
        assertTrue(opened.isEmpty())
    }

    /** The question without its AlertDialog window (Robolectric never idles with a text field in one). */
    @Test
    fun withoutAQuantityOneCanBeTyped() {
        stock.suggestions.value = listOf(suggestion("rice", hasUse = false, lastsDays = null, quantityMilli = null))
        val vm = suggestionsModel()
        collect(vm.state)
        waitFor { !vm.state.value.loading }
        vm.startTyping("rice")
        show {
            val typing by vm.typing.collectAsState()
            if (typing.typingUid == "rice") {
                Column {
                    TypedQuantityField(typing, vm.row("rice"), vm)
                    TypedQuantityOk(vm)
                }
            }
        }
        text("Quantity (kg)").performTextInput("2")
        tap("OK")
        until { vm.row("rice").quantityMilli == 2_000L }
        assertGone("Quantity (kg)")
    }

    @Test
    fun withNothingToBuyThereIsNoButton() {
        showSuggestions()
        text("Nothing to buy now").assertIsDisplayed()
        assertGone("Add selected to shopping list")
    }

    @Test
    fun theLargestFontKeepsTheQuantityAndTheButtonReachable() {
        stock.suggestions.value = listOf(suggestion("rice", "Fake rice with a very long name for one line"))
        showSuggestions(fontScale = 2f)
        described("Less Fake rice with a very long name for one line").assertIsDisplayed()
        described("More Fake rice with a very long name for one line").assertIsDisplayed()
        tapIcon("Select Fake rice with a very long name for one line")
        text("Add selected to shopping list (1)").assertIsDisplayed()
    }
}

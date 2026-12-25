package com.homebudget.app.ui.common

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** "Choose another item" (layout 10, list B). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class StockItemPickerComposeTest : HouseholdComposeTestBase() {
    private val picked = mutableListOf<String>()
    private var closed = 0
    private val items = listOf(
        StockChoice("rice", "Fake rice", "About 3 kg"),
        StockChoice("sugar", "Fake sugar", "1 kg"),
    )

    private fun picker(items: List<StockChoice>? = this.items, linked: String? = "rice", error: String? = null) =
        show { StockItemPicker(items, linked, onSelect = { picked += it }, onDismiss = { closed++ }, error = error) }

    private fun search(text: String) = find(hasSetTextAction()).performTextReplacement(text)

    @Test
    fun theLinkedItemStartsTickedAndAnotherReplacesIt() {
        picker()
        text("Fake rice").assertIsSelected()
        text("About 3 kg").assertIsDisplayed()
        text("Fake sugar").assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        tap("Fake sugar")
        text("Fake sugar").assertIsSelected()
        text("Fake rice").assertIsNotSelected()
        assertTrue(picked.isEmpty())
        tap("Select item")
        assertEquals(listOf("sugar"), picked)
    }

    @Test
    fun withoutALinkNothingIsTickedAndSelectWaits() {
        picker(linked = null)
        text("Select item").assertIsNotEnabled()
        tap("Fake rice")
        text("Select item").assertIsEnabled()
    }

    @Test
    fun aSearchThatHidesTheTickedItemSwitchesSelectOff() {
        picker()
        search("SUG")
        text("Fake sugar").assertIsDisplayed()
        assertGone("Fake rice")
        text("Select item").assertIsNotEnabled()
        search("")
        text("Select item").assertIsEnabled()
    }

    @Test
    fun aSearchWithoutResultSaysSo() {
        picker()
        search("zzz")
        text("No items match").assertIsDisplayed()
        text("Select item").assertIsNotEnabled()
    }

    @Test
    fun cancelAndCloseChangeNothing() {
        picker()
        tap("Fake sugar")
        tap("Cancel")
        tapIcon("Close")
        assertEquals(2, closed)
        assertTrue(picked.isEmpty())
    }

    @Test
    fun anEmptyStockIsNotAFailedSearch() {
        picker(items = emptyList(), linked = null)
        text("No stock items yet").assertIsDisplayed()
        assertGone("No items match")
    }

    @Test
    fun aFailedLoadShowsItsMessage() {
        picker(items = null, error = "Could not load your stock")
        text("Could not load your stock").assertIsDisplayed()
        text("Select item").assertIsNotEnabled()
    }
}

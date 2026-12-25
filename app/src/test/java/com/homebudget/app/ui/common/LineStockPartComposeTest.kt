package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Stock part of the item sheet in its four states (layout 10). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class LineStockPartComposeTest : HouseholdComposeTestBase() {
    private val done = mutableListOf<String>()

    private fun part(state: LineStock, readOnly: Boolean = false, busy: Boolean = false, fontScale: Float = 1f) =
        show(fontScale) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                LineStockPart(state, { done += "add" }, { done += "choose" }, { done += "not" }, readOnly = readOnly, busy = busy)
            }
        }

    private fun noHelp(title: String) = compose.onNode(hasContentDescription("Help: $title")).assertDoesNotExist()

    @Test
    fun aLinkedLineNamesItsItemAndOffersTheTwoChoices() {
        part(LineStock.Linked("Fake rice", checkQuantity = false))
        text("Added to Fake rice when you save").assertIsDisplayed()
        described("Help: Recorded and estimated stock").assertIsDisplayed()
        assertGone("Add to stock")
        assertGone("Check quantity")
        tap("Choose another item")
        tap("Not a stock item")
        assertEquals(listOf("choose", "not"), done)
    }

    @Test
    fun aNewItemSaysSoAndCanWarnAboutItsQuantity() {
        part(LineStock.NewItem(checkQuantity = true))
        text("New stock item when you save").assertIsDisplayed()
        text("Check quantity").assertIsDisplayed()
        described("Help: Check quantity").assertIsDisplayed()
        assertGone("Add to stock")
    }

    @Test
    fun notAStockItemCanBeAddedInOneTap() {
        part(LineStock.NotStock)
        text("Not a stock item").assertIsDisplayed()
        noHelp("Not in stock")
        text("Add to stock").assertHeightIsAtLeast(48.dp)
        tap("Add to stock")
        assertEquals(listOf("add"), done)
    }

    @Test
    fun notInStockHasExactlyTwoActions() {
        part(LineStock.NotInStock)
        text("Not in stock").assertIsDisplayed()
        described("Help: Not in stock").assertIsDisplayed()
        assertGone("Not a stock item")
        tap("Add to stock")
        tap("Choose another item")
        assertEquals(listOf("add", "choose"), done)
    }

    @Test
    fun aClosedMonthShowsTheStatusOnly() {
        part(LineStock.Linked("Fake rice", checkQuantity = true), readOnly = true)
        assertGone("Check quantity")
        text("Stock: Fake rice").assertIsDisplayed()
        assertGone("Added to Fake rice when you save")
        assertGone("Choose another item")
        assertGone("Not a stock item")
    }

    @Test
    fun aSecondTapDoesNothingWhileAddToStockRuns() {
        part(LineStock.NotStock, busy = true)
        text("Add to stock").assertIsNotEnabled()
        text("Choose another item").assertIsNotEnabled()
    }

    @Test
    fun aLongNameAtTheLargestFontKeepsTheActions() {
        val name = "Fake very long stock item name ".repeat(3).trim()
        part(LineStock.Linked(name, checkQuantity = true), fontScale = 2f)
        text("Added to $name when you save").performScrollTo().assertIsDisplayed()
        text("Not a stock item").performScrollTo().assertIsDisplayed()
    }
}

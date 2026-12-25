package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Stock part of one line in the item sheet: its state, its message and the item list. Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class LineStockSheetPartComposeTest : HouseholdComposeTestBase() {
    private val done = mutableListOf<String>()
    private val actions = LineStockActions(
        onAddToStock = { done += "add $it" },
        onChoose = { key, uid -> done += "choose $key $uid" },
        onNotStock = { done += "not $it" },
        onLoadChoices = { done += "load" },
    )
    private val linked = LineStockUi(
        marks = mapOf("a" to StockMark("rice", "Fake rice", false)),
        parts = mapOf("a" to LineStock.Linked("Fake rice", false), "b" to LineStock.NotStock),
        choices = listOf(StockChoice("rice", "Fake rice", "5 kg"), StockChoice("oil", "Fake oil", "2 l")),
        notice = LineNotice("a", "Made-up message"),
    )

    private fun part(key: String, ui: LineStockUi = linked, readOnly: Boolean = false) =
        show(1f) { Column { LineStockSheetPart(key, ui, actions, readOnly) } }

    @Test
    fun choosingAnotherItemLoadsTheListAndHandsTheItemToThatLine() {
        part("a")
        text("Made-up message").assertIsDisplayed()
        tap("Choose another item")
        tap("Fake oil")
        tap("Select item")
        assertEquals(listOf("load", "choose a oil"), done)
        assertGone("Select item")
    }

    @Test
    fun eachLineShowsItsOwnStateAndMessageOnly() {
        part("b")
        assertGone("Made-up message")
        tap("Add to stock")
        assertEquals(listOf("add b"), done)
    }

    @Test
    fun aLineWithoutAStockPartShowsNothing() {
        part("c")
        assertGone("Stock")
        assertGone("Add to stock")
        assertGone("Made-up message")
    }

    @Test
    fun aReadOnlyLineOffersNothing() {
        part("a", linked.copy(notice = null), readOnly = true)
        assertGone("Choose another item")
        assertGone("Not a stock item")
    }
}

package com.homebudget.app.ui.common

import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The one line under an expense or bill line (B16 Acceptance 39, plan-draft 17.22). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class StockMarkLineComposeTest : HouseholdComposeTestBase() {
    private var opened = 0

    private fun showMark(mark: StockMark, readOnly: Boolean = false, fontScale: Float = 1f) =
        show(fontScale) { StockMarkLine(mark, onClick = { opened++ }, readOnly = readOnly) }

    @Test
    fun aKnownItemShowsItsNameAndOpensTheDetails() {
        showMark(StockMark("rice", "Fake rice", checkQuantity = false))
        text("Stock: Fake rice").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        assertNoHelpIcon()
        tapIcon("Stock: Fake rice. Opens item details")
        assertEquals(1, opened)
    }

    private fun assertNoHelpIcon() = compose.onNode(hasContentDescription("Help: Check quantity")).assertDoesNotExist()

    @Test
    fun aNewItemSaysSo() {
        showMark(StockMark(null, null, checkQuantity = false))
        text("Stock: New item").assertIsDisplayed()
    }

    @Test
    fun checkQuantityFollowsTheName() {
        showMark(StockMark("oil", "Fake oil", checkQuantity = true))
        text("Stock: Fake oil, Check quantity").assertIsDisplayed()
        // The help icon explains it and doesn't open the item details.
        tapIcon("Help: Check quantity")
        text("Check quantity").assertIsDisplayed()
        assertEquals(0, opened)
    }

    @Test
    fun aNewItemWithoutAQuantitySaysBoth() {
        showMark(StockMark(null, null, checkQuantity = true))
        text("Stock: New item, Check quantity").assertIsDisplayed()
    }

    @Test
    fun inAClosedMonthItOnlyInforms() {
        showMark(StockMark("rice", "Fake rice", checkQuantity = false), readOnly = true)
        described("Stock: Fake rice").assertHasNoClickAction()
        assertEquals(0, opened)
    }

    @Test
    fun aLongNameAtTheLargestFontIsStillThere() {
        val name = "Fake very long stock item name ".repeat(3).trim()
        showMark(StockMark("long", name, checkQuantity = true), fontScale = 2f)
        text("Stock: $name, Check quantity").assertIsDisplayed()
        described("Help: Check quantity").assertIsDisplayed()
    }
}

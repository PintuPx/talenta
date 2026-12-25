package com.homebudget.app.ui.edit

import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.shopping.ExpensePrefill
import com.homebudget.app.domain.shopping.PrefillLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Expense lines made from ticked list items (plan-draft 17.8). Made-up data only. */
class ListPrefillTest {
    private val rice = PrefillLine("list-1", "Fake rice", 7, 5_000, StockUnit.KG, StockLink("rice", picked = false))

    @Test
    fun aLineTakesEverythingButThePrice() {
        val line = rice.toEditLine("line-1")
        assertEquals("line-1", line.uid)
        assertEquals("Fake rice", line.item)
        assertEquals("", line.amountText)
        assertEquals(7L, line.categoryId)
        assertTrue(line.groupPicked)
        assertEquals(5_000L, line.quantityMilli)
        assertEquals("KG", line.unit)
        assertEquals(StockLink("rice", picked = false), line.link)
        assertEquals("list-1", line.listUid)
    }

    @Test
    fun aMissingGroupStaysEmptyAndNotPicked() {
        val line = rice.copy(categoryId = null).toEditLine("line-1")
        assertNull(line.categoryId)
        assertFalse(line.groupPicked)
    }

    @Test
    fun withoutAQuantityThereIsNoUnit() {
        val line = rice.copy(quantityMilli = null).toEditLine("line-1")
        assertNull(line.quantityMilli)
        assertNull(line.unit)
    }

    @Test
    fun itemsGoneMeanwhileAreCounted() {
        assertNull(ExpensePrefill(listOf(rice), 0).missingText())
        assertEquals("1 item is no longer on the shopping list.", ExpensePrefill(listOf(rice), 1).missingText())
        assertEquals("2 items are no longer on the shopping list.", ExpensePrefill(emptyList(), 2).missingText())
    }
}

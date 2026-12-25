package com.homebudget.app.ui.stock

import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.inventory.UseRate
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.pickable
import com.homebudget.app.ui.household.stockItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** The amount shown and the amount typed (B16 Acceptance 4, 26, 30). */
class StockCommonTest {
    private val today = LocalDate.of(2026, 12, 20)
    private fun use(milli: Long) = UseRate(LocalDate.of(2026, 12, 1), Quantity(milli, StockUnit.KG), 1)

    private fun text(item: StockItemDetails) =
        stockText(shownStock(item, today), item.ref.unit)

    @Test
    fun unknownIsNeverShownAsZero() {
        assertEquals("Unknown", text(stockItem("a", recordedMilli = null)))
        assertEquals("0 kg", text(stockItem("a", recordedMilli = 0)))
    }

    @Test
    fun aRecordedAmountHasNoAbout() {
        assertEquals("5 kg", text(stockItem("a")))
    }

    @Test
    fun aCountIsExactOnItsOwnDayOnly() {
        val counted = stockItem("a", use = use(500), lastCountedAt = today.atTime(9, 0))
        assertEquals("5 kg", text(counted))
        val yesterday = stockItem("a", estimateMilli = 4_500, use = use(500), lastCountedAt = today.minusDays(1).atTime(9, 0))
        assertEquals("About 4.5 kg", text(yesterday))
    }

    @Test
    fun anEstimateStaysAnEstimateAfterTheUseIsSetToZero() {
        // Used from 1 Dec, set to 0 today: the earlier use still lowers the amount.
        val item = stockItem("a", estimateMilli = 3_000, use = use(0), lastCountedAt = today.minusDays(9).atTime(9, 0))
        assertEquals("About 3 kg", text(item))
        val neverUsed = stockItem("a", use = use(0), lastCountedAt = today.minusDays(9).atTime(9, 0))
        assertEquals("5 kg", text(neverUsed))
    }

    @Test
    fun aTypedQuantityFollowsItsUnit() {
        assertEquals(1_500L, typedQuantity("1.5", StockUnit.KG, allowZero = false).milli)
        assertEquals(1_500L, typedQuantity("1,5", StockUnit.KG, allowZero = false).milli)
        assertEquals(0L, typedQuantity("0", StockUnit.KG, allowZero = true).milli)
        listOf(
            typedQuantity("", StockUnit.KG, allowZero = true),
            typedQuantity("-1", StockUnit.KG, allowZero = true),
            typedQuantity("0", StockUnit.KG, allowZero = false),
            typedQuantity("1.5", StockUnit.PCS, allowZero = true),
            typedQuantity("9999999", StockUnit.KG, allowZero = true),
        ).forEach {
            assertNull(it.milli)
            assertNotNull(it.error)
        }
    }

    @Test
    fun onlyUnitsOfTheSameKindAreOffered() {
        assertEquals(listOf(StockUnit.KG, StockUnit.G), unitsOfKind(StockUnit.G))
        assertEquals(listOf(StockUnit.L, StockUnit.ML), unitsOfKind(StockUnit.L))
        assertEquals(listOf(StockUnit.PCS), unitsOfKind(StockUnit.PCS))
        assertEquals(listOf(StockUnit.PACK), unitsOfKind(StockUnit.PACK))
    }

    @Test
    fun aCategoryNoLongerUsedIsOfferedOnlyWhereItIsSet() {
        fun category(id: Long, kind: CategoryKind = CategoryKind.EXPENSE, active: Boolean = true, parent: Long? = null) =
            Category(id, "Fake $id", kind, "misc", 0xFF112233, active = active, parentId = parent)
        val all = listOf(
            category(1),
            category(2, active = false),
            category(3, parent = 2),
            category(4, kind = CategoryKind.INCOME),
        )
        assertEquals(listOf(1L), pickable(all, null).map { it.id })
        assertEquals(listOf(1L, 2L, 3L), pickable(all, 3).map { it.id })
    }
}

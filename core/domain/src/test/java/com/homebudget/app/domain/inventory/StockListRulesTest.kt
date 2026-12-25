package com.homebudget.app.domain.inventory

import com.homebudget.app.domain.shopping.ShoppingPriority
import org.junit.Assert.assertEquals
import org.junit.Test

class StockListRulesTest {
    private fun entry(
        name: String,
        milli: Long?,
        unit: StockUnit = StockUnit.KG,
        status: StockStatus = when (milli) {
            null -> StockStatus.NOT_COUNTED
            0L -> StockStatus.OUT
            else -> StockStatus.IN_STOCK
        },
        priority: ShoppingPriority? = null,
        uid: String = name,
    ) = StockListEntry(uid, name, unit, milli, status, priority)

    private fun names(entries: List<StockListEntry>, sort: StockSort) =
        StockListRules.sorted(entries, sort).map { it.name }

    @Test fun unknownIsNotCounted() {
        assertEquals(StockStatus.NOT_COUNTED, StockListRules.status(null, null, 2000))
    }

    @Test fun recordedZeroIsOut() {
        assertEquals(StockStatus.OUT, StockListRules.status(0, 0, 2000))
    }

    @Test fun atOrBelowTheLowLevelIsLow() {
        assertEquals(StockStatus.LOW, StockListRules.status(2000, null, 2000))
        assertEquals(StockStatus.LOW, StockListRules.status(10_000, 1500, 2000))
        assertEquals(StockStatus.IN_STOCK, StockListRules.status(2001, null, 2000))
    }

    @Test fun estimateOfZeroIsLowNotOut() {
        assertEquals(StockStatus.LOW, StockListRules.status(1000, 0, 2000))
        assertEquals(StockStatus.LOW, StockListRules.status(1000, 0, 0))
    }

    @Test fun noLowLevelIsInStock() {
        assertEquals(StockStatus.IN_STOCK, StockListRules.status(1, null, 0))
    }

    private val mixed = listOf(
        entry("Milk", 500, StockUnit.L),
        entry("Soap", null),
        entry("Dishwashing liquid", 0, StockUnit.L),
        entry("Rice", 1500),
        entry("Cooking oil", 2000, StockUnit.L),
        entry("Sugar", 4000),
        entry("Eggs", 6000, StockUnit.PCS),
        entry("Tea", 1000, StockUnit.PACK),
    )

    @Test fun highToLowGroupsKindsThenOutThenUnknown() {
        assertEquals(
            listOf("Sugar", "Rice", "Cooking oil", "Milk", "Eggs", "Tea", "Dishwashing liquid", "Soap"),
            names(mixed, StockSort.STOCK_HIGH_TO_LOW),
        )
    }

    @Test fun lowToHighPutsOutFirstAndKeepsTheGroupOrder() {
        assertEquals(
            listOf("Dishwashing liquid", "Rice", "Sugar", "Milk", "Cooking oil", "Eggs", "Tea", "Soap"),
            names(mixed, StockSort.STOCK_LOW_TO_HIGH),
        )
    }

    @Test fun gramsAndKilogramsCompareInTheSmallestUnit() {
        val entries = listOf(entry("A", 900_000, StockUnit.G), entry("B", 1500, StockUnit.KG))
        assertEquals(listOf("B", "A"), names(entries, StockSort.STOCK_HIGH_TO_LOW))
    }

    @Test fun equalAmountsGoByNameThenUidInBothDirections() {
        val entries = listOf(
            entry("beta", 1000, uid = "1"),
            entry("Alpha", 1_000_000, StockUnit.G, uid = "3"),
            entry("Alpha", 1000, uid = "2"),
        )
        for (sort in listOf(StockSort.STOCK_HIGH_TO_LOW, StockSort.STOCK_LOW_TO_HIGH)) {
            assertEquals(listOf("2", "3", "1"), StockListRules.sorted(entries, sort).map { it.uid })
        }
    }

    @Test fun unknownItemsGoByName() {
        val entries = listOf(entry("b", null), entry("a", null))
        assertEquals(listOf("a", "b"), names(entries, StockSort.STOCK_HIGH_TO_LOW))
        assertEquals(listOf("a", "b"), names(entries, StockSort.STOCK_LOW_TO_HIGH))
    }

    @Test fun nameOrderIgnoresCase() {
        val entries = listOf(entry("banana", 1), entry("Cherry", 1), entry("Apple", 1))
        assertEquals(listOf("Apple", "banana", "Cherry"), names(entries, StockSort.NAME_A_TO_Z))
        assertEquals(listOf("Cherry", "banana", "Apple"), names(entries, StockSort.NAME_Z_TO_A))
    }

    @Test fun priorityOrderPutsItemsWithoutOneLast() {
        val entries = listOf(
            entry("None", 1),
            entry("Nice", 1, priority = ShoppingPriority.NICE_TO_HAVE),
            entry("Zed", 1, priority = ShoppingPriority.MUST_BUY),
            entry("Need", 1, priority = ShoppingPriority.NEEDED),
            entry("Ant", 1, priority = ShoppingPriority.MUST_BUY),
        )
        assertEquals(listOf("Ant", "Zed", "Need", "Nice", "None"), names(entries, StockSort.PRIORITY))
    }
}

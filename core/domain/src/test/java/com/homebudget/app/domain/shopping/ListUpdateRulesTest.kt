package com.homebudget.app.domain.shopping

import com.homebudget.app.domain.inventory.PackSize
import com.homebudget.app.domain.inventory.StockUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class ListUpdateRulesTest {

    private fun entry(
        uid: String = "a",
        quantity: Long? = 5_000L,
        unit: StockUnit? = StockUnit.KG,
        name: String = "Rice",
        stock: String? = null,
    ) = ShoppingEntry(uid, name, quantity, unit, ShoppingPriority.NEEDED, null, stock)

    private fun line(
        quantity: Long?,
        unit: StockUnit? = StockUnit.KG,
        listUid: String? = "a",
        pack: PackSize? = null,
        name: String = "Rice",
        stock: String? = null,
    ) = BoughtLine(name, quantity, unit, pack, listUid, stock)

    private fun removed(e: ShoppingEntry) = ListUpdate(listOf(e), emptyList(), emptyList())
    private fun reduced(e: ShoppingEntry) = ListUpdate(emptyList(), listOf(e), emptyList())
    private fun unchanged(e: ShoppingEntry) = ListUpdate(emptyList(), emptyList(), listOf(e))
    private val nothing = ListUpdate(emptyList(), emptyList(), emptyList())
    private val noOffer = ListOffer(emptyList(), emptyList())

    @Test
    fun sameAmountRemoves() {
        val e = entry()
        assertEquals(removed(e), ListUpdateRules.update(listOf(e), listOf(line(5_000L))))
    }

    @Test
    fun moreThanPlannedRemoves() {
        val e = entry()
        assertEquals(removed(e), ListUpdateRules.update(listOf(e), listOf(line(6_000L))))
    }

    @Test
    fun lessThanPlannedKeepsTheRest() {
        val update = ListUpdateRules.update(listOf(entry()), listOf(line(3_000L)))
        assertEquals(reduced(entry(quantity = 2_000L)), update)
    }

    @Test
    fun theRestStaysInTheListUnit() {
        // 3000 g bought against 5 kg.
        val update = ListUpdateRules.update(listOf(entry()), listOf(line(3_000_000L, StockUnit.G)))
        assertEquals(reduced(entry(quantity = 2_000L)), update)
    }

    @Test
    fun millilitresReduceLitres() {
        val e = entry(quantity = 2_000L, unit = StockUnit.L)
        val update = ListUpdateRules.update(listOf(e), listOf(line(1_500_000L, StockUnit.ML)))
        assertEquals(reduced(e.copy(quantityMilli = 500L)), update)
    }

    @Test
    fun packsConvertThroughThePackSize() {
        // 2 packs of 500 g against 5 kg.
        val bought = line(2_000L, StockUnit.PACK, pack = PackSize(500_000L, StockUnit.G))
        val update = ListUpdateRules.update(listOf(entry()), listOf(bought))
        assertEquals(reduced(entry(quantity = 4_000L)), update)
    }

    @Test
    fun noPlannedQuantityRemoves() {
        val e = entry(quantity = null, unit = null)
        assertEquals(removed(e), ListUpdateRules.update(listOf(e), listOf(line(1_000L))))
        assertEquals(removed(e), ListUpdateRules.update(listOf(e), listOf(line(null, null))))
    }

    @Test
    fun missingBoughtQuantityIsUnchanged() {
        val e = entry()
        assertEquals(unchanged(e), ListUpdateRules.update(listOf(e), listOf(line(null))))
    }

    @Test
    fun unconvertibleUnitIsUnchanged() {
        val e = entry()
        assertEquals(unchanged(e), ListUpdateRules.update(listOf(e), listOf(line(2_000L, StockUnit.L))))
        assertEquals(unchanged(e), ListUpdateRules.update(listOf(e), listOf(line(2_000L, StockUnit.PACK))))
        assertEquals(unchanged(e), ListUpdateRules.update(listOf(e), listOf(line(9_000L, null))))
    }

    @Test
    fun quantitiesWithoutUnitsCompareAsNumbers() {
        val e = entry(quantity = 6_000L, unit = null)
        val update = ListUpdateRules.update(listOf(e), listOf(line(4_000L, null)))
        assertEquals(reduced(e.copy(quantityMilli = 2_000L)), update)
        assertEquals(removed(e), ListUpdateRules.update(listOf(e), listOf(line(6_000L, null))))
    }

    @Test
    fun unitOnTheLineOnlyIsUnchanged() {
        val e = entry(quantity = 6_000L, unit = null)
        assertEquals(unchanged(e), ListUpdateRules.update(listOf(e), listOf(line(6_000L, StockUnit.PCS))))
    }

    @Test
    fun twoLinesForOneItemAddUp() {
        val e = entry()
        val both = listOf(line(3_000L), line(2_000_000L, StockUnit.G))
        assertEquals(removed(e), ListUpdateRules.update(listOf(e), both))
        val short = listOf(line(1_000L), line(1_500L))
        assertEquals(reduced(entry(quantity = 2_500L)), ListUpdateRules.update(listOf(e), short))
    }

    @Test
    fun anUnknownLineRemovesOnlyWhenTheKnownOnesCover() {
        val e = entry()
        assertEquals(unchanged(e), ListUpdateRules.update(listOf(e), listOf(line(3_000L), line(null))))
        assertEquals(removed(e), ListUpdateRules.update(listOf(e), listOf(line(5_000L), line(null))))
    }

    @Test
    fun unmatchedEntriesAreInNoGroup() {
        val e = entry()
        assertEquals(nothing, ListUpdateRules.update(listOf(e), emptyList()))
        assertEquals(nothing, ListUpdateRules.update(listOf(e), listOf(line(5_000L, listUid = null))))
    }

    @Test
    fun aDeletedListItemIsIgnored() {
        assertEquals(nothing, ListUpdateRules.update(emptyList(), listOf(line(5_000L))))
    }

    @Test
    fun outsideLineMatchesByStockItemWhateverTheName() {
        val e = entry(name = "Rice", stock = "s1")
        val bought = line(5_000L, listUid = null, name = "Basmati", stock = "s1")
        val offer = ListUpdateRules.boughtOutsideList(listOf(e), listOf(bought))
        assertEquals(ListOffer(listOf(e), listOf(bought.copy(listUid = "a"))), offer)
        assertEquals(removed(e), ListUpdateRules.update(offer.entries, offer.lines))
    }

    @Test
    fun outsideLineMatchesByNameKey() {
        val e = entry(name = "Rice")
        val bought = line(3_000L, listUid = null, name = "RICE 3 kg")
        val offer = ListUpdateRules.boughtOutsideList(listOf(e), listOf(bought))
        assertEquals(ListOffer(listOf(e), listOf(bought.copy(listUid = "a"))), offer)
    }

    @Test
    fun differentStockItemsDoNotMatchByName() {
        val e = entry(stock = "s1")
        val bought = line(5_000L, listUid = null, stock = "s2")
        assertEquals(noOffer, ListUpdateRules.boughtOutsideList(listOf(e), listOf(bought)))
    }

    @Test
    fun emptyNameKeyNeverMatches() {
        val e = entry(name = "12")
        val bought = line(5_000L, listUid = null, name = "12")
        assertEquals(noOffer, ListUpdateRules.boughtOutsideList(listOf(e), listOf(bought)))
    }

    @Test
    fun linesFromTheListAreNotOfferedAgain() {
        assertEquals(noOffer, ListUpdateRules.boughtOutsideList(listOf(entry()), listOf(line(5_000L))))
    }

    @Test
    fun oneLineGoesToTheFirstMatchingItemOnly() {
        val later = entry(uid = "b", name = "rice")
        val first = entry(uid = "a", name = "Rice")
        val offer = ListUpdateRules.boughtOutsideList(listOf(later, first), listOf(line(5_000L, listUid = null)))
        assertEquals(listOf(first), offer.entries)
        assertEquals(listOf("a"), offer.lines.map { it.listUid })
    }
}

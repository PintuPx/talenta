package com.homebudget.app.domain.shopping

import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.StockUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ShoppingRulesTest {

    private val today = LocalDate.of(2026, 12, 22)

    private fun entry(
        uid: String,
        name: String = uid,
        priority: ShoppingPriority = ShoppingPriority.NEEDED,
        buyBy: LocalDate? = null,
    ) = ShoppingEntry(uid, name, null, null, priority, buyBy, null)

    private fun uids(entries: List<ShoppingEntry>) = ShoppingRules.ordered(entries).map { it.uid }

    @Test
    fun earlierBuyByComesFirstAndNoDateLast() {
        val list = listOf(
            entry("none", priority = ShoppingPriority.MUST_BUY),
            entry("later", buyBy = LocalDate.of(2027, 1, 2)),
            entry("sooner", priority = ShoppingPriority.NICE_TO_HAVE, buyBy = LocalDate.of(2026, 12, 23)),
        )
        assertEquals(listOf("sooner", "later", "none"), uids(list))
    }

    @Test
    fun sameDateIsOrderedByPriority() {
        val list = listOf(
            entry("nice", priority = ShoppingPriority.NICE_TO_HAVE),
            entry("needed", priority = ShoppingPriority.NEEDED),
            entry("must", priority = ShoppingPriority.MUST_BUY),
        )
        assertEquals(listOf("must", "needed", "nice"), uids(list))
    }

    @Test
    fun samePriorityIsOrderedByNameIgnoringCaseThenUid() {
        val list = listOf(entry("3", "sugar"), entry("2", "Rice"), entry("4", "Apple"), entry("1", "rice"))
        assertEquals(listOf("4", "1", "2", "3"), uids(list))
    }

    @Test
    fun todayAndEarlierAreLabelledToday() {
        assertEquals(TimingLabel.TODAY, ShoppingRules.timingLabel(today, today))
        assertEquals(TimingLabel.TODAY, ShoppingRules.timingLabel(LocalDate.of(2026, 11, 30), today))
    }

    @Test
    fun oneToSevenDaysAheadIsThisWeek() {
        assertEquals(TimingLabel.THIS_WEEK, ShoppingRules.timingLabel(LocalDate.of(2026, 12, 23), today))
        assertEquals(TimingLabel.THIS_WEEK, ShoppingRules.timingLabel(LocalDate.of(2026, 12, 29), today))
    }

    @Test
    fun thisWeekCrossesTheYearEnd() {
        val day = LocalDate.of(2026, 12, 28)
        assertEquals(TimingLabel.THIS_WEEK, ShoppingRules.timingLabel(LocalDate.of(2027, 1, 4), day))
        assertNull(ShoppingRules.timingLabel(LocalDate.of(2027, 1, 5), day))
    }

    @Test
    fun laterDatesAndNoDateHaveNoLabel() {
        assertNull(ShoppingRules.timingLabel(LocalDate.of(2026, 12, 30), today))
        assertNull(ShoppingRules.timingLabel(null, today))
    }

    @Test
    fun stepsDependOnTheUnit() {
        assertEquals(1_000L, ShoppingRules.step(StockUnit.PCS))
        assertEquals(1_000L, ShoppingRules.step(StockUnit.PACK))
        assertEquals(500L, ShoppingRules.step(StockUnit.KG))
        assertEquals(500L, ShoppingRules.step(StockUnit.L))
        assertEquals(100_000L, ShoppingRules.step(StockUnit.G))
        assertEquals(100_000L, ShoppingRules.step(StockUnit.ML))
        assertEquals(1_000L, ShoppingRules.step(null))
    }

    @Test
    fun evenValuesMoveOneStep() {
        assertEquals(2_500L, ShoppingRules.more(2_000L, StockUnit.KG))
        assertEquals(1_500L, ShoppingRules.less(2_000L, StockUnit.KG))
        assertEquals(300_000L, ShoppingRules.more(200_000L, StockUnit.G))
        assertEquals(100_000L, ShoppingRules.less(200_000L, StockUnit.G))
    }

    @Test
    fun unevenValuesGoToTheNextStep() {
        assertEquals(1_500L, ShoppingRules.more(1_200L, StockUnit.KG))
        assertEquals(1_000L, ShoppingRules.less(1_200L, StockUnit.KG))
        assertEquals(300_000L, ShoppingRules.more(250_000L, StockUnit.ML))
        assertEquals(200_000L, ShoppingRules.less(250_000L, StockUnit.ML))
        assertEquals(2_000L, ShoppingRules.more(1_500L, StockUnit.PCS))
        assertEquals(1_000L, ShoppingRules.less(1_500L, StockUnit.PCS))
    }

    @Test
    fun plusStartsAtOneStepWithoutAQuantity() {
        assertEquals(500L, ShoppingRules.more(null, StockUnit.L))
        assertEquals(1_000L, ShoppingRules.more(null, null))
    }

    @Test
    fun minusIsOffAtOrBelowTheSmallestStep() {
        assertNull(ShoppingRules.less(500L, StockUnit.KG))
        assertNull(ShoppingRules.less(200L, StockUnit.KG))
        assertNull(ShoppingRules.less(1_000L, StockUnit.PACK))
        assertNull(ShoppingRules.less(null, StockUnit.KG))
    }

    private fun ticked(
        uid: String = "n1",
        name: String = "Rice",
        quantity: Long? = 13_000L,
        unit: StockUnit? = StockUnit.KG,
        stock: String = "s1",
    ) = TickedSuggestion(uid, name, quantity, unit, 7L, stock, LocalDate.of(2026, 12, 24))

    private fun listed(name: String, stock: String? = null) =
        ShoppingEntry("old", name, 1_000L, StockUnit.KG, ShoppingPriority.MUST_BUY, null, stock)

    @Test
    fun aTickedSuggestionBecomesANeededEntryWithItsValues() {
        val expected = ShoppingEntry(
            "n1", "Rice", 13_000L, StockUnit.KG, ShoppingPriority.NEEDED, LocalDate.of(2026, 12, 24), "s1", 7L,
        )
        assertEquals(SuggestionAdd(listOf(expected), 0), ShoppingRules.addSuggestions(emptyList(), listOf(ticked())))
    }

    @Test
    fun withoutAQuantityNoUnitIsCopied() {
        val added = ShoppingRules.addSuggestions(emptyList(), listOf(ticked(quantity = null))).added.single()
        assertNull(added.quantityMilli)
        assertNull(added.unit)
    }

    @Test
    fun anItemListedForTheSameStockItemIsCounted() {
        val result = ShoppingRules.addSuggestions(listOf(listed("Basmati", "s1")), listOf(ticked()))
        assertEquals(SuggestionAdd(emptyList(), 1), result)
    }

    @Test
    fun anItemListedUnderTheSameNameIsCounted() {
        val others = listOf(ticked(), ticked(uid = "n2", name = "Sugar", stock = "s2"))
        val result = ShoppingRules.addSuggestions(listOf(listed("RICE 5 kg")), others)
        assertEquals(listOf("n2"), result.added.map { it.uid })
        assertEquals(1, result.alreadyListed)
    }

    @Test
    fun anotherStockItemWithTheSameNameIsAdded() {
        val result = ShoppingRules.addSuggestions(listOf(listed("Rice", "s9")), listOf(ticked()))
        assertEquals(listOf("n1"), result.added.map { it.uid })
        assertEquals(0, result.alreadyListed)
    }

    @Test
    fun anEmptyNameKeyNeverMatches() {
        val result = ShoppingRules.addSuggestions(listOf(listed("12")), listOf(ticked(name = "12")))
        assertEquals(listOf("n1"), result.added.map { it.uid })
        assertEquals(0, result.alreadyListed)
    }

    @Test
    fun oneStockItemGivesOneEntry() {
        val twice = listOf(ticked(), ticked(uid = "n2"))
        val result = ShoppingRules.addSuggestions(emptyList(), twice)
        assertEquals(listOf("n1"), result.added.map { it.uid })
        assertEquals(0, result.alreadyListed)
        assertEquals(SuggestionAdd(emptyList(), 1), ShoppingRules.addSuggestions(listOf(listed("Rice", "s1")), twice))
    }

    @Test
    fun plusStopsAtTheQuantityLimit() {
        val max = InventoryRules.MAX_QUANTITY_MILLI
        assertEquals(max, ShoppingRules.more(max, StockUnit.KG))
        assertEquals(999_999_500L, ShoppingRules.less(max, StockUnit.KG))
    }
}

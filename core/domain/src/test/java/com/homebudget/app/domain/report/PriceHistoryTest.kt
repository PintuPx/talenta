package com.homebudget.app.domain.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PriceHistoryTest {

    private fun line(desc: String, amount: Long, date: LocalDate, merchant: String = "Fresh Mart") =
        PurchasedLine(desc, amount, date, merchant)

    private val d1 = LocalDate.of(2026, 9, 1)
    private val d2 = LocalDate.of(2026, 10, 1)
    private val d3 = LocalDate.of(2026, 11, 1)

    @Test
    fun `differently written names are grouped as one item sorted by date`() {
        val items = PriceHistory.build(
            listOf(
                line("SUGAR", 5_200, d3),
                line("Sugar 1kg", 4_800, d1),
                line("sugar 1 kg", 5_000, d2),
            ),
        )
        assertEquals(1, items.size)
        val item = items.single()
        assertEquals("sugar", item.key)
        assertEquals("Sugar", item.label)
        assertEquals(listOf(d1, d2, d3), item.points.map { it.date })
        assertEquals(listOf(4_800L, 5_000L, 5_200L), item.points.map { it.amount })
    }

    @Test
    fun `latest lowest highest and average`() {
        val item = PriceHistory.build(
            listOf(line("Milk", 5_000, d1), line("Milk", 4_000, d2), line("Milk", 6_001, d3)),
        ).single()
        assertEquals(6_001L, item.latest)
        assertEquals(4_000L, item.lowest)
        assertEquals(6_001L, item.highest)
        assertEquals(5_000L, item.average) // 15001 / 3 rounded down
    }

    @Test
    fun `changePercent is from first to latest and truncated`() {
        val up = PriceHistory.build(listOf(line("Rice", 10_000, d1), line("Rice", 12_550, d2))).single()
        assertEquals(25, up.changePercent)
        val down = PriceHistory.build(listOf(line("Rice", 10_000, d1), line("Rice", 7_500, d2))).single()
        assertEquals(-25, down.changePercent)
    }

    @Test
    fun `changePercent is null with a single point`() {
        val item = PriceHistory.build(listOf(line("Rice", 10_000, d1))).single()
        assertNull(item.changePercent)
    }

    @Test
    fun `changePercent is null when the first amount is zero`() {
        val item = PriceHistory.build(listOf(line("Rice", 0, d1), line("Rice", 100, d2))).single()
        assertNull(item.changePercent)
    }

    @Test
    fun `lines with no usable name are skipped`() {
        val items = PriceHistory.build(listOf(line("1 kg", 100, d1), line("123", 100, d1)))
        assertTrue(items.isEmpty())
    }

    @Test
    fun `items are sorted by purchase count descending then label`() {
        val items = PriceHistory.build(
            listOf(
                line("Tea", 100, d1),
                line("Milk", 100, d1),
                line("Milk", 110, d2),
                line("Milk", 120, d3),
                line("Bread", 100, d1),
                line("Bread", 100, d2),
            ),
        )
        assertEquals(listOf("Milk", "Bread", "Tea"), items.map { it.label })
        assertEquals(listOf(3, 2, 1), items.map { it.points.size })
    }

    @Test
    fun `points keep merchant and original description`() {
        val item = PriceHistory.build(listOf(line("Sugar 1kg", 4_800, d1, merchant = "Big Bazaar"))).single()
        assertEquals("Big Bazaar", item.points.single().merchant)
        assertEquals("Sugar 1kg", item.points.single().description)
    }

    @Test
    fun `search matches a partial name case-insensitively`() {
        val items = PriceHistory.build(listOf(line("Sugar 1kg", 4_800, d1), line("Milk", 100, d1)))
        assertEquals(listOf("sugar"), PriceHistory.search(items, "sug").map { it.key })
        assertEquals(listOf("sugar"), PriceHistory.search(items, "SUGAR").map { it.key })
        assertTrue(PriceHistory.search(items, "zzz").isEmpty())
    }

    @Test
    fun `non-English lines form their own item and are found by search`() {
        val items = PriceHistory.build(
            listOf(
                line("പഴം 1 kg", 6_000, d1),
                line("പഴം", 6_500, d2),
                line("Sugar", 4_800, d1),
            ),
        )
        assertEquals(2, items.size)
        val banana = items.first { it.key == "പഴം" }
        assertEquals(listOf(6_000L, 6_500L), banana.points.map { it.amount })
        assertEquals(listOf("പഴം"), PriceHistory.search(items, "പഴ").map { it.key })
        assertEquals(listOf("പഴം"), PriceHistory.search(items, "പഴം 2").map { it.key })
    }

    @Test
    fun `blank search returns all items`() {
        val items = PriceHistory.build(listOf(line("Sugar", 4_800, d1), line("Milk", 100, d1)))
        assertEquals(items, PriceHistory.search(items, "  "))
    }

    @Test
    fun `price per unit compares kg with g and keeps pcs apart`() {
        val items = PriceHistory.build(
            listOf(
                PurchasedLine("Rice", 12_000, d1, "Shop A", quantityMilli = 2_000, unit = "KG", source = PurchaseSource.Bill(7)),
                PurchasedLine("Rice", 3_500, d2, "Shop B", quantityMilli = 500_000, unit = "G", source = PurchaseSource.Expense(9)),
                PurchasedLine("Rice", 1_000, d3, "Shop A", quantityMilli = 2_000, unit = "PCS"),
            ),
        )
        assertEquals(2, items.size)
        val kg = items.first { it.unit == com.homebudget.app.domain.inventory.StockUnit.KG }
        assertEquals(listOf(6_000L, 7_000L), kg.points.map { it.price }) // ₹60/kg, then 500 g for ₹35 = ₹70/kg
        assertEquals(listOf(12_000L, 3_500L), kg.points.map { it.amount })
        assertEquals(listOf(PurchaseSource.Bill(7), PurchaseSource.Expense(9)), kg.points.map { it.source })
        assertEquals(16, kg.changePercent)
        val pcs = items.first { it.unit == com.homebudget.app.domain.inventory.StockUnit.PCS }
        assertEquals(listOf(500L), pcs.points.map { it.price })
    }

    @Test
    fun `lines without a unit count per 1 and form their own history`() {
        val items = PriceHistory.build(
            listOf(
                line("Milk", 3_000, d1), // no quantity: counts as 1
                PurchasedLine("Milk", 15_000, d2, "Fresh Mart", quantityMilli = 5_000), // 5, no unit: ₹30 each
                PurchasedLine("Milk", 6_000, d3, "Fresh Mart", quantityMilli = 2_000, unit = "L"),
            ),
        )
        assertEquals(2, items.size)
        val noUnit = items.first { it.unit == null }
        assertEquals(listOf(3_000L, 3_000L), noUnit.points.map { it.price })
        assertNull(noUnit.changePercent?.takeIf { it != 0 })
        val litre = items.first { it.unit == com.homebudget.app.domain.inventory.StockUnit.L }
        assertEquals(3_000L, litre.latest)
    }
}

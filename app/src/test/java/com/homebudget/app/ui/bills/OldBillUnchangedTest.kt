package com.homebudget.app.ui.bills

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.ui.common.LineStock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** A bill from before Household stock: it opens, closes and saves again without changing anything. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class OldBillUnchangedTest : OldBillTestBase() {
    private val none = StockLink(null, false)

    /** Two groups, a quantity, a line left out and the app's own Missed item line. */
    private fun oldLines(): List<BillItem> {
        val travel = runBlocking {
            repos.categories().save(Category(0, "Made-up travel", CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = false))
        }
        return listOf(
            BillItem(position = 0, description = "Rice", amount = 1_000, categoryId = pantry, quantityMilli = 2_000, unit = "KG"),
            BillItem(position = 1, description = "Ticket", amount = 2_000, categoryId = travel),
            BillItem(position = 2, description = "Sugar", amount = 700, categoryId = pantry, included = false),
            BillItem(position = 3, description = "Missed item", amount = 500, categoryId = pantry, systemAdded = true),
        )
    }

    private fun oldBill() = runBlocking {
        bills.get(billId)!!.copy(merchant = "Made-up Mart", total = 3_500, billDate = LocalDateTime.of(2026, 11, 18, 19, 5))
    }

    /** Bill, lines, expenses, stock items and list, as stored. */
    private fun stored() = runBlocking {
        listOf(
            db.billDao().getAll(), db.billDao().getAllItems(), db.transactionDao().getAll(),
            db.stockDao().getAllItems(), db.shoppingDao().getAll(),
        )
    }

    /** The user has set up the same item since; the old lines are still not linked to it. */
    private fun addRiceToStockAndList() {
        runBlocking {
            db.stockDao().insertItem(
                InventoryItemEntity(uid = "rice", name = "Rice", nameKey = "rice", unit = StockUnit.KG, createdAt = 1, updatedAt = 1),
            )
        }
        listed("Rice")
    }

    private fun checkApprovedBill(householdStock: Boolean) {
        runBlocking {
            settings.setHouseholdStock(false)
            bills.approve(oldBill(), oldLines())
            settings.setHouseholdStock(householdStock)
        }
        addRiceToStockAndList()
        val before = stored()
        assertTrue(runBlocking { bills.items(billId) }.all { it.link == none })
        assertEquals(2, runBlocking { bills.transactionCount(billId) })

        val vm = open()
        if (householdStock) {
            await { vm.state.value.stock.parts[vm.state.value.lines[0].key.toString()] == LineStock.NotInStock }
        } else {
            // Longer than the pause before a preview.
            Thread.sleep(600)
            assertTrue(vm.state.value.stock.parts.isEmpty())
        }
        assertTrue(vm.state.value.stock.marks.isEmpty())
        assertFalse("Back would ask about changes", vm.state.value.dirty)
        assertEquals("Opening writes nothing", before, stored())

        vm.approve()
        await { "Bill updated: 2 expenses" in shown || vm.state.value.stockQuestion != null }
        assertNull("An unchanged line is not asked about", vm.state.value.stockQuestion)
        assertNull(vm.state.value.takeOffOffer)
        assertEquals("Saving unchanged writes the same", before, stored())
    }

    @Test
    fun anApprovedBillStaysTheSameWithHouseholdStockOff() = checkApprovedBill(householdStock = false)

    @Test
    fun anApprovedBillStaysTheSameWithHouseholdStockOn() = checkApprovedBill(householdStock = true)

    private fun checkDraftBill(householdStock: Boolean) {
        runBlocking {
            bills.saveDraft(oldBill(), oldLines())
            settings.setHouseholdStock(householdStock)
        }
        addRiceToStockAndList()
        val before = runBlocking { bills.items(billId) }
        assertTrue(before.all { it.link == none })

        val vm = open()
        if (householdStock) await { vm.state.value.stock.marks.isNotEmpty() } else Thread.sleep(600)
        assertFalse("Back would ask about changes", vm.state.value.dirty)

        vm.saveDraft()
        await { "Bill saved as draft" in shown }
        assertEquals("A draft links nothing until it is approved", before, runBlocking { bills.items(billId) })
        assertEquals(0, runBlocking { bills.transactionCount(billId) })
        assertEquals(listOf("rice"), runBlocking { db.stockDao().getAllItems() }.map { it.uid })
        assertEquals(listOf("Rice"), listNames())
    }

    @Test
    fun aDraftBillKeepsItsLinesWithHouseholdStockOff() = checkDraftBill(householdStock = false)

    @Test
    fun aDraftBillKeepsItsLinesWithHouseholdStockOn() = checkDraftBill(householdStock = true)
}

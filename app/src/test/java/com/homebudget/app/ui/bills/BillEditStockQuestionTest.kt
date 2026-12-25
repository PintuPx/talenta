package com.homebudget.app.ui.bills

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.StockLink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** "Add items to stock?" when an approved bill gets a new line. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class BillEditStockQuestionTest : OldBillTestBase() {
    private fun items() = runBlocking { bills.items(billId) }
    private fun stockNames() = runBlocking { db.stockDao().getAllItems().map { it.name } }
    private fun sugar() = items().first { it.description == "Sugar" }

    /** An approved bill with Rice, opened, with Sugar added and Update expenses tapped. */
    private fun askAboutSugar(): BillReviewViewModel {
        runBlocking {
            bills.approve(
                bills.get(billId)!!,
                listOf(BillItem(position = 0, description = "Rice", amount = 1_000, categoryId = pantry)),
            )
        }
        assertEquals(listOf("Rice"), stockNames())
        val vm = open()
        vm.addLine("Sugar", 500)
        vm.setCategory(vm.state.value.lines.last().key, pantry)
        vm.approve()
        await { vm.state.value.stockQuestion != null }
        assertEquals("Only the new line is asked about", listOf("Sugar"), vm.state.value.stockQuestion!!.lines.map { it.name })
        assertEquals("Nothing is saved yet", 1, items().size)
        return vm
    }

    private fun awaitUpdated() = await { "Bill updated: 1 expense" in shown }

    @Test
    fun aTickedLineIsAddedOnceAndNotAskedAboutAgain() {
        val vm = askAboutSugar()
        vm.selectAllStockLines()
        vm.addToStockAndSave()
        vm.addToStockAndSave()
        awaitUpdated()
        assertNotNull(sugar().link.itemUid)
        assertEquals(listOf("Rice", "Sugar"), stockNames().sorted())

        val before = items()
        shown.clear()
        val again = open()
        again.approve()
        awaitUpdated()
        assertNull(again.state.value.stockQuestion)
        assertEquals(before, items())
        assertEquals(listOf("Rice", "Sugar"), stockNames().sorted())
    }

    @Test
    fun saveWithoutAddingSavesTheLineAndLeavesTheStock() {
        askAboutSugar().saveWithoutAdding()
        awaitUpdated()
        assertNull(sugar().link.itemUid)
        assertNotNull("Rice stays in stock", items().first { it.description == "Rice" }.link.itemUid)
        assertEquals(listOf("Rice"), stockNames())
    }

    @Test
    fun leavingTheQuestionSavesNothing() {
        val vm = askAboutSugar()
        vm.dismissStockQuestion()
        assertNull(vm.state.value.stockQuestion)
        assertEquals(listOf("Rice"), items().map { it.description })
        assertEquals(listOf("Rice"), stockNames())
        assertTrue(shown.isEmpty())
        assertEquals("The review stays as typed", listOf("Rice", "Sugar"), vm.state.value.lines.map { it.description })
        assertEquals(StockLink(null, false), vm.state.value.lines.last().link)
    }
}

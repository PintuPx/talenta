package com.homebudget.app.ui.edit

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.ItemSheetResult
import com.homebudget.app.ui.common.LineStock
import com.homebudget.app.ui.common.NOT_STOCK_LINK
import com.homebudget.app.ui.common.StockFormEvent
import com.homebudget.app.ui.common.pickedLink
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** Stock marks and the Stock part of the item sheet in the expense form (B16). Made-up data only. */
@RunWith(AndroidJUnit4::class)
class EditStockMarksTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private var bank = 0L
    private var pantry = 0L
    private var travel = 0L

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
        bank = kit.account("Bank", opening = 100_000)
        pantry = group("Made-up pantry", track = true)
        travel = group("Made-up travel", track = false)
        stockOn(true)
        runBlocking { kit.db.stockDao().insertItem(item("oil", "Oil", StockUnit.L)) }
    }

    @After
    fun tearDown() = kit.close()

    private fun group(name: String, track: Boolean) = runBlocking {
        kit.repos.categories().save(Category(0, name, CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = track))
    }

    private fun stockOn(on: Boolean) = runBlocking { kit.settings.setHouseholdStock(on) }

    /** An item without a count. */
    private fun item(uid: String, name: String, unit: StockUnit) =
        InventoryItemEntity(uid = uid, name = name, nameKey = name.lowercase(), unit = unit, createdAt = 1, updatedAt = 1)

    /** A new expense of 120 with one line. */
    private fun withLine(name: String, group: Long = pantry, h: SavedStateHandle = kit.handle()): EditTransactionViewModel {
        val vm = kit.open(h)
        vm.setAmount("120")
        vm.setAccount(bank)
        vm.addItems()
        val uid = vm.lineUid()
        vm.setLineItem(uid, name)
        vm.setLineCategory(uid, group)
        vm.setLineAmount(uid, "120")
        return vm
    }

    private fun EditTransactionViewModel.lineUid() = state.value.lines.single().uid
    private fun EditTransactionViewModel.part() = state.value.stock.parts[lineUid()]
    private fun EditTransactionViewModel.linkedName() = (part() as? LineStock.Linked)?.name
    private fun EditTransactionViewModel.mark() = state.value.stock.marks[lineUid()]
    private fun await(condition: () -> Boolean) = assertTrue(kit.waitUntil(condition))
    private fun EditTransactionViewModel.nextScreen() = runBlocking { withTimeout(10_000) { stockScreens.first() } }
    /** The one expense as an edit reads it: lists are read without the items' uids. */
    private fun stored() = runBlocking { kit.repos.transactions().get(kit.allTransactions().single().id)!! }
    private fun storedLink() = stored().lines.single().link
    private fun stockUids() = runBlocking { kit.db.stockDao().getAllItems().map { it.uid } }

    @Test
    fun aTrackedLineShowsItsItemOrNewItem() {
        val vm = withLine("Oil")
        await { vm.mark()?.itemUid == "oil" }
        assertEquals("Oil", vm.linkedName())

        vm.setLineItem(vm.lineUid(), "Rice")
        await { vm.mark().let { it != null && it.itemUid == null } }
        assertTrue(vm.part() is LineStock.NewItem)
        assertEquals("Marks write nothing", listOf("oil"), stockUids())
    }

    @Test
    fun anUntrackedGroupAndHouseholdStockOffShowNothing() {
        val vm = withLine("Oil")
        await { vm.mark() != null }
        vm.setLineCategory(vm.lineUid(), travel)
        await { vm.mark() == null }
        assertNull(vm.part())

        vm.setLineCategory(vm.lineUid(), pantry)
        await { vm.mark() != null }
        stockOn(false)
        await { vm.mark() == null }
        assertNull(vm.part())
    }

    @Test
    fun anotherItemIsLinkedAtOnceAndSaved() {
        runBlocking { kit.db.stockDao().insertItem(item("ghee", "Ghee", StockUnit.KG)) }
        val vm = withLine("Oil")
        vm.loadStockChoices()
        await { vm.state.value.stock.choices != null }
        assertEquals(listOf("Ghee", "Oil"), vm.state.value.stock.choices!!.map { it.name })

        vm.chooseStockItem(vm.lineUid(), "ghee")
        await { vm.linkedName() == "Ghee" }
        kit.saveAndWait(vm)
        assertEquals(pickedLink("ghee"), storedLink())
    }

    @Test
    fun notAStockItemStaysOnTheLineAndIsSaved() {
        val vm = withLine("Rice")
        await { vm.mark() != null }
        vm.notAStockItem(vm.lineUid())
        await { vm.part() == LineStock.NotStock && vm.mark() == null }
        kit.saveAndWait(vm)
        assertEquals(NOT_STOCK_LINK, storedLink())
        assertEquals(listOf("oil"), stockUids())
    }

    @Test
    fun addToStockLinksTheItemWithThatNameAndAsksForItsCount() {
        val vm = withLine("Oil")
        vm.notAStockItem(vm.lineUid())
        vm.addLineToStock(vm.lineUid())
        assertEquals(StockFormEvent.SetStock("oil"), vm.nextScreen())
        assertEquals(pickedLink("oil"), vm.state.value.lines.single().link)
        await { vm.part() is LineStock.Linked && !vm.state.value.stock.busy }
        assertNull(vm.state.value.stock.notice)
    }

    @Test
    fun anUnknownNameOpensAddStockItemAndTheNewItemComesBackAfterProcessDeath() {
        val h = kit.handle()
        val vm = withLine("Rice", h = h)
        vm.applyItemSheet(vm.lineUid(), ItemSheetResult("120", 2_000, "KG"))
        vm.notAStockItem(vm.lineUid())
        vm.addLineToStock(vm.lineUid())
        assertEquals(StockFormEvent.AddItem("Rice", "KG", pantry), vm.nextScreen())
        assertEquals("Unchanged until the item is there", NOT_STOCK_LINK, vm.state.value.lines.single().link)
        vm.flushDraft()

        runBlocking { kit.db.stockDao().insertItem(item("rice", "Rice", StockUnit.KG)) }
        val back = kit.open(h)
        back.onStockItemAdded("rice")
        await { back.state.value.lines.single().link == pickedLink("rice") }

        // Handed over once: a second hand-over changes nothing.
        back.notAStockItem(back.lineUid())
        back.onStockItemAdded("rice")
        assertEquals(NOT_STOCK_LINK, back.state.value.lines.single().link)
    }

    @Test
    fun addToStockInAnUntrackedGroupSaysPurchasesDontUpdateIt() {
        val vm = withLine("Oil", group = travel)
        vm.notAStockItem(vm.lineUid())
        await { vm.part() == LineStock.NotStock }
        vm.addLineToStock(vm.lineUid())
        await { vm.state.value.stock.notice?.text == "Purchases don't update this item" }
        await { vm.part() == null }

        vm.onItemSheetClosed()
        await { vm.state.value.stock.notice == null }
    }

    @Test
    fun anOldExpenseWithoutLinksOpensClosesAndSavesUnchanged() {
        // Saved before Household stock was used.
        stockOn(false)
        val id = runBlocking {
            kit.repos.transactions().save(
                Transaction(
                    type = TransactionType.EXPENSE, amount = 30_000, accountId = bank, payee = "Shop A",
                    occurredAt = LocalDateTime.of(2026, 11, 1, 9, 30),
                    lines = listOf(
                        ExpenseLine(item = "Rice", amount = 10_000, categoryId = pantry),
                        ExpenseLine(item = "Oil", amount = 20_000, categoryId = pantry),
                    ),
                ),
            )
        }
        val before = kit.allTransactions().single()
        assertTrue(before.lines.all { it.link == StockLink(null, false) })

        listOf(false, true).forEach { on ->
            stockOn(on)
            val vm = kit.open(kit.handle(id = id))
            // Longer than the pause before a preview.
            Thread.sleep(600)
            assertTrue("Household stock $on", vm.state.value.stock.marks.isEmpty())
            assertTrue("Household stock $on", vm.state.value.stock.parts.isEmpty())
            assertEquals(BackDecision.LEAVE, vm.onBack())
            kit.saveAndWait(vm)
            val after = kit.allTransactions().single()
            assertEquals(before.amount, after.amount)
            assertEquals(before.lines.map { it.copy(id = 0) }, after.lines.map { it.copy(id = 0) })
            assertEquals(listOf("oil"), stockUids())
        }
    }

    @Test
    fun aLinkedExpenseSavedUnchangedKeepsItsLinkAndTheStock() {
        runBlocking { kit.repos.stock().setStock("oil", Quantity(1_000, StockUnit.L)) }
        val first = withLine("Oil")
        first.applyItemSheet(first.lineUid(), ItemSheetResult("120", 2_000, "L"))
        kit.saveAndWait(first)
        val before = stored()
        val stockBefore = runBlocking { kit.repos.stock().observeItem("oil").first()!!.recorded }
        assertEquals("oil", before.lines.single().link.itemUid)

        val again = kit.open(kit.handle(id = before.id))
        assertEquals(BackDecision.LEAVE, again.onBack())
        kit.saveAndWait(again)

        assertEquals(before.lines.single().link, storedLink())
        assertEquals(stockBefore, runBlocking { kit.repos.stock().observeItem("oil").first()!!.recorded })
        assertEquals(listOf("oil"), stockUids())
    }

    @Test
    fun anOldLineWhoseNameIsMarkedSaysNotAStockItemAndCanBeAdded() {
        stockOn(false)
        kit.saveAndWait(withLine("Oil"))
        val id = kit.allTransactions().single().id
        stockOn(true)
        runBlocking { kit.repos.stock().notAStockItem("oil") }
        // Removed for good when nothing refers to it, so the item is there again under its marked name.
        if ("oil" !in stockUids()) runBlocking { kit.db.stockDao().insertItem(item("oil", "Oil", StockUnit.L)) }

        val vm = kit.open(kit.handle(id = id))
        await { vm.part() == LineStock.NotStock }
        assertNull(vm.mark())
        assertEquals("Opening changes nothing", BackDecision.LEAVE, vm.onBack())
        assertEquals(StockLink(null, false), vm.state.value.lines.single().link)

        vm.addLineToStock(vm.lineUid())
        await { vm.linkedName() == "Oil" }
        assertEquals(pickedLink("oil"), vm.state.value.lines.single().link)
    }
}

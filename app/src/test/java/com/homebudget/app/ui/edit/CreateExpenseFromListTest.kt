package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.ItemSheetResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Create expense from the shopping list, and what the list says after the save (B17 part c). Made-up data only. */
@RunWith(AndroidJUnit4::class)
class CreateExpenseFromListTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private var bank = 0L
    private var pantry = 0L

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
        bank = kit.account("Bank", opening = 100_000)
        pantry = runBlocking {
            kit.repos.categories().save(Category(0, "Made-up pantry", CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = true))
        }
    }

    @After
    fun tearDown() = kit.close()

    private fun listed(name: String, milli: Long? = null, unit: StockUnit? = null): String = runBlocking {
        kit.repos.shopping().save(ShoppingEntry("", name, milli, unit, ShoppingPriority.NEEDED, null, null, pantry))
    }

    private fun onList() = runBlocking { kit.repos.shopping().observeList().first() }
    private fun fromList(vararg uids: String) = kit.open(kit.handle(listUids = uids.toList()))

    private fun price(vm: EditTransactionViewModel, vararg amounts: String) {
        vm.setAccount(bank)
        vm.state.value.lines.zip(amounts).forEach { (line, amount) -> vm.setLineAmount(line.uid, amount) }
        vm.setAmount(amounts.sumOf { it.toInt() }.toString())
    }

    /** An expense of 100 typed by hand. */
    private fun typed(name: String): EditTransactionViewModel {
        val vm = kit.open()
        vm.setAmount("100")
        vm.setAccount(bank)
        vm.addItems()
        val uid = vm.state.value.lines.single().uid
        vm.setLineItem(uid, name)
        vm.setLineCategory(uid, pantry)
        vm.setLineAmount(uid, "100")
        return vm
    }

    private fun EditTransactionViewModel.saveUntilAsked() {
        save()
        assertTrue(kit.waitUntil { state.value.takeOffOffer != null })
    }

    private fun EditTransactionViewModel.awaitDone() = runBlocking { withTimeout(10_000) { done.first() } }
    private fun said(text: String) = assertTrue("Said: ${kit.shown}", kit.waitUntil { text in kit.shown })

    @Test
    fun tickedItemsBecomeLinesWithoutAPriceAndAnUntouchedFormJustCloses() {
        val rice = listed("Rice", 5_000, StockUnit.KG)
        val milk = listed("Milk")
        listed("Salt")

        val vm = fromList(rice, milk)

        val s = vm.state.value
        assertEquals(TransactionType.EXPENSE, s.type)
        assertEquals("", s.amountText)
        assertEquals(setOf("Rice", "Milk"), s.lines.map { it.item }.toSet())
        assertTrue(s.lines.all { it.amountText.isEmpty() && it.categoryId == pantry })
        val line = s.lines.first { it.item == "Rice" }
        assertEquals(5_000L, line.quantityMilli)
        assertEquals("KG", line.unit)
        assertEquals(rice, line.listUid)
        assertTrue(kit.shown.isEmpty())
        assertEquals(BackDecision.LEAVE, vm.onBack())
        assertEquals("Opening the form changes nothing", 3, onList().size)
    }

    @Test
    fun itemsThatAreGoneAreCounted() {
        val rice = listed("Rice")
        val vm = fromList(rice, "gone-1")
        assertEquals(listOf("Rice"), vm.state.value.lines.map { it.item })
        said("1 item is no longer on the shopping list.")

        fromList("gone-1", "gone-2")
        said("2 items are no longer on the shopping list.")
    }

    @Test
    fun aRestoredFormKeepsWhatWasTypedAndIsNotFilledAgain() {
        val h = kit.handle(listUids = listOf(listed("Rice"), listed("Milk")))
        val vm = kit.open(h)
        vm.removeLine(vm.state.value.lines.first { it.item == "Milk" }.uid)
        vm.setLineAmount(vm.state.value.lines.single().uid, "90")
        vm.flushDraft()

        val back = kit.open(h).state.value.lines.single()

        assertEquals("Rice", back.item)
        assertEquals("90", back.amountText)
        assertNotNull(back.listUid)
    }

    @Test
    fun boughtItemsLeaveTheListWithTheSaveAndNothingIsAsked() {
        val vm = fromList(listed("Rice"), listed("Milk"))
        price(vm, "100", "50")
        kit.saveAndWait(vm)
        said("Expense saved. 2 items bought.")
        assertNull(vm.state.value.takeOffOffer)
        assertTrue(onList().isEmpty())
        assertEquals(15_000L, kit.allTransactions().single().amount)
    }

    @Test
    fun aPartBoughtItemStaysWithTheRest() {
        val vm = fromList(listed("Rice", 5_000, StockUnit.KG))
        vm.applyItemSheet(vm.state.value.lines.single().uid, ItemSheetResult("100", 2_000, "KG"))
        price(vm, "100")
        kit.saveAndWait(vm)
        said("Expense saved. 1 item still on the list.")
        assertEquals(3_000L, onList().single().quantityMilli)
    }

    @Test
    fun aHandTypedLineOnTheListAsksAndYesTakesItOff() {
        listed("Rice")
        val vm = typed("Rice")
        vm.saveUntilAsked()
        assertEquals("Saved before the question", 1, kit.allTransactions().size)
        assertEquals(1, onList().size)

        vm.takeBoughtItemsOff()
        vm.takeBoughtItemsOff()
        vm.awaitDone()

        said("Expense saved. 1 item bought.")
        assertTrue(onList().isEmpty())
    }

    @Test
    fun noKeepsTheListAndSaysOnlyThatItWasSaved() {
        listed("Rice")
        val vm = typed("Rice")
        vm.saveUntilAsked()
        vm.keepListAsItIs()
        vm.awaitDone()
        said("Transaction saved")
        assertEquals(1, onList().size)
    }

    @Test
    fun aFailedListUpdateKeepsTheExpenseAndClaimsNothingAboutTheList() {
        listed("Rice")
        val vm = typed("Rice")
        vm.saveUntilAsked()
        listOf("UPDATE", "DELETE").forEach { write ->
            kit.db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER forced_$write BEFORE $write ON shopping_items BEGIN SELECT RAISE(ABORT, 'forced'); END",
            )
        }
        vm.takeBoughtItemsOff()
        vm.awaitDone()
        said("Couldn't update the shopping list.")
        said("Transaction saved")
        assertTrue(kit.shown.none { "bought" in it })
        assertEquals(1, kit.allTransactions().size)
        assertEquals(1, onList().size)
    }

    @Test
    fun editingASavedExpenseNeverAsks() {
        kit.saveAndWait(typed("Rice"))
        listed("Rice")
        val vm = kit.open(kit.handle(id = kit.allTransactions().single().id))
        vm.setNote("Made-up note")
        kit.saveAndWait(vm)
        said("Transaction updated")
        assertNull(vm.state.value.takeOffOffer)
        assertEquals(1, onList().size)
    }

    @Test
    fun aListThatCantBeReadOpensAnExpenseWithoutLines() {
        val uid = listed("Rice")
        kit.db.openHelper.writableDatabase.execSQL("ALTER TABLE shopping_items RENAME TO made_up_gone")
        val vm = fromList(uid)
        said("Could not load the shopping list")
        assertTrue(vm.state.value.lines.isEmpty())
        assertEquals("", vm.state.value.amountText)
        assertTrue(kit.shown.none { "no longer" in it })
    }

    @Test
    fun leavingAChangedFormKeepsTheListAndSavesNothing() {
        val vm = fromList(listed("Rice"), listed("Milk"))
        price(vm, "100", "50")
        vm.onBack()
        assertTrue(kit.allTransactions().isEmpty())
        assertEquals(setOf("Rice", "Milk"), onList().map { it.name }.toSet())
    }

    @Test
    fun aRefusedSaveAsksNothingAndKeepsTheList() {
        val vm = fromList(listed("Rice"))
        vm.setAmount("100")
        // The line has no price.
        vm.save()
        Thread.sleep(300)
        assertNull(vm.state.value.takeOffOffer)
        assertTrue(kit.allTransactions().isEmpty())
        assertEquals(1, onList().size)
    }

    @Test
    fun twoQuickTapsOnSaveMakeOneExpense() {
        listed("Rice")
        val vm = typed("Rice")
        vm.save()
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.takeOffOffer != null })
        vm.save()
        vm.takeBoughtItemsOff()
        vm.awaitDone()
        assertEquals(1, kit.allTransactions().size)
        assertTrue(onList().isEmpty())
    }
}

package com.homebudget.app.ui.edit

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.shopping.PurchaseContext
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.ItemSheetResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** The form's side of the purchase save: the new entry's uid, saving again and the carried stock fields. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class EditTransactionPurchaseSaveTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private var bank = 0L
    private var food = 0L
    private var home = 0L

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
        bank = kit.account("Bank", opening = 100_000)
        food = kit.category("Made-up food")
        home = kit.category("Made-up home")
    }

    @After
    fun tearDown() = kit.close()

    private fun filled(h: SavedStateHandle = kit.handle(), amount: String = "120"): EditTransactionViewModel {
        val vm = kit.open(h)
        vm.setAmount(amount)
        vm.setAccount(bank)
        vm.setCategory(food)
        return vm
    }

    /** What [filled] saves, as another save of the same form would give it. */
    private fun entryOf(vm: EditTransactionViewModel, amount: Long) = vm.state.value.let { s ->
        Transaction(
            type = TransactionType.EXPENSE, amount = amount, accountId = bank, categoryId = food,
            paymentMethodId = s.paymentMethodId, purposeId = s.purposeId, occurredAt = LocalDateTime.of(s.date, s.time),
        )
    }

    private fun saveElsewhere(vm: EditTransactionViewModel, amount: Long) = runBlocking {
        kit.repos.transactions().savePurchase(entryOf(vm, amount), purchase = PurchaseContext(vm.state.value.newUid, emptyMap()))
    }

    private fun reopenClosesAsSaved(h: SavedStateHandle) {
        kit.shown.clear()
        val again = kit.open(h, awaitLoad = false)
        runBlocking { withTimeout(10_000) { again.done.first() } }
        assertTrue(kit.waitUntil { "Already saved" in kit.shown })
        // Never loaded, so nothing could be typed.
        assertTrue(again.state.value.loading)
        assertNull(again.state.value.savedDifferentlyId)
    }

    private fun draftWithLine(line: DraftLine) = EditFormDraft(
        type = "EXPENSE", amountText = "120", accountId = bank, date = "2026-11-20", time = "10:00",
        lines = listOf(line), privateSpace = false, newUid = "made-up-new",
    )

    private fun openDraft(line: DraftLine): EditTransactionViewModel {
        val draft = draftWithLine(line).encode()
        return kit.open(kit.handle().also { it["editForm"] = draft; it["editFormBaseline"] = draft })
    }

    private val linkedLine = DraftLine(
        uid = "line-1", item = "Rice", amountText = "120", stockItemUid = "made-up-item", listUid = "made-up-list",
    )

    // The uid

    @Test
    fun aNewEntryIsStoredUnderItsUidAndASavedEntryHasNone() {
        val vm = filled()
        val uid = vm.state.value.newUid
        assertTrue(uid.isNotBlank())
        assertEquals(BackDecision.ASK_DISCARD, vm.onBack())

        kit.saveAndWait(vm)

        val id = kit.allTransactions().single().id
        assertEquals(uid, runBlocking { kit.repos.transactions().uid(id) })
        assertEquals("", kit.open(kit.handle(id = id)).state.value.newUid)

        val copy = kit.open(kit.handle().also { it["duplicateOf"] = id }).state.value
        assertTrue(copy.newUid.isNotBlank())
        assertNotEquals(uid, copy.newUid)
    }

    @Test
    fun anOlderDraftGetsAUidAndIsNotChanged() {
        val old = EditFormDraft(type = "EXPENSE", accountId = bank, date = "2026-11-20", time = "10:00", privateSpace = false).encode()

        val vm = kit.open(kit.handle().also { it["editForm"] = old; it["editFormBaseline"] = old })

        assertTrue(vm.state.value.newUid.isNotBlank())
        assertEquals(BackDecision.LEAVE, vm.onBack())
    }

    @Test
    fun restoreAfterDiscardKeepsTheUid() {
        val vm = kit.open()
        vm.setAmount("120")
        val uid = vm.state.value.newUid
        assertEquals(BackDecision.LEAVE_AND_KEEP, vm.onBack())

        val restored = kit.open(kit.handle().also { it["restoreToken"] = 1L })

        assertEquals("120", restored.state.value.amountText)
        assertEquals(uid, restored.state.value.newUid)
    }

    // Saving again

    @Test
    fun afterProcessDeathAnUnchangedSavedEntryOnlySaysSoAndCloses() {
        val h = kit.handle()
        kit.saveAndWait(filled(h))
        h["editFormDialog"] = SaveDialog.DUPLICATE.name

        reopenClosesAsSaved(h)

        assertEquals(1, kit.allTransactions().size)
    }

    @Test
    fun movedToTheOtherSpaceOnlySaysAlreadySaved() {
        val h = kit.handle()
        val vm = filled(h)
        kit.saveAndWait(vm)
        vm.setAmount("125")
        vm.flushDraft()
        runBlocking { kit.repos.transactions().moveSpace(kit.allTransactions().single().id, true) }

        reopenClosesAsSaved(h)
    }

    @Test
    fun afterProcessDeathOtherValuesKeepTheFormAndAsk() {
        val h = kit.handle()
        val vm = filled(h)
        kit.saveAndWait(vm)
        val id = kit.allTransactions().single().id
        vm.setAmount("125")
        vm.flushDraft()
        h["editFormDialog"] = SaveDialog.DUPLICATE.name

        val again = kit.open(h)

        assertEquals(id, again.state.value.savedDifferentlyId)
        assertNull(again.state.value.pendingDialog)
        assertEquals("125", again.state.value.amountText)
    }

    @Test
    fun aHalfFilledRestoredFormNeverHasTheSavedValues() {
        val h = kit.handle()
        val vm = filled(h)
        kit.saveAndWait(vm)
        vm.setAmount("")
        vm.flushDraft()

        val again = kit.open(h)

        assertEquals(kit.allTransactions().single().id, again.state.value.savedDifferentlyId)
        assertEquals("", again.state.value.amountText)
    }

    @Test
    fun savingTheSameValuesAgainSaysAlreadySaved() {
        val vm = filled()
        saveElsewhere(vm, 12_000)

        kit.saveAndWait(vm)

        assertTrue(kit.waitUntil { "Already saved" in kit.shown })
        assertEquals(1, kit.allTransactions().size)
    }

    @Test
    fun savingOtherValuesWritesNothingAndKeepsTheForm() {
        val vm = filled(amount = "125")
        saveElsewhere(vm, 12_000)

        vm.save()

        assertTrue(kit.waitUntil { vm.state.value.savedDifferentlyId != null && !vm.state.value.saving })
        assertEquals("125", vm.state.value.amountText)
        assertEquals(12_000L, kit.allTransactions().single().amount)
        assertEquals(kit.allTransactions().single().id, vm.state.value.savedDifferentlyId)

        vm.dismissSavedDifferently()
        assertNull(vm.state.value.savedDifferentlyId)
        assertEquals("125", vm.state.value.amountText)
    }

    @Test
    fun aStorageErrorKeepsTheForm() {
        val vm = filled()
        kit.db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER made_up_failure BEFORE INSERT ON transactions BEGIN SELECT RAISE(ABORT, 'made up'); END",
        )

        vm.save()

        assertTrue(kit.waitUntil { vm.state.value.generalError == SAVE_FAILED && !vm.state.value.saving })
        assertEquals("120", vm.state.value.amountText)
        assertTrue(kit.allTransactions().isEmpty())
    }

    // Item lines

    @Test
    fun anUnpickedLinkIsClearedByANewNameOrGroupAndThePickedOneStays() {
        val renamed = openDraft(linkedLine)
        renamed.setLineItem("line-1", "Sugar")
        renamed.state.value.lines.single().let {
            assertEquals(StockLink(null, false), it.link)
            assertEquals("made-up-list", it.listUid)
        }

        val regrouped = openDraft(linkedLine)
        regrouped.setLineCategory("line-1", home)
        assertEquals(StockLink(null, false), regrouped.state.value.lines.single().link)

        val picked = openDraft(linkedLine.copy(stockPicked = true))
        picked.setLineItem("line-1", "Sugar")
        picked.setLineCategory("line-1", home)
        assertEquals(StockLink("made-up-item", true), picked.state.value.lines.single().link)
    }

    @Test
    fun duplicateCopiesTheLinkAndPackButNotTheListItem() {
        val id = runBlocking {
            kit.repos.transactions().save(
                Transaction(
                    type = TransactionType.EXPENSE, amount = 12_000, accountId = bank,
                    occurredAt = LocalDateTime.of(2026, 11, 1, 9, 30),
                    lines = listOf(
                        ExpenseLine(
                            item = "Rice", categoryId = food, amount = 12_000,
                            link = StockLink(null, true), packMilli = 500, packUnit = "KG",
                        ),
                    ),
                ),
            )
        }

        val line = kit.open(kit.handle().also { it["duplicateOf"] = id }).state.value.lines.single()

        assertEquals(StockLink(null, true), line.link)
        assertEquals(500L, line.packMilli)
        assertEquals("KG", line.packUnit)
        assertNull(line.listUid)
    }

    /** A group whose items are tracked, so only the Household stock switch decides whether a line is linked. */
    private fun trackedCategory(): Long = runBlocking {
        kit.repos.categories().save(
            Category(
                name = "Made-up pantry", kind = CategoryKind.EXPENSE, iconKey = "home",
                colorArgb = 0xFF336699, trackStock = true,
            ),
        )
    }

    @Test
    fun savingAgainAfterANewStockItemSaysAlreadySaved() {
        runBlocking { kit.settings.setHouseholdStock(true) }
        val pantry = trackedCategory()
        val h = kit.handle()
        val vm = kit.open(h)
        vm.setAccount(bank)
        vm.setAmount("120")
        vm.addItems()
        val uid = vm.state.value.lines.single().uid
        vm.setLineItem(uid, "Rice")
        vm.setLineCategory(uid, pantry)
        vm.applyItemSheet(uid, ItemSheetResult(amountText = "120", quantityMilli = 2_000, unit = "KG"))
        kit.saveAndWait(vm)
        assertEquals("Rice", runBlocking { kit.db.stockDao().getAllItems() }.single().name)

        reopenClosesAsSaved(h)

        assertEquals(1, kit.allTransactions().size)
        assertEquals(1, runBlocking { kit.db.stockDao().getAllItems() }.size)
    }

    @Test
    fun withHouseholdStockOffTheSaveCarriesNothingNew() {
        val pantry = trackedCategory()
        val vm = kit.open()
        vm.setAccount(bank)
        vm.setAmount("120")
        vm.addItems()
        val uid = vm.state.value.lines.single().uid
        vm.setLineItem(uid, "Rice")
        vm.setLineAmount(uid, "120")
        vm.setLineCategory(uid, pantry)

        kit.saveAndWait(vm)

        val id = kit.allTransactions().single().id
        val line = runBlocking { kit.repos.transactions().get(id)!!.lines.single() }
        assertEquals(StockLink(null, false), line.link)
        assertNull(line.packMilli)
        assertNull(line.packUnit)
        assertTrue(runBlocking { kit.db.stockDao().getAllItems() }.isEmpty())
    }
}

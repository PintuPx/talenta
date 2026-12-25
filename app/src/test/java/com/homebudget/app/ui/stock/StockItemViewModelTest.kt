package com.homebudget.app.ui.stock

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.inventory.PackSize
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockItemRef
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.inventory.UseRate
import com.homebudget.app.ui.household.HouseholdViewModelTestBase
import com.homebudget.app.ui.household.stockItem
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** The item page (B16 Acceptance 19, 20, 48). */
@RunWith(AndroidJUnit4::class)
class StockItemViewModelTest : HouseholdViewModelTestBase() {

    private fun vm(
        item: StockItemDetails = stockItem("rice"),
        handle: SavedStateHandle = SavedStateHandle(mapOf("uid" to "rice")),
    ): StockItemViewModel {
        stock.put(item)
        val vm = track(StockItemViewModel(stock, shopping, categories, messages, space, today, handle))
        collect(vm.state)
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun StockItemViewModel.openAndSave(kind: ItemDialogKind, text: String) {
        open(kind)
        setText(text)
        save()
    }

    private fun StockItemViewModel.dialog() = state.value.dialog

    // ---- settings ----

    @Test
    fun aSettingOpensWithItsValueAndOnlyThatChanges() {
        val vm = vm(stockItem("rice", lowStockMilli = 2_000, keepDays = 30))
        vm.open(ItemDialogKind.LOW_LEVEL)
        eventually { assertEquals("2", vm.dialog()!!.text) }
        vm.setText("1.5")
        vm.save()
        eventually { assertNull(vm.dialog()) }
        val saved = stock.settings.single()
        assertEquals(1_500L, saved.lowStockMilli)
        assertEquals(30, saved.keepDays)
        assertEquals(StockUnit.KG, saved.unit)
    }

    @Test
    fun emptySettingsMeanNone() {
        val vm = vm(stockItem("rice", lowStockMilli = 2_000, keepDays = 30))
        vm.openAndSave(ItemDialogKind.LOW_LEVEL, "")
        vm.openAndSave(ItemDialogKind.KEEP_DAYS, "")
        vm.openAndSave(ItemDialogKind.PACK, "")
        assertEquals(0L, stock.settings[0].lowStockMilli)
        assertNull(stock.settings[1].keepDays)
        assertNull(stock.settings[2].pack)
    }

    @Test
    fun wrongSettingsAreRefusedInTheSheet() {
        val vm = vm()
        listOf(ItemDialogKind.KEEP_DAYS to "0", ItemDialogKind.KEEP_DAYS to "3651", ItemDialogKind.LOW_LEVEL to "x", ItemDialogKind.RENAME to " ")
            .forEach { (kind, text) ->
                vm.openAndSave(kind, text)
                eventually { assertNotNull("$kind $text", vm.dialog()?.error) }
            }
        // A pack size needs a unit.
        vm.openAndSave(ItemDialogKind.PACK, "500")
        eventually { assertNotNull(vm.dialog()?.error) }
        assertTrue(stock.calls.isEmpty())
        vm.setDialogUnit(StockUnit.G)
        vm.save()
        assertEquals(PackSize(500_000, StockUnit.G), stock.settings.single().pack)
    }

    @Test
    fun aNewUnitIsSentWithTheOldLowLevelSoItIsConverted() {
        val vm = vm(stockItem("rice", lowStockMilli = 2_000))
        vm.open(ItemDialogKind.UNIT)
        vm.setUnit(StockUnit.G)
        assertEquals(StockUnit.G, stock.settings.single().unit)
        assertEquals(2_000L, stock.settings.single().lowStockMilli)
    }

    @Test
    fun aRefusalWithoutAFieldClosesTheDialogAndIsShown() {
        val vm = vm()
        stock.refusal = "Fake refusal."
        val actions = listOf<Pair<ItemDialogKind, () -> Unit>>(
            ItemDialogKind.UNIT to { vm.setUnit(StockUnit.L) },
            ItemDialogKind.CATEGORY to { vm.setCategory(1) },
            ItemDialogKind.ARCHIVE to { vm.archive() },
            ItemDialogKind.NOT_STOCK to { vm.notAStockItem() },
        )
        actions.forEachIndexed { i, (kind, act) ->
            vm.open(kind)
            act()
            eventually { assertNull("$kind", vm.dialog()) }
            assertEquals(i + 1, shown.size)
            assertEquals("Fake refusal.", shown.last().text)
        }
        eventually { assertFalse(vm.state.value.closed) }
    }

    // ---- daily use ----

    @Test
    fun useAndDaysAreSavedAsTyped() {
        val vm = vm()
        vm.open(ItemDialogKind.USE)
        vm.setDialogUnit(StockUnit.G)
        vm.setText("500")
        eventually { assertEquals("10", vm.useValues(vm.state.value.item!!, vm.dialog()!!).lasts) }
        vm.save()
        assertEquals(listOf(Quantity(500_000, StockUnit.G) to 1), stock.uses)
    }

    @Test
    fun aUseOfZeroIsNotUsedRegularly() {
        val vm = vm()
        vm.openAndSave(ItemDialogKind.USE, "0")
        assertEquals(listOf(Quantity(0, StockUnit.KG) to 1), stock.uses)
    }

    @Test
    fun lastsIsSavedAsTheStockPerThatManyDays() {
        val item = stockItem("rice", recordedMilli = 6_000, estimateMilli = 5_000,
            use = UseRate(LocalDate.of(2026, 12, 1), Quantity(500_000, StockUnit.G), 1))
        val vm = vm(item)
        vm.open(ItemDialogKind.USE)
        eventually { assertEquals("500", vm.dialog()!!.text) }
        vm.setLasts("5")
        // Shown in grams, the unit beside the field.
        eventually { assertEquals(UseValues("5000", "5", "5"), vm.useValues(item, vm.dialog()!!)) }
        vm.save()
        assertEquals(listOf(Quantity(5_000, StockUnit.KG) to 5), stock.uses)
    }

    @Test
    fun lastsNeedsSomeStock() {
        listOf(0L, null).forEach { recorded ->
            val item = stockItem("rice", recordedMilli = recorded)
            val vm = vm(item)
            vm.open(ItemDialogKind.USE)
            vm.setLasts("5")
            eventually { assertEquals("", vm.useValues(item, vm.dialog()!!).use) }
            vm.save()
            eventually { assertNotNull(vm.dialog()?.error) }
        }
        assertTrue(stock.uses.isEmpty())
    }

    @Test
    fun daysMustBeFromOneTo3650() {
        val vm = vm()
        vm.open(ItemDialogKind.USE)
        vm.setText("1")
        listOf("0", "3651", "").forEach {
            vm.setDays(it)
            vm.save()
            eventually { assertNotNull(it, vm.dialog()?.error) }
        }
        assertTrue(stock.uses.isEmpty())
    }

    @Test
    fun editUseOpensTheSheetOnce() {
        val handle = SavedStateHandle(mapOf("uid" to "rice", "editUse" to true))
        val first = vm(handle = handle)
        eventually { assertEquals(ItemDialogKind.USE, first.dialog()?.kind) }
        first.dismiss()
        val second = vm(handle = handle)
        eventually { assertNull(second.dialog()) }
    }

    @Test
    fun setStockOpensOnceWhenAddToStockAsksForACount() {
        val handle = SavedStateHandle(mapOf("uid" to "rice", "setStock" to true))
        val first = vm(handle = handle)
        collect(first.setStock.state)
        eventually { assertEquals("", first.setStock.state.value?.draft?.amount) }
        first.setStock.dismiss()
        val second = vm(handle = handle)
        collect(second.setStock.state)
        eventually { assertNotNull(second.state.value.item) }
        assertNull(second.setStock.state.value)
        assertTrue(stock.counts.isEmpty())
    }

    // ---- wasted and returned ----

    @Test
    fun noMoreThanTheRecordedStockCanBeTakenOff() {
        val vm = vm()
        vm.open(ItemDialogKind.WASTED)
        vm.setText("5.001")
        vm.save()
        eventually { assertEquals("At most 5 kg", vm.dialog()?.error) }
        vm.setDialogUnit(StockUnit.G)
        vm.setText("0")
        vm.save()
        eventually { assertNotNull(vm.dialog()?.error) }
        vm.setText("5000")
        vm.save()
        vm.openAndSave(ItemDialogKind.RETURNED, "1")
        assertEquals(listOf("wasted rice", "returned rice"), stock.calls)
        assertEquals(listOf(Quantity(5_000_000, StockUnit.G), Quantity(1_000, StockUnit.KG)), stock.removals)
    }

    // ---- merge ----

    private val basmati = StockItemRef("basmati", "Fake basmati", StockUnit.G)

    private fun openMerge(handle: SavedStateHandle = SavedStateHandle(mapOf("uid" to "rice"))): StockItemViewModel {
        stock.candidates = listOf(basmati)
        return vm(handle = handle).also { it.open(ItemDialogKind.MERGE) }
    }

    @Test
    fun aMergeAsksNothingUnlessBothWereCounted() {
        val vm = openMerge()
        eventually { assertEquals(listOf(basmati), vm.state.value.mergeCandidates) }
        vm.chooseMergeTarget(basmati)
        assertEquals(listOf<Pair<String, Quantity?>>("basmati" to null), stock.merges)
        eventually { assertTrue(vm.state.value.closed) }
    }

    @Test
    fun twoCountedItemsAskForTheAmountInTheMainItemsUnit() {
        stock.bothCounted = true
        val vm = openMerge()
        vm.chooseMergeTarget(basmati)
        assertTrue(stock.merges.isEmpty())
        eventually { assertEquals(ItemDialogKind.MERGE_AMOUNT, vm.dialog()?.kind) }
        val question = vm.dialog()!!
        assertEquals("", question.text)
        assertEquals("Fake basmati", question.targetName)
        listOf("", "-1", "1.5").forEach {
            vm.setText(it)
            vm.save()
            eventually { assertNotNull(it, vm.dialog()?.error) }
        }
        assertTrue(stock.merges.isEmpty())
        vm.setText("0")
        vm.save()
        assertEquals(listOf<Pair<String, Quantity?>>("basmati" to Quantity(0, StockUnit.G)), stock.merges)
        eventually { assertTrue(vm.state.value.closed) }
    }

    @Test
    fun skipMergesWithoutAnAmountAndCancelMergesNothing() {
        stock.bothCounted = true
        val vm = openMerge()
        vm.chooseMergeTarget(basmati)
        vm.dismiss()
        assertTrue(stock.merges.isEmpty())
        eventually { assertFalse(vm.state.value.closed) }
        vm.open(ItemDialogKind.MERGE)
        vm.chooseMergeTarget(basmati)
        vm.setText("7")
        vm.skipMergeAmount()
        assertEquals(listOf<Pair<String, Quantity?>>("basmati" to null), stock.merges)
    }

    @Test
    fun cancelWhileTheCountsAreCheckedMergesNothing() {
        val gate = CompletableDeferred<Unit>()
        stock.countedGate = gate
        val vm = openMerge()
        vm.chooseMergeTarget(basmati)
        vm.dismiss()
        gate.complete(Unit)
        assertTrue(stock.merges.isEmpty())
        eventually { assertNull(vm.dialog()) }
    }

    @Test
    fun theAmountQuestionSurvivesProcessDeath() {
        stock.bothCounted = true
        val handle = SavedStateHandle(mapOf("uid" to "rice"))
        openMerge(handle).apply {
            chooseMergeTarget(basmati)
            setText("800")
        }
        val again = vm(handle = handle)
        eventually { assertEquals("800", again.dialog()?.text) }
        again.save()
        assertEquals(listOf<Pair<String, Quantity?>>("basmati" to Quantity(800_000, StockUnit.G)), stock.merges)
    }

    @Test
    fun aRefusedMergeStaysOnTheQuestion() {
        stock.bothCounted = true
        stock.refusal = "Fake refusal."
        val vm = openMerge()
        vm.chooseMergeTarget(basmati)
        vm.setText("1")
        vm.save()
        eventually { assertEquals("Fake refusal.", vm.dialog()?.error) }
        eventually { assertFalse(vm.state.value.closed) }
    }

    // ---- actions ----

    @Test
    fun archiveClosesThePageAndCanBeUndone() {
        val vm = vm()
        vm.open(ItemDialogKind.ARCHIVE)
        vm.archive()
        eventually { assertTrue(vm.state.value.closed) }
        tapLastAction()
        assertEquals(listOf("archive rice", "unarchive rice"), stock.calls)
    }

    @Test
    fun verifyKeepsThePageOpen() {
        val vm = vm()
        vm.verify()
        assertEquals(listOf("verify rice"), stock.calls)
        eventually { assertFalse(vm.state.value.closed) }
    }

    @Test
    fun aSecondTapDoesNothingWhileSaving() {
        val gate = CompletableDeferred<Unit>()
        stock.gate = gate
        val vm = vm()
        vm.openAndSave(ItemDialogKind.LOW_LEVEL, "1")
        vm.save()
        gate.complete(Unit)
        assertEquals(1, stock.settings.size)
    }

    @Test
    fun anItemThatIsGoneClosesThePage() {
        val vm = vm()
        stock.items.value = emptyMap()
        waitFor { vm.state.value.closed }
    }

    @Test
    fun aChangeOfSpaceDropsWhatWasTyped() {
        val handle = SavedStateHandle(mapOf("uid" to "rice"))
        val vm = vm(handle = handle)
        vm.open(ItemDialogKind.RENAME)
        vm.setText("Fake private name")
        space.current.value = Space.PRIVATE
        eventually { assertNull(vm.dialog()) }
        val second = vm(handle = handle)
        eventually { assertNull(second.dialog()) }
    }

    @Test
    fun typingTheUseAfterLastsKeepsTheDaysThatWereShown() {
        val vm = vm()
        vm.open(ItemDialogKind.USE)
        vm.setLasts("10")
        assertEquals("10", vm.useValues(vm.state.value.item!!, vm.dialog.value!!).days)
        vm.setText("4")
        assertEquals("4", vm.dialog.value!!.text)
        assertEquals("10", vm.dialog.value!!.days)
        vm.save()
        assertEquals(listOf(Quantity(4_000, StockUnit.KG) to 10), stock.uses)
    }

    @Test
    fun typingTheDaysAfterLastsKeepsTheUseThatWasShown() {
        val vm = vm()
        vm.open(ItemDialogKind.USE)
        vm.setLasts("10")
        val shownUse = vm.useValues(vm.state.value.item!!, vm.dialog.value!!).use
        vm.setDays("7")
        assertEquals(shownUse, vm.dialog.value!!.text)
        assertEquals("7", vm.dialog.value!!.days)
    }

    @Test
    fun aReadErrorIsShownAndTryAgainBringsTheItemBack() {
        val vm = vm()
        stock.failReads = true
        eventually { assertEquals("Could not load your stock", vm.state.value.error) }
        assertFalse(vm.state.value.closed)
        stock.failReads = false
        vm.tryAgain()
        eventually { assertNotNull(vm.state.value.item) }
        eventually { assertNull(vm.state.value.error) }
        assertFalse(vm.state.value.closed)
    }

    @Test
    fun anItemThatIsGoneClosesTheScreen() {
        val vm = vm()
        stock.items.value = emptyMap()
        eventually { assertTrue(vm.state.value.closed) }
        assertNull(vm.state.value.error)
    }
}

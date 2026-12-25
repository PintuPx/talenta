package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.rewards.VoucherGroup
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The voucher form, page and list (made-up data). */
@RunWith(AndroidJUnit4::class)
class VoucherViewModelsTest {
    private lateinit var h: RewardTestHarness

    @Before
    fun setUp() {
        h = RewardTestHarness()
    }

    @After
    fun tearDown() = h.close()

    private fun add(voucher: Voucher): Long = runBlocking { h.vouchers.save(voucher) }

    private fun stored(id: Long): Voucher? = runBlocking { h.vouchers.get(id) }

    private fun all(): List<Voucher> = runBlocking { h.vouchers.observeVouchers().first() }

    private fun used(name: String = "Fake Voucher") =
        add(Voucher(name = name, state = VoucherState.USED, usedOn = h.now.minusDays(2)))

    private fun form(id: Long = 0): VoucherEditViewModel {
        val vm = h.viewModels.track(
            VoucherEditViewModel(h.vouchers, h.messages, SavedStateHandle(mapOf("id" to id)), h.today, spaceProvider = h.space),
        )
        h.waitFor { vm.state.value.form != null }
        return vm
    }

    private fun page(id: Long): VoucherViewModel {
        val vm = h.viewModels.track(
            VoucherViewModel(h.vouchers, h.messages, SavedStateHandle(mapOf("id" to id)), h.today),
        )
        h.waitFor { vm.state.value.voucher != null }
        return vm
    }

    private fun VoucherEditViewModel.current() = state.value.form!!

    private fun awaitMessage(text: String) = h.waitFor { h.shown.toList() == listOf(text) }

    // ---- Form ----

    @Test
    fun aVoucherNeedsAName() {
        val vm = form()

        vm.save()

        h.waitFor { vm.current().nameError == "Enter a name" }
        assertEquals(emptyList<Voucher>(), all())
    }

    @Test
    fun aValueOfZeroIsRefused() {
        val vm = form()
        vm.setName("Fake Voucher")
        vm.setValue("0")

        vm.save()

        h.waitFor { vm.current().valueError == "The value must be more than zero, or left empty." }
        assertEquals(emptyList<Voucher>(), all())
    }

    @Test
    fun aVoucherIsSavedWithoutAValue() {
        val vm = form()
        vm.setName("Fake Voucher")

        vm.save()

        awaitMessage("Voucher saved")
        assertNull(all().single().valueMinor)
    }

    @Test
    fun aValueIsSavedInMinorUnits() {
        val vm = form()
        vm.setName("Fake Voucher")
        vm.setValue("12.50")

        vm.save()

        awaitMessage("Voucher saved")
        assertEquals(1_250L, all().single().valueMinor)
    }

    @Test
    fun anExpiryBeforeValidFromIsRefused() {
        val vm = form()
        vm.setName("Fake Voucher")
        vm.setExpiresOn(h.now.minusDays(1))

        vm.save()

        h.waitFor { vm.current().expiryError == "The expiry date can't be before the valid-from date." }
        assertEquals(emptyList<Voucher>(), all())
    }

    @Test
    fun editingKeepsTheUsedStateAndDate() {
        val id = used()
        val vm = form(id)
        vm.setName("Fake Voucher Renamed")

        vm.save()

        awaitMessage("Voucher updated")
        val after = stored(id)!!
        assertEquals("Fake Voucher Renamed", after.name)
        assertEquals(VoucherState.USED, after.state)
        assertEquals(h.now.minusDays(2), after.usedOn)
    }

    @Test
    fun aMembersSaveWithoutAChangeSendsNothing() {
        val id = add(Voucher(name = "Fake Voucher", valueMinor = 50_000))
        h.asMember()
        val vm = form(id)

        vm.save()

        awaitMessage("Voucher updated")
        assertEquals(0, h.pending().size)
    }

    @Test
    fun aMembersNewVoucherSaysItWaitsForApproval() {
        h.asMember()
        val vm = form()
        vm.setName("Fake Voucher")

        vm.save()

        awaitMessage(APPROVAL_TEXT)
        assertEquals(emptyList<Voucher>(), all())
        assertEquals(1, h.pending().size)
    }

    // ---- Page ----

    @Test
    fun markAsUsedStartsWithToday() {
        val id = add(Voucher(name = "Fake Voucher"))
        val vm = page(id)
        vm.openUsedDialog()
        h.waitFor { vm.state.value.usedDialog?.date == h.now }

        vm.markUsed()

        awaitMessage("Voucher marked as used")
        assertEquals(VoucherState.USED, stored(id)!!.state)
        assertEquals(h.now, stored(id)!!.usedOn)
    }

    @Test
    fun anEarlierUsedDateIsSaved() {
        val id = add(Voucher(name = "Fake Voucher"))
        val vm = page(id)
        vm.openUsedDialog()
        vm.setUsedDate(h.now.minusDays(5))

        vm.markUsed()

        awaitMessage("Voucher marked as used")
        assertEquals(h.now.minusDays(5), stored(id)!!.usedOn)
    }

    @Test
    fun aLaterUsedDateIsRefused() {
        val id = add(Voucher(name = "Fake Voucher"))
        val vm = page(id)
        vm.openUsedDialog()
        vm.setUsedDate(h.now.plusDays(1))

        vm.markUsed()

        h.waitFor { vm.state.value.usedDialog?.error == "Choose today or an earlier date." }
        assertEquals(VoucherState.ACTIVE, stored(id)!!.state)
    }

    @Test
    fun markAsActiveClearsTheUsedDate() {
        val id = used()
        val vm = page(id)

        vm.markActive()

        awaitMessage("Voucher marked as active")
        assertEquals(VoucherState.ACTIVE, stored(id)!!.state)
        assertNull(stored(id)!!.usedOn)
    }

    @Test
    fun archivingKeepsTheUsedDate() {
        val id = used()
        val vm = page(id)

        vm.toggleArchived()

        awaitMessage("Voucher archived")
        val after = stored(id)!!
        assertEquals(true, after.archived)
        assertEquals(VoucherState.USED, after.state)
        assertEquals(h.now.minusDays(2), after.usedOn)
    }

    @Test
    fun deleteRemovesTheVoucherAndClosesThePage() {
        val id = add(Voucher(name = "Fake Voucher"))
        val vm = page(id)

        vm.delete()

        h.waitFor { vm.finished.value }
        awaitMessage("Voucher deleted")
        assertNull(stored(id))
    }

    @Test
    fun aMembersArchiveSaysItWaitsForApproval() {
        val id = add(Voucher(name = "Fake Voucher"))
        h.asMember()
        val vm = page(id)

        vm.toggleArchived()

        awaitMessage(APPROVAL_TEXT)
        assertEquals(false, stored(id)!!.archived)
    }

    // ---- List ----

    @Test
    fun theListShowsTheGroupsInOrder() {
        val archived = add(Voucher(name = "Fake Archived"))
        runBlocking { h.vouchers.setArchived(archived, true) }
        add(Voucher(name = "Fake Expired", expiresOn = h.now.minusDays(1)))
        used("Fake Used")
        add(Voucher(name = "Fake Active"))

        val vm = h.viewModels.track(VouchersViewModel(h.vouchers, h.today))

        h.waitFor { vm.state.value.groups.values.sumOf { it.size } == 4 }
        val groups = vm.state.value.groups
        assertEquals(
            listOf(VoucherGroup.ACTIVE, VoucherGroup.USED, VoucherGroup.EXPIRED, VoucherGroup.ARCHIVED),
            groups.keys.toList(),
        )
        assertEquals(
            listOf("Fake Active", "Fake Used", "Fake Expired", "Fake Archived"),
            groups.values.flatten().map { it.name },
        )
    }
}

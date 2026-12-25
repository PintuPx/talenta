package com.homebudget.app.ui.accounts

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.rewards.RewardCounts
import com.homebudget.app.ui.accounts.rewards.RewardTestHarness
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Counts, totals and Due of the cards, vouchers and rewards section (made-up data). */
@RunWith(AndroidJUnit4::class)
class RewardsSectionViewModelTest {
    private lateinit var h: RewardTestHarness

    @Before
    fun setUp() {
        h = RewardTestHarness()
    }

    @After
    fun tearDown() = h.close()

    private class Ids(val gift: Long, val reloadable: Long, val voucher: Long, val program: Long)

    private fun vm(): RewardsSectionViewModel {
        val vm = h.viewModels.track(
            RewardsSectionViewModel(h.accounts, h.vouchers, h.programs, h.recurring, h.space, h.today),
        )
        h.scope.launch { vm.state.collect {} }
        return vm
    }

    private fun card(name: String, type: AccountType, opening: Long = 0, expiresOn: LocalDate? = null): Long = runBlocking {
        h.accounts.save(Account(name = name, type = type, openingBalance = opening, expiresOn = expiresOn))
    }

    private fun oneOfEach() = runBlocking {
        Ids(
            gift = card("Fake Gift", AccountType.GIFT_CARD, 150_000),
            reloadable = card("Fake Travel", AccountType.RELOADABLE_CARD, 313_000),
            voucher = h.vouchers.save(Voucher(name = "Fake Voucher", valueMinor = 50_000)),
            program = h.programs.save(RewardProgram(name = "Fake Points")),
        )
    }

    private val all = RewardCounts(gift = 1, reloadable = 1, vouchers = 1, programs = 1)

    private fun RewardsSectionViewModel.awaitCounts(expected: RewardCounts) =
        h.waitFor { !state.value.loading && state.value.counts == expected }

    @Test
    fun addedRecordsAreCountedWithTheirTotals() {
        val vm = vm()
        vm.awaitCounts(RewardCounts())

        oneOfEach()

        vm.awaitCounts(all)
        h.waitFor { vm.state.value.giftTotal == 150_000L && vm.state.value.reloadableTotal == 313_000L }
        assertEquals(4, vm.state.value.counts.total)
    }

    @Test
    fun aNewViewModelShowsTheSameCounts() {
        oneOfEach()

        vm().awaitCounts(all)
    }

    @Test
    fun editingARecordKeepsTheCounts() {
        val ids = oneOfEach()
        val vm = vm()
        vm.awaitCounts(all)

        runBlocking { h.programs.save(h.programs.get(ids.program)!!.copy(name = "Fake Points Renamed")) }

        h.waitFor { vm.state.value.activePrograms.map { it.name } == listOf("Fake Points Renamed") }
        assertEquals(all, vm.state.value.counts)
    }

    @Test
    fun anArchivedCardLeavesItsCountAndTotalUntilRestored() {
        val ids = oneOfEach()
        val vm = vm()
        vm.awaitCounts(all)

        runBlocking { h.accounts.setArchived(ids.gift, true) }
        h.waitFor { vm.state.value.counts.gift == 0 && vm.state.value.giftTotal == 0L }
        assertEquals(3, vm.state.value.counts.total)

        runBlocking { h.accounts.setArchived(ids.gift, false) }
        h.waitFor { vm.state.value.counts == all && vm.state.value.giftTotal == 150_000L }
    }

    @Test
    fun anArchivedVoucherLeavesItsCountUntilRestored() {
        val ids = oneOfEach()
        val vm = vm()
        vm.awaitCounts(all)

        runBlocking { h.vouchers.setArchived(ids.voucher, true) }
        vm.awaitCounts(all.copy(vouchers = 0))

        runBlocking { h.vouchers.setArchived(ids.voucher, false) }
        vm.awaitCounts(all)
    }

    @Test
    fun anInactiveProgramIsListedApartAndNotCounted() {
        val ids = oneOfEach()
        val vm = vm()
        vm.awaitCounts(all)

        runBlocking { h.programs.setActive(ids.program, false) }

        vm.awaitCounts(all.copy(programs = 0))
        assertEquals(emptyList<RewardProgram>(), vm.state.value.activePrograms)
        assertEquals(listOf("Fake Points"), vm.state.value.inactivePrograms.map { it.name })
    }

    @Test
    fun deletedRecordsAreNoLongerCounted() {
        val ids = oneOfEach()
        val vm = vm()
        vm.awaitCounts(all)

        runBlocking {
            h.accounts.deleteIfUnused(ids.gift)
            h.accounts.deleteIfUnused(ids.reloadable)
            h.vouchers.delete(ids.voucher)
            h.programs.delete(ids.program)
        }

        vm.awaitCounts(RewardCounts())
    }

    @Test
    fun anExpiredGiftCardStillCounts() {
        card("Fake Gift", AccountType.GIFT_CARD, 20_000, expiresOn = h.now.minusDays(1))
        val vm = vm()

        vm.awaitCounts(RewardCounts(gift = 1))
        h.waitFor { vm.state.value.giftTotal == 20_000L }
    }

    @Test
    fun dueShowsForAScheduledReloadAndGoesWhenItIsRecorded() {
        val bank = card("Fake Bank", AccountType.SAVINGS, 500_000)
        val travel = card("Fake Travel", AccountType.RELOADABLE_CARD)
        val rule = runBlocking {
            h.recurring.saveRule(
                RuleDraft(
                    type = TransactionType.TRANSFER, amount = 100_000, accountId = bank, toAccountId = travel,
                    frequency = Frequency.MONTHLY, firstDue = h.now.atTime(9, 0),
                ),
            )
        }
        val vm = vm()
        h.waitFor { vm.state.value.reloadDue }

        runBlocking {
            h.recurring.saveForCycle(
                Transaction(
                    type = TransactionType.TRANSFER, amount = 100_000, accountId = bank, toAccountId = travel,
                    occurredAt = h.now.atTime(9, 0),
                ),
                rule,
                0,
            )
        }

        h.waitFor { !vm.state.value.reloadDue && vm.state.value.reloadableTotal == 100_000L }
    }

    @Test
    fun aCardWithoutAScheduleIsNotDue() {
        card("Fake Travel", AccountType.RELOADABLE_CARD)
        val vm = vm()
        vm.awaitCounts(RewardCounts(reloadable = 1))

        assertFalse(vm.state.value.reloadDue)
    }

    @Test
    fun privateRecordsStayOutOfSharedAndTheReverse() {
        card("Fake Shared Gift", AccountType.GIFT_CARD, 10_000)
        h.spaceState.value = Space.PRIVATE
        card("Fake Private Travel", AccountType.RELOADABLE_CARD, 30_000)
        runBlocking {
            h.vouchers.save(Voucher(name = "Fake Private Voucher"))
            h.programs.save(RewardProgram(name = "Fake Private Points"))
        }
        h.spaceState.value = Space.SHARED
        val vm = vm()

        vm.awaitCounts(RewardCounts(gift = 1))
        h.waitFor { vm.state.value.giftTotal == 10_000L }
        assertEquals(0L, vm.state.value.reloadableTotal)
        assertEquals(emptyList<RewardProgram>(), vm.state.value.activePrograms)

        h.spaceState.value = Space.PRIVATE

        vm.awaitCounts(RewardCounts(reloadable = 1, vouchers = 1, programs = 1))
        h.waitFor { vm.state.value.reloadableTotal == 30_000L }
        assertEquals(0L, vm.state.value.giftTotal)
        assertEquals(listOf("Fake Private Points"), vm.state.value.activePrograms.map { it.name })
        assertEquals(1, runBlocking { h.vouchers.observeVouchers().first() }.size)
    }
}

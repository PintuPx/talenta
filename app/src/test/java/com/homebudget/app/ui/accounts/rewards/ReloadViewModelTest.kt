package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.rewards.StoredValueRules
import com.homebudget.app.ui.common.CANT_RECORD_REPEATING
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.YearMonth

/** The Reload form of a reloadable card (made-up data only). */
@RunWith(AndroidJUnit4::class)
class ReloadViewModelTest {
    private lateinit var kit: RewardsKit
    private var bank = 0L
    private var card = 0L
    private var pay = 0L

    @Before
    fun setUp() {
        kit = RewardsKit()
        bank = kit.account("Fake bank", opening = 500_000)
        card = kit.account("Fake travel card", AccountType.RELOADABLE_CARD)
        pay = kit.incomeCategory()
    }

    @After
    fun tearDown() = kit.close()

    private fun handle() = SavedStateHandle(mapOf("cardId" to card))

    private fun open(h: SavedStateHandle = handle(), space: SpaceProvider = SharedSpaceProvider): ReloadViewModel {
        val vm = kit.viewModels.track(
            ReloadViewModel(
                kit.accounts, kit.categories, kit.transactions, kit.recurring, kit.monthLocks, kit.messages, h, kit.today,
                spaceProvider = space,
            ),
        )
        assertTrue(kit.waitUntil { vm.state.value.form != null })
        return vm
    }

    private fun ReloadViewModel.form() = state.value.form!!

    private fun saveAndWait(vm: ReloadViewModel) {
        vm.save()
        assertTrue(vm.state.value.form?.errors.toString(), kit.waitUntil { vm.finished.value })
    }

    private fun repeatingTransfer(first: LocalDate = kit.date): Long = runBlocking {
        kit.recurring.saveRule(
            RuleDraft(
                type = TransactionType.TRANSFER, amount = 100_000, accountId = bank, toAccountId = card,
                frequency = Frequency.MONTHLY, firstDue = first.atTime(9, 0),
            ),
        )
    }

    private fun repeatingIncome(): Long = runBlocking {
        kit.recurring.saveRule(
            RuleDraft(
                type = TransactionType.INCOME, amount = 100_000, accountId = card, categoryId = pay,
                frequency = Frequency.MONTHLY, firstDue = kit.date.atTime(9, 0),
            ),
        )
    }

    private fun scheduledTransfer() = Transaction(
        type = TransactionType.TRANSFER, amount = 100_000, accountId = bank, toAccountId = card,
        occurredAt = kit.date.atTime(9, 0),
    )

    private fun dueRuleIds() = StoredValueRules.dueReloads(card, kit.rules(), kit.date).map { it.ruleId }

    private fun recordDifferent(vm: ReloadViewModel, different: Boolean) {
        vm.setRecordDifferent(different)
        assertTrue(kit.waitUntil { vm.form().recordDifferent == different })
    }

    // ---- ordinary reloads ----

    @Test
    fun aReloadFromAnAccountSavesATransferAndMovesBothBalances() {
        val vm = open()
        vm.setAccount(bank)
        vm.setAmount("1000")
        saveAndWait(vm)

        val entry = kit.allTransactions().single()
        assertEquals(TransactionType.TRANSFER, entry.type)
        assertEquals(bank, entry.accountId)
        assertEquals(card, entry.toAccountId)
        assertEquals(400_000L, kit.balance(bank))
        assertEquals(100_000L, kit.balance(card))
    }

    @Test
    fun aReloadFromOutsideSavesIncomeOnTheCard() {
        val vm = open()
        vm.setSource(ReloadSource.OUTSIDE)
        vm.setCategory(pay)
        vm.setAmount("2500")
        saveAndWait(vm)

        val entry = kit.allTransactions().single()
        assertEquals(TransactionType.INCOME, entry.type)
        assertEquals(card, entry.accountId)
        assertNull(entry.toAccountId)
        assertEquals(pay, entry.categoryId)
        assertEquals(250_000L, kit.balance(card))
        assertEquals(500_000L, kit.balance(bank))
    }

    @Test
    fun aDateAfterTodayIsRefusedUnderTheDate() {
        val vm = open()
        vm.setAmount("10")
        vm.setDate(kit.date.plusDays(1))
        vm.save()

        assertTrue(kit.waitUntil { vm.form().errors[ReloadField.DATE] != null })
        assertEquals("The date cannot be after today.", vm.form().errors[ReloadField.DATE])
        assertTrue(kit.allTransactions().isEmpty())
        assertFalse(vm.finished.value)
    }

    @Test
    fun aDoubleTapSavesOnce() {
        val vm = open()
        vm.setAmount("10")
        vm.save()
        vm.save()
        assertTrue(kit.waitUntil { vm.finished.value })
        vm.save()

        assertEquals(1, kit.allTransactions().size)
        assertEquals(1_000L, kit.balance(card))
    }

    @Test
    fun theTypedFormComesBackInANewViewModel() {
        val handle = handle()
        val first = open(handle)
        first.setSource(ReloadSource.OUTSIDE)
        first.setCategory(pay)
        first.setAmount("250")
        first.setNote("Fake note")
        first.setDate(kit.date.minusDays(2))

        val form = open(handle).form()

        assertEquals(ReloadSource.OUTSIDE, form.source)
        assertEquals(pay, form.categoryId)
        assertEquals("250", form.amountText)
        assertEquals("Fake note", form.note)
        assertEquals(kit.date.minusDays(2), form.date)
    }

    @Test
    fun aDateInAClosedMonthIsRefusedUnderTheDate() {
        runBlocking { kit.monthLocks.close(YearMonth.of(2026, 10)) }
        val vm = open()
        vm.setAccount(bank)
        vm.setAmount("10")
        vm.setDate(LocalDate.of(2026, 10, 15))
        vm.save()

        assertTrue(kit.waitUntil { vm.form().errors[ReloadField.DATE] != null })
        assertEquals("October is closed. Pick a date in an open month.", vm.form().errors[ReloadField.DATE])
        assertTrue(kit.allTransactions().isEmpty())
    }

    @Test
    fun aChangeOfSpaceClosesTheForm() {
        val space = FakeSpaceProvider(Space.SHARED)
        val vm = open(space = space)
        vm.setAccount(bank)
        vm.setAmount("10")

        space.switchTo(Space.PRIVATE)

        assertTrue(kit.waitUntil { vm.finished.value })
        vm.save()
        assertTrue(kit.allTransactions().isEmpty())
    }

    // ---- account choices ----

    @Test
    fun theAccountChoicesNeverIncludeTheCardItself() {
        val vm = open()

        assertEquals(listOf(bank), vm.state.value.accounts.map { it.id })
    }

    @Test
    fun aGiftOrReloadableCardIsNeverPreselected() {
        runBlocking { kit.accounts.setArchived(bank, true) }
        val gift = kit.account("Fake gift card", AccountType.GIFT_CARD)
        val other = kit.account("Fake other card", AccountType.RELOADABLE_CARD)
        runBlocking { kit.defaults.setUid(Space.SHARED, kit.db.accountDao().getById(gift)!!.uid) }

        val vm = open()

        assertNull(vm.form().accountId)
        assertEquals(setOf(gift, other), vm.state.value.accounts.map { it.id }.toSet())
    }

    @Test
    fun theRepeatFormSourceFollowsTheChosenSource() {
        val vm = open()
        assertTrue(kit.waitUntil { vm.state.value.repeat?.fromAccount == true })

        vm.setSource(ReloadSource.OUTSIDE)

        assertTrue(kit.waitUntil { vm.state.value.repeat?.fromAccount == false })
    }

    // ---- a due reload ----

    @Test
    fun aDueReloadIsFilledInWithItsSourceLocked() {
        repeatingTransfer()

        val vm = open()
        vm.setSource(ReloadSource.OUTSIDE)

        val form = vm.form()
        assertEquals(0, form.due?.cycle)
        assertTrue(form.sourceLocked)
        assertEquals(ReloadSource.ACCOUNT, form.source)
        assertEquals("1000", form.amountText)
        assertEquals(bank, form.accountId)
        assertEquals(kit.date, form.date)
    }

    @Test
    fun savingADueReloadClearsDue() {
        repeatingTransfer()

        saveAndWait(open())

        assertTrue(dueRuleIds().isEmpty())
        assertEquals(100_000L, kit.balance(card))
        assertEquals(400_000L, kit.balance(bank))
    }

    @Test
    fun aDueReloadOfAClosedMonthIsDatedToday() {
        repeatingTransfer(LocalDate.of(2026, 10, 15))
        runBlocking { kit.monthLocks.close(YearMonth.of(2026, 10)) }

        val form = open().form()

        assertEquals(0, form.due?.cycle)
        assertEquals(kit.date, form.date)
    }

    @Test
    fun aDueReloadComesBackInANewViewModelAndIsSavedForItsCycle() {
        val rule = repeatingTransfer()
        val handle = handle()
        open(handle).setNote("Fake note")

        val vm = open(handle)

        assertEquals("Fake note", vm.form().note)
        assertEquals(rule, vm.form().due?.ruleId)
        assertTrue(vm.form().sourceLocked)
        saveAndWait(vm)
        assertTrue(dueRuleIds().isEmpty())
    }

    @Test
    fun aCycleRecordedElsewhereIsRefusedOnSave() {
        val rule = repeatingTransfer()
        val vm = open()
        runBlocking { kit.recurring.saveForCycle(scheduledTransfer(), rule, 0) }

        vm.save()

        assertTrue(kit.waitUntil { vm.form().errors[ReloadField.FORM] != null && !vm.form().saving })
        assertFalse(vm.finished.value)
        assertEquals(1, kit.allTransactions().size)
        assertEquals(100_000L, kit.balance(card))
    }

    @Test
    fun aMemberGetsAnOrdinaryFormAndTheReason() {
        repeatingTransfer()
        kit.asMember()

        val vm = open()

        assertNull(vm.form().due)
        assertFalse(vm.form().sourceLocked)
        assertTrue(kit.waitUntil { vm.state.value.notice == CANT_RECORD_REPEATING })
    }

    private fun assertADifferentReloadLeavesDue(rule: Long, source: ReloadSource) {
        val vm = open()
        recordDifferent(vm, true)
        assertFalse(vm.form().sourceLocked)
        assertEquals("", vm.form().amountText)
        vm.setSource(source)
        if (source == ReloadSource.ACCOUNT) vm.setAccount(bank) else vm.setCategory(pay)
        vm.setAmount("1000")
        saveAndWait(vm)

        assertEquals(listOf(rule), dueRuleIds())
        assertEquals(100_000L, kit.balance(card))
    }

    @Test
    fun aDifferentReloadFromAnAccountLeavesADueTransferDue() {
        assertADifferentReloadLeavesDue(repeatingTransfer(), ReloadSource.ACCOUNT)
    }

    @Test
    fun aDifferentReloadFromOutsideLeavesADueTransferDue() {
        assertADifferentReloadLeavesDue(repeatingTransfer(), ReloadSource.OUTSIDE)
    }

    @Test
    fun aDifferentReloadFromAnAccountLeavesADueIncomeDue() {
        assertADifferentReloadLeavesDue(repeatingIncome(), ReloadSource.ACCOUNT)
    }

    @Test
    fun aDifferentReloadFromOutsideLeavesADueIncomeDue() {
        assertADifferentReloadLeavesDue(repeatingIncome(), ReloadSource.OUTSIDE)
    }

    @Test
    fun switchingBackFillsTheDueReloadAgain() {
        repeatingTransfer()
        val vm = open()
        recordDifferent(vm, true)
        vm.setSource(ReloadSource.OUTSIDE)
        vm.setAmount("55")

        recordDifferent(vm, false)

        val form = vm.form()
        assertTrue(form.sourceLocked)
        assertEquals(ReloadSource.ACCOUNT, form.source)
        assertEquals("1000", form.amountText)
        assertEquals(bank, form.accountId)
    }

    // ---- awaiting approval ----

    @Test
    fun anEntryAwaitingApprovalGivesAnOrdinaryFormWithTheMessage() {
        val rule = repeatingTransfer()
        kit.asMember()
        runBlocking { kit.recurring.saveForCycle(scheduledTransfer(), rule, 0) }
        kit.asAdmin()

        val vm = open()

        assertNull(vm.form().due)
        assertFalse(vm.form().sourceLocked)
        assertEquals("", vm.form().amountText)
        val message = "The reload due ${kit.date.format(DateFormats.date)} is awaiting approval."
        assertTrue(kit.waitUntil { vm.state.value.notice == message })
    }

    @Test
    fun afterARejectionTheSameCycleIsFilledInAndCanBeSent() {
        val rule = repeatingTransfer()
        kit.asMember()
        runBlocking { kit.recurring.saveForCycle(scheduledTransfer().copy(amount = 1), rule, 0) }
        kit.asAdmin()
        runBlocking { kit.review.reject(kit.review.observePending().first().single().entryId, null) }

        val vm = open()
        assertEquals(rule, vm.form().due?.ruleId)
        assertEquals(0, vm.form().due?.cycle)
        assertEquals("1000", vm.form().amountText)
        saveAndWait(vm)

        assertFalse(kit.shown.contains(SENT_FOR_APPROVAL))
        assertTrue(dueRuleIds().isEmpty())
        assertEquals(1, kit.allTransactions().size)
        assertEquals(100_000L, kit.balance(card))
    }
}

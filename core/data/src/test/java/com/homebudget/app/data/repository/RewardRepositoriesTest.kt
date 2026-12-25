package com.homebudget.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.recurring.ReminderRules
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.rewards.DueReload
import com.homebudget.app.domain.rewards.StoredValueRules
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Deleting vouchers and programs, the default account, and reloads recorded, extra and awaiting approval. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class RewardRepositoriesTest {
    private lateinit var f: V8Fixture
    private lateinit var vouchers: VoucherRepository
    private lateinit var programs: RewardProgramRepository

    /** The fixture's clock. */
    private val today = LocalDate.of(2026, 11, 20)

    @Before
    fun setUp() {
        f = V8Fixture()
        vouchers = VoucherRepository(f.db, f.clock, f.writer, f.space)
        programs = RewardProgramRepository(f.db, f.clock, f.writer, f.space)
    }

    @After
    fun tearDown() = f.close()

    private suspend fun expectRefusal(block: suspend () -> Unit) {
        try {
            block()
        } catch (expected: IntegrityException) {
            return
        }
        fail("Expected a refusal")
    }

    // ---- Delete ----

    @Test
    fun deletingAVoucherOrProgramKeepsItsHistoryInBothSpaces() = runTest {
        for (space in Space.entries) {
            f.asAdmin(space)
            val voucher = vouchers.save(Voucher(name = "Fake Voucher"))
            val program = programs.save(RewardProgram(name = "Fake Points", points = 5, pointsAsOf = today))
            val programUid = programs.uid(program)!!
            val voucherUid = f.db.voucherDao().getById(voucher)!!.uid

            vouchers.delete(voucher)
            programs.delete(program)

            assertNull(vouchers.get(voucher))
            assertNull(programs.get(program))
            assertNull(programs.uid(program))
            assertEquals(listOf(false, true), f.versions("voucher", voucherUid).sortedBy { it.version }.map { it.deleted })
            assertEquals(listOf(false, true), f.versions("reward_program", programUid).sortedBy { it.version }.map { it.deleted })
        }
    }

    @Test
    fun theOtherSpacesRecordCantBeDeleted() = runTest {
        f.asAdmin(Space.PRIVATE)
        val voucher = vouchers.save(Voucher(name = "Fake Voucher"))
        val program = programs.save(RewardProgram(name = "Fake Points"))
        f.asAdmin(Space.SHARED)

        expectRefusal { vouchers.delete(voucher) }
        expectRefusal { programs.delete(program) }
        assertNull(programs.uid(program))
        assertEquals(1, f.db.voucherDao().getAll().size)
        assertEquals(1, f.db.rewardProgramDao().getAll().size)
    }

    @Test
    fun aMembersDeleteWaitsForApproval() = runTest {
        val id = vouchers.save(Voucher(name = "Fake Voucher"))
        f.asMember()
        vouchers.delete(id)
        assertEquals("Fake Voucher", vouchers.get(id)!!.name)

        f.asAdmin()
        val request = f.review.observePending().first().single()
        assertTrue(request.deletionRequested)
        f.review.approve(request.entryId, emptyMap())
        assertNull(vouchers.get(id))
    }

    @Test
    fun theReviewShowsAValueAsMoneyAndADateAsADate() = runTest {
        f.asMember()
        vouchers.save(Voucher(name = "Fake Voucher", valueMinor = 50_000, expiresOn = today))
        f.asAdmin()
        val request = f.review.observePending().first().single()
        val shown = request.changes.associate { it.fieldKey to it.newValue }

        assertTrue(shown.getValue("valueMinor"), "500" in shown.getValue("valueMinor") && "50000" !in shown.getValue("valueMinor"))
        assertTrue(shown.getValue("expiresOn"), "2026" in shown.getValue("expiresOn"))
        f.review.approve(request.entryId, shown.filterKeys { it == "valueMinor" || it == "expiresOn" })
        val stored = vouchers.observeVouchers().first().single()
        assertEquals(50_000L, stored.valueMinor)
        assertEquals(today, stored.expiresOn)
    }

    @Test
    fun aDateTheScreenOffersFromAnUnchangedRequestCanBePicked() = runTest {
        val id = vouchers.save(Voucher(name = "Fake Voucher", expiresOn = today.plusDays(1)))
        val stored = vouchers.get(id)!!
        f.asMember()
        vouchers.save(stored.copy(name = "Fake Voucher Renamed"))
        vouchers.save(stored.copy(expiresOn = today.plusDays(3)))
        f.asAdmin()
        vouchers.save(stored.copy(expiresOn = today.plusDays(2)))

        // The rename kept the first date; next to the date saved since, the screen offers it as a choice.
        val requests = f.review.observePending().first()
        val offered = requests.first { r -> r.changes.any { it.newValue == "Fake Voucher Renamed" } }
            .changes.single { it.fieldKey == "expiresOn" }.newValue
        f.review.approve(requests.first().entryId, mapOf("expiresOn" to offered))

        assertEquals(today.plusDays(1), vouchers.get(id)!!.expiresOn)
        assertEquals("Fake Voucher Renamed", vouchers.get(id)!!.name)
    }

    @Test
    fun anEmptyValueOrDateIsShownAsADashAndCanBePicked() = runTest {
        val id = vouchers.save(Voucher(name = "Fake Voucher", valueMinor = 50_000, expiresOn = today))
        val stored = vouchers.get(id)!!
        f.asMember()
        vouchers.save(stored.copy(valueMinor = null, expiresOn = null))
        vouchers.save(stored.copy(valueMinor = 60_000, expiresOn = today.plusDays(1)))
        f.asAdmin()
        val requests = f.review.observePending().first()
        val texts = requests.flatMap { it.changes }.filter { it.fieldKey == "valueMinor" || it.fieldKey == "expiresOn" }.map { it.newValue }

        assertEquals(texts.toString(), 2, texts.count { it == "—" })
        assertFalse("null" in texts)
        f.review.approve(requests.first().entryId, mapOf("valueMinor" to "—", "expiresOn" to "—"))

        assertNull(vouchers.get(id)!!.valueMinor)
        assertNull(vouchers.get(id)!!.expiresOn)
    }

    @Test
    fun aFormsRecordIsOnlyWrittenToTheSpaceItWasOpenedIn() = runTest {
        // The space changed to Shared between the form's own check and the write.
        f.asAdmin(Space.SHARED)
        val accountsBefore = f.db.accountDao().getAll().size

        expectRefusal { vouchers.save(Voucher(name = "Fake Voucher"), Space.PRIVATE) }
        expectRefusal { programs.save(RewardProgram(name = "Fake Points"), space = Space.PRIVATE) }
        expectRefusal { f.accounts.save(Account(name = "Fake Card", type = AccountType.GIFT_CARD), space = Space.PRIVATE) }

        assertTrue(f.db.voucherDao().getAll().isEmpty())
        assertTrue(f.db.rewardProgramDao().getAll().isEmpty())
        assertEquals(accountsBefore, f.db.accountDao().getAll().size)

        // The same for a change of an existing one.
        f.asAdmin(Space.PRIVATE)
        val id = vouchers.save(Voucher(name = "Fake Voucher"), Space.PRIVATE)
        val typed = vouchers.get(id)!!.copy(name = "Fake Other")
        f.asAdmin(Space.SHARED)
        expectRefusal { vouchers.save(typed, Space.PRIVATE) }
        assertEquals(listOf("Fake Voucher"), f.db.voucherDao().getAll().map { it.name })
    }

    @Test
    fun aTypedValueOrDateIsRefusedInTheReview() = runTest {
        f.asMember()
        vouchers.save(Voucher(name = "Fake Voucher", valueMinor = 50_000, expiresOn = today))
        f.asAdmin()
        val request = f.review.observePending().first().single()

        // Both would otherwise be stored as the plain number: 6.00 and a day in 1970.
        expectRefusal { f.review.approve(request.entryId, mapOf("valueMinor" to "600")) }
        expectRefusal { f.review.approve(request.entryId, mapOf("expiresOn" to "20261231")) }

        assertTrue(vouchers.observeVouchers().first().isEmpty())
        assertEquals(1, f.review.observePending().first().size)
    }

    // ---- Default account ----

    @Test
    fun giftAndReloadableCardsAreNeverTheDefaultAccount() = runTest {
        f.db.accountDao().getAll().forEach { f.accounts.setArchived(it.id, true) }
        val gift = f.account("Fake Gift", AccountType.GIFT_CARD)
        val travel = f.account("Fake Travel", AccountType.RELOADABLE_CARD)

        expectRefusal { f.accounts.setDefaultAccount(gift) }
        expectRefusal { f.accounts.setDefaultAccount(travel) }
        assertNull(f.accounts.defaultAccountId().first())
        assertNull(f.accounts.defaultAccountIdIn(Space.SHARED).first())

        val bank = f.account("Fake Bank")
        assertEquals(bank, f.accounts.defaultAccountId().first())
    }

    @Test
    fun aStoredDefaultThatIsSuchACardIsIgnored() = runTest {
        f.db.accountDao().getAll().forEach { f.accounts.setArchived(it.id, true) }
        val gift = f.account("Fake Gift", AccountType.GIFT_CARD)
        val store = InMemoryDefaultAccountStore()
        store.setUid(Space.SHARED, f.storedAccount(gift).uid) // as a restored backup could leave it
        val accounts = AccountRepository(f.db, f.clock, f.writer, f.space, store)

        assertNull(accounts.storedDefaultAccountId().first())
        assertNull(accounts.defaultAccountId().first())
    }

    // ---- Reloads ----

    private suspend fun rules(): List<RuleFacts> = f.recurring.observeCalendar(Space.SHARED, today, today, today).first()

    private suspend fun due(card: Long): List<DueReload> = StoredValueRules.dueReloads(card, rules(), today)

    private suspend fun reminds(reload: DueReload): Boolean =
        ReminderRules.mayRemind(rules().single { it.ruleId == reload.ruleId }, reload.cycle, today)

    /** A monthly reload of 1,000 from [bank], first due on [first]. */
    private suspend fun repeatingTransfer(bank: Long, card: Long, first: LocalDate): Long = f.recurring.saveRule(
        RuleDraft(
            type = TransactionType.TRANSFER, amount = 100_000, accountId = bank, toAccountId = card,
            frequency = Frequency.MONTHLY, firstDue = first.atTime(9, 0),
        ),
    )

    private suspend fun repeatingIncome(card: Long, first: LocalDate): Long = f.recurring.saveRule(
        RuleDraft(
            type = TransactionType.INCOME, amount = 250_000, accountId = card, categoryId = f.categoryId("Salary"),
            frequency = Frequency.MONTHLY, firstDue = first.atTime(9, 0),
        ),
    )

    private fun transfer(bank: Long, card: Long, on: LocalDate = today) = Transaction(
        type = TransactionType.TRANSFER, amount = 100_000, accountId = bank, toAccountId = card, occurredAt = on.atTime(9, 0),
    )

    private suspend fun income(card: Long, on: LocalDate = today) = Transaction(
        type = TransactionType.INCOME, amount = 250_000, accountId = card, categoryId = f.categoryId("Salary"), occurredAt = on.atTime(9, 0),
    )

    private suspend fun balance(id: Long): Long = f.accounts.observeBalances().first().getValue(id)

    @Test
    fun anExtraReloadFromEitherSourceLeavesTheScheduledOneDue() = runTest {
        val bank = f.account("Fake Bank")
        val card = f.account("Fake Travel", AccountType.RELOADABLE_CARD)
        val transferRule = repeatingTransfer(bank, card, today.minusDays(1))
        val incomeRule = repeatingIncome(card, today)
        val before = due(card)
        assertEquals(listOf(transferRule, incomeRule), before.map { it.ruleId })

        // The same amount and date as the scheduled ones.
        f.transactions.save(transfer(bank, card, today.minusDays(1)))
        f.transactions.save(income(card))

        assertEquals(before, due(card))
        assertTrue(before.all { reminds(it) })
        assertEquals(350_000L, balance(card))
        assertEquals(-100_000L, balance(bank))

        f.recurring.saveForCycle(transfer(bank, card), transferRule, 0)
        assertEquals(listOf(incomeRule), due(card).map { it.ruleId })
        f.recurring.saveForCycle(income(card), incomeRule, 0)
        assertTrue(due(card).isEmpty())
        assertEquals(700_000L, balance(card))
    }

    @Test
    fun aDueReloadIsRecordedOnce() = runTest {
        val bank = f.account("Fake Bank")
        val card = f.account("Fake Travel", AccountType.RELOADABLE_CARD)
        val rule = repeatingTransfer(bank, card, today)

        f.recurring.saveForCycle(transfer(bank, card), rule, 0)
        expectRefusal { f.recurring.saveForCycle(transfer(bank, card), rule, 0) }
        assertEquals(100_000L, balance(card))
    }

    @Test
    fun aReloadAwaitingApprovalStaysDueAndCantBeSentTwice() = runTest {
        val bank = f.account("Fake Bank")
        val card = f.account("Fake Travel", AccountType.RELOADABLE_CARD)
        val rule = repeatingTransfer(bank, card, today)
        f.asMember()
        assertEquals(0L, f.recurring.saveForCycle(transfer(bank, card), rule, 0))

        val waiting = due(card).single()
        assertTrue(waiting.awaitingApproval)
        assertNull(StoredValueRules.nextToRecord(listOf(waiting)))
        assertFalse(reminds(waiting))
        expectRefusal { f.recurring.saveForCycle(transfer(bank, card), rule, 0) }

        // An unrelated top-up, also once approved, changes neither.
        f.asAdmin()
        f.transactions.save(transfer(bank, card))
        assertEquals(waiting, due(card).single())
        assertEquals(1, f.review.observePending().first().size)

        f.review.approve(f.review.observePending().first().single().entryId, emptyMap())
        assertTrue(due(card).isEmpty())
        assertFalse(reminds(waiting))
        assertEquals(200_000L, balance(card))
    }

    @Test
    fun aRejectedReloadIsStillDueAndCanBeCorrectedOnceForTheSameCycle() = runTest {
        val bank = f.account("Fake Bank")
        val card = f.account("Fake Travel", AccountType.RELOADABLE_CARD)
        val rule = repeatingTransfer(bank, card, today)
        f.asMember()
        f.recurring.saveForCycle(transfer(bank, card).copy(amount = 1), rule, 0)
        f.asAdmin()
        f.review.reject(f.review.observePending().first().single().entryId, null)

        val again = due(card).single()
        assertFalse(again.awaitingApproval)
        assertTrue(reminds(again))
        assertEquals(0L, balance(card))

        f.asMember()
        f.recurring.saveForCycle(transfer(bank, card), rule, 0)
        expectRefusal { f.recurring.saveForCycle(transfer(bank, card), rule, 0) }
        f.asAdmin()
        f.review.approve(f.review.observePending().first().single().entryId, emptyMap())
        assertTrue(due(card).isEmpty())
        assertEquals(100_000L, balance(card))
        expectRefusal { f.recurring.saveForCycle(transfer(bank, card), rule, 0) }
    }

    @Test
    fun theNextDueReloadCanBeRecordedWhileAnEarlierOneWaits() = runTest {
        val bank = f.account("Fake Bank")
        val card = f.account("Fake Travel", AccountType.RELOADABLE_CARD)
        val rule = repeatingTransfer(bank, card, today.minusMonths(1))
        f.asMember()
        f.recurring.saveForCycle(transfer(bank, card), rule, 0)

        assertEquals(1, StoredValueRules.nextToRecord(due(card))!!.cycle)
        f.recurring.saveForCycle(transfer(bank, card), rule, 1)
        assertNull(StoredValueRules.nextToRecord(due(card)))
        assertEquals(2, due(card).size)
    }

    @Test
    fun aUsedVoucherChangesNoBalance() = runTest {
        val before = f.accounts.observeBalances().first()
        val id = vouchers.save(Voucher(name = "Fake Voucher", valueMinor = 50_000))
        vouchers.save(vouchers.get(id)!!.copy(state = VoucherState.USED, usedOn = today))
        vouchers.delete(id)
        assertEquals(before, f.accounts.observeBalances().first())
    }
}

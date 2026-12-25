package com.homebudget.app.domain.rewards

import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.LinkedTxn
import com.homebudget.app.domain.recurring.PauseFacts
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.VersionFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Made-up data only. */
class StoredValueRulesTest {
    private val card = 7L
    private val bank = 1L
    private val today = LocalDate.of(2026, 12, 20)

    /** A monthly reload; cycle 0 is due on [first]. */
    private fun transfer(first: LocalDate, billOffset: Int? = null, from: Long = bank, to: Long = card) = VersionFacts(
        startAt = first.atTime(9, 0), frequency = Frequency.MONTHLY, billOffsetDays = billOffset,
        type = TransactionType.TRANSFER, amount = 1_000, accountId = from, toAccountId = to,
    )

    private fun income(first: LocalDate, on: Long = card) = VersionFacts(
        startAt = first.atTime(9, 0), frequency = Frequency.MONTHLY, type = TransactionType.INCOME, amount = 2_500, accountId = on,
    )

    private fun rule(version: VersionFacts, id: Long = 1) = RuleFacts(ruleId = id, versions = listOf(version))

    private fun due(vararg rules: RuleFacts, on: LocalDate = today) = StoredValueRules.dueReloads(card, rules.toList(), on)

    @Test
    fun `valid through the expiry date and expired the next day`() {
        assertFalse(StoredValueRules.isExpired(today.plusDays(1), today))
        assertFalse(StoredValueRules.isExpired(today, today))
        assertTrue(StoredValueRules.isExpired(today.minusDays(1), today))
        assertFalse(StoredValueRules.isExpired(null, today))
    }

    @Test
    fun `voucher groups in every combination`() {
        for (archived in listOf(false, true)) for (used in listOf(false, true)) for (expired in listOf(false, true)) {
            val voucher = Voucher(
                name = "Fake", archived = archived, state = if (used) VoucherState.USED else VoucherState.ACTIVE,
                usedOn = today.takeIf { used }, expiresOn = if (expired) today.minusDays(1) else today,
            )
            val expected = when {
                archived -> VoucherGroup.ARCHIVED
                used -> VoucherGroup.USED
                expired -> VoucherGroup.EXPIRED
                else -> VoucherGroup.ACTIVE
            }
            assertEquals("$archived $used $expired", expected, StoredValueRules.voucherGroup(voucher, today))
        }
    }

    @Test
    fun `counts are active records and the total is their sum`() {
        val gone = today.minusDays(1)
        val counts = StoredValueRules.counts(
            accounts = listOf(
                Account(id = 1, name = "Bank", type = AccountType.SAVINGS),
                Account(id = 2, name = "Gift", type = AccountType.GIFT_CARD),
                Account(id = 3, name = "Old gift", type = AccountType.GIFT_CARD, expiresOn = gone),
                Account(id = 4, name = "Put away", type = AccountType.GIFT_CARD, archived = true),
                Account(id = 5, name = "Travel", type = AccountType.RELOADABLE_CARD),
            ),
            vouchers = listOf(
                Voucher(name = "Active"),
                Voucher(name = "Expired", expiresOn = gone),
                Voucher(name = "Used", state = VoucherState.USED, usedOn = gone),
                Voucher(name = "Archived", archived = true),
            ),
            programs = listOf(RewardProgram(name = "On"), RewardProgram(name = "Off", active = false)),
            today = today,
        )
        assertEquals(RewardCounts(gift = 2, reloadable = 1, vouchers = 1, programs = 1), counts)
        assertEquals(5, counts.total)
    }

    @Test
    fun `transfers into the card and income on it are due, other rules are not`() {
        val first = today.minusDays(1)
        val found = due(
            rule(transfer(first), id = 1),
            rule(income(first), id = 2),
            rule(transfer(first, from = card, to = bank), id = 3),
            rule(transfer(first, to = 8), id = 4),
            rule(income(first, on = bank), id = 5),
            rule(income(first).copy(type = TransactionType.EXPENSE), id = 6),
        )
        assertEquals(listOf(1L to CycleStatus.OVERDUE, 2L to CycleStatus.LATE), found.map { it.ruleId to it.status })
    }

    @Test
    fun `due begins on the bill date and stays until the reload is recorded`() {
        val dueOn = LocalDate.of(2026, 12, 25)
        val reload = rule(transfer(dueOn, billOffset = 5))
        assertTrue(due(reload, on = LocalDate.of(2026, 12, 19)).isEmpty())
        assertEquals(CycleStatus.OPEN, due(reload, on = LocalDate.of(2026, 12, 20)).single().status)
        assertEquals(dueOn, due(reload, on = LocalDate.of(2026, 12, 23)).single().due)
        assertEquals(CycleStatus.OPEN, due(reload, on = dueOn).single().status)
        assertEquals(CycleStatus.OVERDUE, due(reload, on = dueOn.plusDays(1)).single().status)
        assertTrue(due(reload.copy(linked = mapOf(0 to LinkedTxn(9, dueOn, 1_000))), on = dueOn.plusDays(1)).isEmpty())
    }

    @Test
    fun `income is due from its date`() {
        assertTrue(due(rule(income(today.plusDays(1)))).isEmpty())
        assertEquals(CycleStatus.NOT_RECEIVED, due(rule(income(today))).single().status)
    }

    @Test
    fun `skipped and paused reloads are not due and several come oldest first`() {
        val first = LocalDate.of(2026, 10, 15)
        val reload = rule(transfer(first))
        assertEquals(listOf(0, 1, 2), due(reload).map { it.cycle })
        assertEquals(listOf(0, 2), due(reload.copy(records = mapOf(1 to CycleState.SKIPPED))).map { it.cycle })
        assertEquals(listOf(0), due(reload.copy(pauses = listOf(PauseFacts(1, null, 0L)))).map { it.cycle })
        val other = rule(income(LocalDate.of(2026, 11, 1)), id = 2)
        assertEquals(listOf(1L, 2L, 1L, 2L, 1L), due(other, reload).map { it.ruleId })
    }

    @Test
    fun `a deleted rule keeps only the reloads that were kept`() {
        val deleted = rule(transfer(LocalDate.of(2026, 8, 15))).copy(
            endCycle = 5,
            // 0 paid, 1 skipped, 2 recorded but its entry was deleted, 3 kept, 4 without a record.
            linked = mapOf(0 to LinkedTxn(9, LocalDate.of(2026, 8, 15), 1_000)),
            records = mapOf(
                0 to CycleState.RECORDED, 1 to CycleState.SKIPPED, 2 to CycleState.RECORDED, 3 to CycleState.KEPT,
            ),
        )
        assertEquals(listOf(3), due(deleted).map { it.cycle })
        assertTrue(StoredValueRules.reloadRules(card, listOf(deleted)).isEmpty())
    }

    @Test
    fun `a reload awaiting approval stays due but the next one is recorded`() {
        val reload = rule(transfer(LocalDate.of(2026, 11, 15))).copy(pendingRaises = setOf(0))
        val both = due(reload)
        assertEquals(listOf(true, false), both.map { it.awaitingApproval })
        assertEquals(1, StoredValueRules.nextToRecord(both)!!.cycle)

        val alone = due(reload, on = LocalDate.of(2026, 11, 20))
        assertEquals(1, alone.size)
        assertNull(StoredValueRules.nextToRecord(alone))

        val rejected = due(reload.copy(pendingRaises = emptySet()), on = LocalDate.of(2026, 11, 20))
        assertEquals(0, StoredValueRules.nextToRecord(rejected)!!.cycle)
    }

    @Test
    fun `a rule that now pays another account is not listed but its old cycles stay due`() {
        val changed = RuleFacts(
            ruleId = 1,
            versions = listOf(
                transfer(LocalDate.of(2026, 11, 15)),
                transfer(LocalDate.of(2026, 12, 15), to = 8).copy(effectiveFrom = 1, anchorCycle = 1),
            ),
        )
        assertTrue(StoredValueRules.reloadRules(card, listOf(changed)).isEmpty())
        assertEquals(listOf(0), due(changed).map { it.cycle })
    }

    @Test
    fun `group balance ignores include in total and the total balance honours it`() {
        fun accounts(giftInTotal: Boolean) = listOf(
            Account(id = 1, name = "Bank", type = AccountType.SAVINGS),
            Account(id = 2, name = "Card", type = AccountType.CREDIT_CARD),
            Account(id = 3, name = "Gift", type = AccountType.GIFT_CARD, includeInTotal = giftInTotal, expiresOn = today.minusDays(1)),
            Account(id = 4, name = "Travel", type = AccountType.RELOADABLE_CARD),
            Account(id = 5, name = "Old gift", type = AccountType.GIFT_CARD, archived = true),
        )
        val balances = mapOf(1L to 5_820_000L, 2L to -1_825_000L, 3L to 150_000L, 4L to 313_000L, 5L to 99_900L)
        fun gift(all: List<Account>) = FinanceRules.groupBalance(all.filter { it.type == AccountType.GIFT_CARD }, balances)

        assertEquals(4_458_000L, FinanceRules.totalBalance(accounts(true), balances))
        assertEquals(4_308_000L, FinanceRules.totalBalance(accounts(false), balances))
        assertEquals(150_000L, gift(accounts(true)))
        assertEquals(150_000L, gift(accounts(false)))
    }
}

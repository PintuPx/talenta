package com.homebudget.app.domain.finance

import com.homebudget.app.domain.family.equalShares
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.report.Reports
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.random.Random

/**
 * Property-style checks over made-up data. Every seed in 1..25 produces one fixed dataset,
 * so a failing case can be reproduced from the seed printed in its assertion message.
 * Money is Long minor units throughout; no floating-point comparisons.
 */
class FinanceInvariantsTest {

    private val seeds = 1..25

    private val months2025: List<YearMonth> = (1..12).map { YearMonth.of(2025, it) }
    private val year2025 = DateRange.days(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31))

    private class Fixture(val seed: Int, val accounts: List<Account>, val transactions: List<Transaction>)

    /** Builds 3-5 accounts and 150-300 transactions dated in 2025, all derived from [seed]. */
    private fun fixtureFor(seed: Int): Fixture {
        val rnd = Random(seed)
        val accountTypes = AccountType.values()
        val accountCount = rnd.nextInt(3, 6) // 3..5
        val accounts = (1..accountCount).map { id ->
            Account(
                id = id.toLong(),
                name = "Account $id",
                type = accountTypes[rnd.nextInt(accountTypes.size)],
                openingBalance = rnd.nextLong(0, 5_000_001), // 0..5_000_000
            )
        }
        val categoryCount = rnd.nextInt(3, 7) // 3..6
        val txCount = rnd.nextInt(150, 301) // 150..300
        val start = LocalDateTime.of(2025, 1, 1, 0, 0)
        val minutesInYear = 365L * 24 * 60

        val transactions = (1..txCount).map { i ->
            val id = i.toLong()
            val occurredAt = start.plusMinutes(rnd.nextLong(0, minutesInYear))
            val amount = rnd.nextLong(1, 2_000_001) // 1..2_000_000
            val accountId = accounts[rnd.nextInt(accounts.size)].id
            when (rnd.nextInt(10)) {
                in 0..5 -> {
                    // Expense: some are refunds, some have no category.
                    val isRefund = rnd.nextInt(5) == 0
                    val categoryId = if (rnd.nextInt(6) == 0) null else rnd.nextInt(1, categoryCount + 1).toLong()
                    Transaction(
                        id = id,
                        type = TransactionType.EXPENSE,
                        amount = amount,
                        accountId = accountId,
                        categoryId = categoryId,
                        isRefund = isRefund,
                        occurredAt = occurredAt,
                    )
                }
                in 6..7 -> Transaction(
                    id = id,
                    type = TransactionType.INCOME,
                    amount = amount,
                    accountId = accountId,
                    categoryId = null,
                    occurredAt = occurredAt,
                )
                else -> {
                    // Transfer to a different known account.
                    val others = accounts.filter { it.id != accountId }
                    Transaction(
                        id = id,
                        type = TransactionType.TRANSFER,
                        amount = amount,
                        accountId = accountId,
                        toAccountId = others[rnd.nextInt(others.size)].id,
                        occurredAt = occurredAt,
                    )
                }
            }
        }
        return Fixture(seed, accounts, transactions)
    }

    @Test
    fun `money is conserved between account balances and net worth`() {
        for (seed in seeds) {
            val f = fixtureFor(seed)
            val balances = FinanceRules.accountBalances(f.accounts, f.transactions)
            val openings = f.accounts.sumOf { it.openingBalance }
            val netWorthEffects = f.transactions.sumOf { FinanceRules.netWorthEffect(it) }
            assertEquals("seed=$seed", openings + netWorthEffects, balances.values.sum())
        }
    }

    @Test
    fun `transfers never change income or expense`() {
        for (seed in seeds) {
            val f = fixtureFor(seed)
            val withTransfers = FinanceRules.summarize(f.transactions, DateRange.ALL)
            val withoutTransfers = FinanceRules.summarize(
                f.transactions.filter { it.type != TransactionType.TRANSFER },
                DateRange.ALL,
            )
            assertEquals("seed=$seed income", withoutTransfers.income, withTransfers.income)
            assertEquals("seed=$seed grossExpense", withoutTransfers.grossExpense, withTransfers.grossExpense)
            assertEquals("seed=$seed refunds", withoutTransfers.refunds, withTransfers.refunds)
        }
    }

    @Test
    fun `monthly totals add up to the year totals`() {
        for (seed in seeds) {
            val f = fixtureFor(seed)
            val year = FinanceRules.summarize(f.transactions, year2025)
            val monthly = months2025.map { FinanceRules.summarize(f.transactions, DateRange.month(it)) }
            assertEquals("seed=$seed income", year.income, monthly.sumOf { it.income })
            assertEquals("seed=$seed grossExpense", year.grossExpense, monthly.sumOf { it.grossExpense })
            assertEquals("seed=$seed refunds", year.refunds, monthly.sumOf { it.refunds })
        }
    }

    @Test
    fun `category spending reconciles with an independent per category sum`() {
        for (seed in seeds) {
            val f = fixtureFor(seed)
            for (ym in months2025) {
                val range = DateRange.month(ym)
                val msg = "seed=$seed month=$ym"

                // Independent computation: net expense per category, negatives and null category included.
                val net = HashMap<Long?, Long>()
                for (t in f.transactions) {
                    if (t.type != TransactionType.EXPENSE || t.occurredAt !in range) continue
                    val delta = if (t.isRefund) -t.amount else t.amount
                    net[t.categoryId] = (net[t.categoryId] ?: 0L) + delta
                }
                val expectedPositive = net.filterValues { it > 0 }

                val spends = FinanceRules.spendingByCategory(f.transactions, range)
                assertEquals(msg, expectedPositive.size, spends.size)
                assertEquals(msg, expectedPositive, spends.associate { it.categoryId to it.amount })
                assertTrue(msg, spends.zipWithNext().all { (a, b) -> a.amount >= b.amount })

                assertEquals(
                    msg,
                    net.values.sum(),
                    FinanceRules.summarize(f.transactions, range).netExpense,
                )
            }
        }
    }

    @Test
    fun `overall budget usage equals the clamped net expense of the month`() {
        for (seed in seeds) {
            val f = fixtureFor(seed)
            for (ym in months2025) {
                val budget = BudgetLimit(month = ym, categoryId = null, limit = 1_000_000)
                val usage = FinanceRules.budgetUsage(budget, f.transactions)
                val netExpense = FinanceRules.summarize(f.transactions, DateRange.month(ym)).netExpense
                assertEquals("seed=$seed month=$ym", netExpense.coerceAtLeast(0L), usage.spent)
            }
        }
    }

    @Test
    fun `monthly report totals match the finance summaries`() {
        for (seed in seeds) {
            val f = fixtureFor(seed)
            val reported = Reports.monthlyTotals(f.transactions, Reports.monthsOf(2025))
            assertEquals("seed=$seed monthCount", months2025.size, reported.size)
            for (row in reported) {
                val s = FinanceRules.summarize(f.transactions, DateRange.month(row.month))
                assertEquals("seed=$seed month=${row.month} income", s.income, row.income)
                assertEquals("seed=$seed month=${row.month} expense", s.netExpense, row.expense)
            }
        }
    }

    @Test
    fun `equal split sums exactly with near-equal non-increasing parts`() {
        for (seed in seeds) {
            val rnd = Random(seed)
            repeat(200) { iteration ->
                val total = rnd.nextLong(0, 1_000_000_000_001) // 0..1_000_000_000_000
                val members = rnd.nextInt(1, 13) // 1..12
                val parts = equalShares(total, members)
                val msg = "seed=$seed iteration=$iteration total=$total members=$members"
                assertEquals(msg, members.toLong(), parts.size.toLong())
                assertEquals(msg, total, parts.sum())
                assertTrue(msg, parts.maxOrNull()!! - parts.minOrNull()!! <= 1L)
                assertTrue(msg, parts.zipWithNext().all { (a, b) -> a >= b })
            }
        }
    }
}

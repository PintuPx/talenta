package com.homebudget.app.domain.finance

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** 0.5.0 Batch A, A1.1-A1.3 and A1.5: card, investment, average and savings-rate rules (design batch 2 section 2). */
class FinanceRulesAccountsTest {

    private var nextId = 1L
    private fun transfer(amount: Long, from: Long, to: Long, date: LocalDate) =
        Transaction(nextId++, TransactionType.TRANSFER, amount, from, toAccountId = to, occurredAt = date.atTime(12, 0))
    private fun expense(amount: Long, account: Long, date: LocalDate) =
        Transaction(nextId++, TransactionType.EXPENSE, amount, account, categoryId = 10, occurredAt = date.atTime(12, 0))

    private fun due(day: Int, n: Int, today: LocalDate) = FinanceRules.nextDueDate(BillingCycle(day, n), today)

    // ---- A1.1 nextDueDate: every row of design 2.4 ----

    @Test
    fun `due date across the year end`() =
        assertEquals(LocalDate.of(2027, 1, 4), due(15, 20, LocalDate.of(2027, 1, 3)))

    @Test
    fun `due date passed moves to the next statement`() =
        assertEquals(LocalDate.of(2027, 2, 4), due(15, 20, LocalDate.of(2027, 1, 10)))

    @Test
    fun `due date equal to today is not passed`() =
        assertEquals(LocalDate.of(2027, 1, 4), due(15, 20, LocalDate.of(2027, 1, 4)))

    @Test
    fun `statement day 31 in February is the last day`() =
        assertEquals(LocalDate.of(2027, 2, 28), due(31, 0, LocalDate.of(2027, 2, 28)))

    @Test
    fun `statement day 31 in a leap February is 29 February`() =
        assertEquals(LocalDate.of(2028, 3, 20), due(31, 20, LocalDate.of(2028, 3, 10)))

    // CHANGED 2026-12-17 (owner decision, earliest eligible due date): was 28 Feb 2027, which skipped the
    // 30 Nov 2026 statement's due date. 30 Nov + 60 days = 29 Jan 2027 (Dec has 31: +31 = 31 Dec, +60 = 29 Jan).
    @Test
    fun `due days across a month end`() =
        assertEquals(LocalDate.of(2027, 1, 29), due(30, 60, LocalDate.of(2027, 1, 5)))

    @Test
    fun `30 November statement with a 60 day term is due 29 January`() {
        val day = 30; val n = 60
        // Oct 30 + 60 = 29 Dec 2026 (Oct 30 + 61 = 30 Dec). Nov 30 + 60 = 29 Jan 2027. Dec 30 + 60 = 28 Feb 2027.
        // Before the 29 Dec due date the October statement is still the earliest.
        assertEquals(LocalDate.of(2026, 12, 29), due(day, n, LocalDate.of(2026, 12, 20)))
        // 30 Dec: 29 Dec passed -> the November statement, 29 Jan (not 28 Feb).
        assertEquals(LocalDate.of(2027, 1, 29), due(day, n, LocalDate.of(2026, 12, 30)))
        // On the due date: returned.
        assertEquals(LocalDate.of(2027, 1, 29), due(day, n, LocalDate.of(2027, 1, 29)))
        // After it: the December statement, 28 Feb 2027 (Dec 30 + 31 = 30 Jan, + 29 more = 28 Feb).
        assertEquals(LocalDate.of(2027, 2, 28), due(day, n, LocalDate.of(2027, 1, 30)))
    }

    @Test
    fun `terms 0 28 30 and 60 around a due date`() {
        // Term 0, statement 15: due = statement day itself. On 15 Jan returned; 16 Jan -> 15 Feb.
        assertEquals(LocalDate.of(2027, 1, 15), due(15, 0, LocalDate.of(2027, 1, 15)))
        assertEquals(LocalDate.of(2027, 2, 15), due(15, 0, LocalDate.of(2027, 1, 16)))
        // Term 28, statement 30: 30 Jan + 28 = 27 Feb (30 Jan + 2 = 1 Feb, + 28 = 27 Feb). Dec 30 + 28 = 27 Jan < 1 Feb.
        assertEquals(LocalDate.of(2027, 2, 27), due(30, 28, LocalDate.of(2027, 2, 1)))
        // Term 30, statement 10: 10 Feb + 30 = 12 Mar (10 Feb + 18 = 28 Feb, + 19 = 1 Mar, + 30 = 12 Mar).
        assertEquals(LocalDate.of(2027, 3, 12), due(10, 30, LocalDate.of(2027, 3, 1)))
        assertEquals(LocalDate.of(2027, 3, 12), due(10, 30, LocalDate.of(2027, 3, 12))) // on the day
        // 13 Mar: 12 Mar passed -> 10 Mar + 30 = 9 Apr (10 Mar + 21 = 31 Mar, + 22 = 1 Apr, + 30 = 9 Apr).
        assertEquals(LocalDate.of(2027, 4, 9), due(10, 30, LocalDate.of(2027, 3, 13)))
        // Term 60, statement 15, today 10 Nov 2026: 15 Sep + 60 = 14 Nov (15 Sep + 30 = 15 Oct, + 61 = 15 Nov, so + 60 = 14 Nov). 14 Nov >= 10 Nov and earlier than 15 Oct + 60 = 14 Dec.
        assertEquals(LocalDate.of(2026, 11, 14), due(15, 60, LocalDate.of(2026, 11, 10)))
    }

    @Test
    fun `year boundary`() {
        // Statement 20, term 30, today 25 Dec 2026: 20 Nov + 30 = 20 Dec < today; 20 Dec + 30 = 19 Jan 2027.
        assertEquals(LocalDate.of(2027, 1, 19), due(20, 30, LocalDate.of(2026, 12, 25)))
    }

    @Test
    fun `statement day 31 clamps in February and a leap February`() {
        // 2027: Feb statement is 28 Feb; + 28 = 28 Mar. Jan 31 + 28 = 28 Feb < 1 Mar.
        assertEquals(LocalDate.of(2027, 3, 28), due(31, 28, LocalDate.of(2027, 3, 1)))
        // 2028 leap: Feb statement is 29 Feb, term 0 -> 29 Feb, returned on 28 Feb and on 29 Feb.
        assertEquals(LocalDate.of(2028, 2, 29), due(31, 0, LocalDate.of(2028, 2, 28)))
        assertEquals(LocalDate.of(2028, 2, 29), due(31, 0, LocalDate.of(2028, 2, 29)))
    }

    @Test
    fun `several outstanding statements the earliest not yet passed due date wins`() {
        // Statement 10, term 60. Sep 10 + 60 = 9 Nov; Oct 10 + 60 = 9 Dec; Nov 10 + 60 = 9 Jan 2027.
        // (10 Oct + 31 = 10 Nov, + 61 = 10 Dec, so + 60 = 9 Dec; 10 Nov + 61 = 10 Jan, so + 60 = 9 Jan.)
        // Today 5 Dec 2026: 9 Nov already passed (not returned); 9 Dec is the earliest not passed.
        assertEquals(LocalDate.of(2026, 12, 9), due(10, 60, LocalDate.of(2026, 12, 5)))
        // Today 15 Dec: 9 Dec passed too -> 9 Jan 2027.
        assertEquals(LocalDate.of(2027, 1, 9), due(10, 60, LocalDate.of(2026, 12, 15)))
    }

    @Test
    fun `zero due days passed moves to the next statement`() =
        assertEquals(LocalDate.of(2027, 1, 15), due(15, 0, LocalDate.of(2027, 1, 10)))

    @Test
    fun `today before this month's statement uses last month's statement`() {
        // Statement 15, N = 5, today 10 Nov: last statement 15 Oct, due 20 Oct is passed -> 15 Nov + 5 = 20 Nov.
        assertEquals(LocalDate.of(2026, 11, 20), due(15, 5, LocalDate.of(2026, 11, 10)))
        // Today 20 Nov: last statement 15 Nov, due 20 Nov is today, not passed.
        assertEquals(LocalDate.of(2026, 11, 20), due(15, 5, LocalDate.of(2026, 11, 20)))
        // Today 25 Oct: last statement 15 Oct, due 20 Oct passed -> 15 Nov + 5 = 20 Nov.
        assertEquals(LocalDate.of(2026, 11, 20), due(15, 5, LocalDate.of(2026, 10, 25)))
    }

    // ---- A1.1 cardOwed and the acceptance example ----

    @Test
    fun `cardOwed is zero for zero and positive balances`() {
        assertEquals(0L, FinanceRules.cardOwed(0))
        assertEquals(0L, FinanceRules.cardOwed(55_000))
        assertEquals(965_000L, FinanceRules.cardOwed(-965_000))
    }

    @Test
    fun `card payment example owed 8450 pay 5000 then pay 9000`() {
        val bank = Account(1, "Bank", AccountType.SAVINGS, openingBalance = 0)
        val card = Account(2, "Card", AccountType.CREDIT_CARD, openingBalance = -845_000)
        val d = LocalDate.of(2026, 12, 10)
        val purchase = expense(120_000, 2, d)
        val pay = transfer(500_000, 1, 2, d)
        val b1 = FinanceRules.accountBalances(listOf(bank, card), listOf(purchase, pay))
        assertEquals(-465_000L, b1[2])
        assertEquals(465_000L, FinanceRules.cardOwed(b1.getValue(2)))
        assertEquals(-500_000L, b1[1])

        // Acceptance 227: owed 8,450, pay 5,000 -> owed 3,450.
        val b2 = FinanceRules.accountBalances(listOf(bank, card), listOf(pay))
        assertEquals(345_000L, FinanceRules.cardOwed(b2.getValue(2)))
        // Paying 9,000 instead: balance +550, owed 0.
        val b3 = FinanceRules.accountBalances(listOf(bank, card), listOf(transfer(900_000, 1, 2, d)))
        assertEquals(55_000L, b3[2])
        assertEquals(0L, FinanceRules.cardOwed(b3.getValue(2)))
    }

    // ---- A1.2 investment balance ----

    private val valueDate = LocalDate.of(2026, 12, 10)

    @Test
    fun `investment balance example value 10000 on 10 Dec`() {
        val txns = listOf(
            transfer(800_000, 1, 2, LocalDate.of(2026, 12, 1)),
            transfer(200_000, 1, 2, LocalDate.of(2026, 12, 10)), // same day: already inside the value
            transfer(50_000, 1, 2, LocalDate.of(2026, 12, 11)),
        )
        assertEquals(1_050_000L, FinanceRules.investmentBalance(1_000_000, valueDate, 2, txns))
        // Before the date only: transfers on or before the value date change nothing.
        assertEquals(1_000_000L, FinanceRules.investmentBalance(1_000_000, valueDate, 2, txns.take(2)))
    }

    @Test
    fun `investment balance subtracts an out-transfer after the value date`() {
        val txns = listOf(
            transfer(50_000, 1, 2, LocalDate.of(2026, 12, 11)),
            transfer(100_000, 2, 1, LocalDate.of(2026, 12, 12)),
        )
        assertEquals(950_000L, FinanceRules.investmentBalance(1_000_000, valueDate, 2, txns))
    }

    @Test
    fun `investment balance ignores other accounts`() {
        val txns = listOf(transfer(70_000, 1, 3, LocalDate.of(2026, 12, 11)))
        assertEquals(1_000_000L, FinanceRules.investmentBalance(1_000_000, valueDate, 2, txns))
    }

    @Test
    fun `balancesWithValuations replaces only valued accounts`() {
        val bank = Account(1, "Bank", AccountType.SAVINGS, openingBalance = 1_000_000)
        val fundA = Account(2, "Fund A", AccountType.INVESTMENT, openingBalance = 0)
        val fundB = Account(3, "Fund B", AccountType.INVESTMENT, openingBalance = 300_000)
        val txns = listOf(
            transfer(800_000, 1, 2, LocalDate.of(2026, 12, 1)),
            transfer(50_000, 1, 2, LocalDate.of(2026, 12, 11)),
            transfer(10_000, 2, 3, LocalDate.of(2026, 12, 12)), // between two investments: counts on both sides
        )
        val result = FinanceRules.balancesWithValuations(
            listOf(bank, fundA, fundB), txns, mapOf(2L to (1_000_000L to valueDate), 99L to (5L to valueDate)),
        )
        assertEquals(1_000_000L - 850_000, result[1]) // plain ledger
        assertEquals(1_000_000L + 50_000 - 10_000, result[2]) // 1,040,000
        assertEquals(300_000L + 10_000, result[3]) // no value: ledger
        assertEquals(3, result.size) // unknown account 99 not added
    }

    @Test
    fun `balancesWithValuations values on both of two investment accounts`() {
        val a = Account(2, "A", AccountType.INVESTMENT)
        val b = Account(3, "B", AccountType.INVESTMENT)
        val txns = listOf(transfer(10_000, 2, 3, LocalDate.of(2026, 12, 11)))
        val result = FinanceRules.balancesWithValuations(
            listOf(a, b), txns, mapOf(2L to (100_000L to valueDate), 3L to (200_000L to valueDate)),
        )
        assertEquals(90_000L, result[2])
        assertEquals(210_000L, result[3])
    }

    // ---- A1.3 averageMonthlySpending ----

    @Test
    fun `average monthly spending`() {
        assertEquals(0L, FinanceRules.averageMonthlySpending(emptyList()))
        assertEquals(200L, FinanceRules.averageMonthlySpending(listOf(100, 200, 301))) // 601 / 3 = 200.33
        assertEquals(-5L, FinanceRules.averageMonthlySpending(listOf(-5, -6))) // -5.5 toward zero
        assertEquals(Money.MAX_AMOUNT, FinanceRules.averageMonthlySpending(List(12) { Money.MAX_AMOUNT }))
    }

    // ---- A1.5 savingsRatePercent ----

    @Test
    fun `savings rate is null without income`() {
        assertNull(FinanceRules.savingsRatePercent(0, 5_000))
        assertNull(FinanceRules.savingsRatePercent(-1, 0))
    }

    @Test
    fun `savings rate can be negative and truncates toward zero`() {
        assertEquals(-50, FinanceRules.savingsRatePercent(10_000, 15_000))
        assertEquals(33, FinanceRules.savingsRatePercent(300, 200))
        assertEquals(66, FinanceRules.savingsRatePercent(300, 101))
        assertEquals(-33, FinanceRules.savingsRatePercent(300, 400))
        assertEquals(100, FinanceRules.savingsRatePercent(1_000, 0))
        assertEquals(0, FinanceRules.savingsRatePercent(1_000, 1_000))
    }

    @Test
    fun `savings rate at the maximum amount of either sign`() {
        val max = Money.MAX_AMOUNT
        assertEquals(100, FinanceRules.savingsRatePercent(max, 0))
        assertEquals(0, FinanceRules.savingsRatePercent(max, max))
        assertEquals(200, FinanceRules.savingsRatePercent(max, -max)) // (2max * 100) / max
        // income 1, expense max: about -9.99e15 percent, capped to the Int range.
        assertEquals(Int.MIN_VALUE, FinanceRules.savingsRatePercent(1, max))
        assertEquals(Int.MAX_VALUE, FinanceRules.savingsRatePercent(1, -max))
    }

    @Test
    fun `savings rate does not overflow beyond Long when sums are large`() {
        // Sums of many amounts can exceed MAX_AMOUNT; income - expense with Long.MAX_VALUE must not wrap.
        assertEquals(Int.MAX_VALUE, FinanceRules.savingsRatePercent(1, Long.MIN_VALUE + 1))
        assertEquals(Int.MIN_VALUE, FinanceRules.savingsRatePercent(1, Long.MAX_VALUE))
        assertEquals(100, FinanceRules.savingsRatePercent(Long.MAX_VALUE, 0))
    }

    @Test
    fun `statementDate clamps to month length`() {
        assertEquals(LocalDate.of(2027, 2, 28), FinanceRules.statementDate(31, YearMonth.of(2027, 2)))
        assertEquals(LocalDate.of(2028, 2, 29), FinanceRules.statementDate(31, YearMonth.of(2028, 2)))
        assertEquals(LocalDateTime.of(2026, 12, 15, 0, 0), FinanceRules.statementDate(15, YearMonth.of(2026, 12)).atStartOfDay())
    }
}

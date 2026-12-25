package com.homebudget.app.domain.finance

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.AmountMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** 0.6.0 card statement figures and suggested payment amounts. Amounts in the helpers are rupees; made-up data. */
class FinanceRulesCardStatementTest {
    private val cardId = 1L
    private val bankId = 2L
    private val today = LocalDate.of(2026, 12, 1)
    private var nextId = 1L

    private fun card(balanceDate: LocalDate? = LocalDate.of(2026, 9, 1), cycle: BillingCycle? = BillingCycle(15, 15)) =
        Account(cardId, "Fake card", AccountType.CREDIT_CARD, card = CardDetails(balanceDate = balanceDate, cycle = cycle))

    private fun at(month: Int, day: Int, hour: Int = 12, minute: Int = 0) = LocalDateTime.of(2026, month, day, hour, minute)
    private fun buy(rupees: Long, on: LocalDateTime) =
        Transaction(nextId++, TransactionType.EXPENSE, rupees * 100, cardId, categoryId = 10, occurredAt = on)
    private fun refund(rupees: Long, on: LocalDateTime) = buy(rupees, on).copy(isRefund = true)
    private fun pay(rupees: Long, on: LocalDateTime) =
        Transaction(nextId++, TransactionType.TRANSFER, rupees * 100, bankId, toAccountId = cardId, occurredAt = on)
    private fun cashback(rupees: Long, on: LocalDateTime) =
        Transaction(nextId++, TransactionType.INCOME, rupees * 100, cardId, categoryId = 11, occurredAt = on)

    private val nov10 = at(11, 10)
    private fun base() = listOf(buy(20_000, nov10), buy(3_000, at(11, 20)))
    private fun case2() = base() + pay(15_000, at(11, 30))

    private fun figures(entries: List<Transaction>, day: LocalDate = today, card: Account = card()) =
        FinanceRules.cardStatementFigures(card, entries, day)
    private fun available(entries: List<Transaction>, day: LocalDate = today, card: Account = card()) =
        figures(entries, day, card) as CardStatementFigures.Available

    /** [spending] is gross, refunds, net. */
    private fun check(
        entries: List<Transaction>, amount: Long, paid: Long, left: Long, outstanding: Long,
        spending: Triple<Long, Long, Long> = Triple(20_000, 0, 20_000),
    ) {
        val f = available(entries)
        assertEquals(LocalDate.of(2026, 11, 15), f.statementDate)
        assertEquals(LocalDate.of(2026, 11, 30), f.dueDate)
        assertEquals("statement amount", amount * 100, f.statementAmount)
        assertEquals("paid after", paid * 100, f.paymentsAfter)
        assertEquals("left to pay", left * 100, f.leftToPay)
        assertEquals("outstanding", outstanding * 100, f.outstanding)
        val s = f.spending!!
        assertEquals(LocalDate.of(2026, 10, 16), s.from)
        assertEquals(LocalDate.of(2026, 11, 15), s.to)
        assertEquals(spending, Triple(s.totals.grossExpense / 100, s.totals.refunds / 100, s.totals.netExpense / 100))
    }

    @Test
    fun `1 paying the statement in full leaves the newer purchase`() {
        val entries = base() + pay(20_000, at(11, 30))
        check(entries, 20_000, 20_000, 0, 3_000)
        assertTrue(available(entries).paid)
    }

    @Test
    fun `2 a part payment leaves the rest`() {
        check(case2(), 20_000, 15_000, 5_000, 8_000)
        assertFalse(available(case2()).paid)
    }

    @Test
    fun `3 several payments add up`() =
        check(base() + pay(10_000, at(11, 25)) + pay(5_000, at(11, 30)), 20_000, 15_000, 5_000, 8_000)

    @Test
    fun `4 overpayment never goes below zero`() = check(base() + pay(25_000, at(11, 30)), 20_000, 25_000, 0, 0)

    @Test
    fun `5 refund after the statement lowers what is owed and not the statement`() =
        check(base() + pay(20_000, at(11, 30)) + refund(1_000, at(11, 22)), 20_000, 20_000, 0, 2_000)

    @Test
    fun `6 refund before the statement lowers it`() =
        check(listOf(buy(21_000, nov10), refund(1_000, nov10)), 20_000, 0, 20_000, 20_000, Triple(21_000, 1_000, 20_000))

    @Test
    fun `7 payment before the statement lowers it`() =
        check(listOf(buy(20_000, nov10), pay(5_000, nov10)), 15_000, 0, 15_000, 15_000)

    @Test
    fun `8 late fee after the statement is a new purchase`() =
        check(base() + pay(20_000, at(11, 30)) + buy(500, at(11, 25)), 20_000, 20_000, 0, 3_500)

    @Test
    fun `9 payment at 23 59 on the statement date is before it`() =
        check(listOf(buy(20_000, nov10), pay(5_000, at(11, 15, 23, 59))), 15_000, 0, 15_000, 15_000)

    @Test
    fun `10 payment at 00 00 the next day is after it`() =
        check(listOf(buy(20_000, nov10), pay(5_000, at(11, 16, 0, 0))), 20_000, 5_000, 15_000, 15_000)

    @Test
    fun `11 refund after the statement is not a payment`() =
        check(listOf(buy(20_000, nov10), refund(5_000, at(11, 22))), 20_000, 0, 20_000, 15_000)

    @Test
    fun `12 future payment counts`() =
        check(listOf(buy(20_000, nov10), pay(4_000, at(12, 10))), 20_000, 4_000, 16_000, 16_000)

    @Test
    fun `13 cashback income is not a payment`() =
        check(listOf(buy(20_000, nov10), cashback(200, at(11, 20))), 20_000, 0, 20_000, 19_800)

    @Test
    fun `14 no entries means no balance due`() {
        check(emptyList(), 0, 0, 0, 0, Triple(0, 0, 0))
        val f = available(emptyList())
        assertTrue(f.nothingDue)
        assertFalse(f.paid)
    }

    @Test
    fun `transfers out of the card and payments are not spending`() {
        val out = Transaction(nextId++, TransactionType.TRANSFER, 70_000, cardId, toAccountId = bankId, occurredAt = nov10)
        val f = available(listOf(buy(20_000, nov10), out, pay(5_000, nov10)))
        assertEquals(2_000_000L, f.spending!!.totals.netExpense)
        assertEquals(1_570_000L, f.statementAmount)
        assertEquals(0L, f.paymentsAfter)
    }

    @Test
    fun `the statement rolls over the day after the statement date`() {
        val before = available(case2(), LocalDate.of(2026, 12, 15))
        assertEquals(LocalDate.of(2026, 11, 15), before.statementDate)
        assertEquals(500_000L, before.leftToPay)
        val after = available(case2(), LocalDate.of(2026, 12, 16))
        assertEquals(LocalDate.of(2026, 12, 15), after.statementDate)
        assertEquals(800_000L, after.statementAmount)
        assertEquals(800_000L, after.leftToPay)
        assertEquals(300_000L, after.spending!!.totals.netExpense)
    }

    @Test
    fun `statement dates in short months leap years and over the year end`() {
        fun both(day: Int, on: LocalDate) = FinanceRules.latestClosedStatementDate(day, on).let { it to FinanceRules.previousStatementDate(day, it) }
        assertEquals(LocalDate.of(2027, 1, 31), both(31, LocalDate.of(2027, 2, 28)).first)
        assertEquals(LocalDate.of(2027, 2, 28) to LocalDate.of(2027, 1, 31), both(31, LocalDate.of(2027, 3, 1)))
        assertEquals(LocalDate.of(2028, 2, 29), both(31, LocalDate.of(2028, 3, 1)).first)
        assertEquals(LocalDate.of(2027, 4, 30) to LocalDate.of(2027, 3, 31), both(31, LocalDate.of(2027, 5, 1)))
        assertEquals(LocalDate.of(2026, 12, 15) to LocalDate.of(2026, 11, 15), both(15, LocalDate.of(2027, 1, 10)))
    }

    @Test
    fun `spending window edges`() {
        fun net(on: LocalDateTime) = available(listOf(buy(100, on))).spending!!.totals.netExpense
        assertEquals(0L, net(at(10, 15, 23, 59)))
        assertEquals(10_000L, net(at(10, 16, 0, 0)))
        assertEquals(10_000L, net(at(11, 15, 23, 59)))
        assertEquals(0L, net(at(11, 16, 0, 0)))
    }

    @Test
    fun `balance date decides what is available`() {
        val late = figures(case2(), card = card(balanceDate = LocalDate.of(2026, 11, 16)))
        assertEquals(CardStatementFigures.Unavailable(StatementUnavailable.BEFORE_BALANCE_DATE, 800_000), late)
        val same = available(case2(), card = card(balanceDate = LocalDate.of(2026, 11, 15)))
        assertEquals(2_000_000L, same.statementAmount)
        assertNull(same.spending)
        val previous = available(case2(), card = card(balanceDate = LocalDate.of(2026, 10, 15)))
        assertEquals(2_000_000L, previous.spending!!.totals.netExpense)
        assertEquals(500_000L, available(case2(), card = card(balanceDate = null)).leftToPay)
    }

    @Test
    fun `without a billing cycle only what is owed is known`() =
        assertEquals(
            CardStatementFigures.Unavailable(StatementUnavailable.NO_BILLING_CYCLE, 800_000),
            figures(case2(), card = card(cycle = null)),
        )

    @Test
    fun `two purchases of the largest amount do not overflow`() {
        val big = Transaction(nextId++, TransactionType.EXPENSE, Money.MAX_AMOUNT, cardId, categoryId = 10, occurredAt = nov10)
        assertEquals(200_000_000_000_000L, available(listOf(big, big.copy(id = nextId++))).statementAmount)
    }

    @Test
    fun `was due only after the due date and while an amount is unpaid`() {
        fun wasDue(entries: List<Transaction>, day: LocalDate, card: Account = card()) =
            FinanceRules.wasDueDate(figures(entries, day, card), day)
        assertNull(wasDue(case2(), LocalDate.of(2026, 11, 30)))
        assertEquals(LocalDate.of(2026, 11, 30), wasDue(case2(), today))
        assertNull(wasDue(base() + pay(20_000, at(11, 30)), today))
        assertNull(wasDue(case2(), today, card(cycle = null)))
    }

    /** Statement due, Full outstanding, then a Variable raise with an estimate of 18,000 for each type (rupees). */
    private fun suggestions(entries: List<Transaction>, card: Account = card(), estimate: Long? = 18_000): List<Long?> {
        val f = figures(entries, card = card)
        val types = listOf(CardPaymentType.STATEMENT_DUE, CardPaymentType.FULL_OUTSTANDING)
        for (type in types) {
            assertEquals(1_800_000L, FinanceRules.raisedCardPaymentAmount(AmountMode.FIXED, 1_800_000, type, f))
        }
        return (types.map { FinanceRules.cardPaymentSuggestion(it, f) } +
            types.map { FinanceRules.raisedCardPaymentAmount(AmountMode.VARIABLE, estimate?.times(100), it, f) }).map { it?.div(100) }
    }

    @Test
    fun `suggested amounts follow the payment type`() {
        assertEquals(listOf<Long?>(5_000, 8_000, 5_000, 8_000), suggestions(case2()))
        assertEquals(listOf<Long?>(15_000, 15_000, 15_000, 15_000), suggestions(listOf(buy(20_000, nov10), refund(5_000, at(11, 22)))))
        assertEquals(listOf<Long?>(19_800, 19_800, 19_800, 19_800), suggestions(listOf(buy(20_000, nov10), cashback(200, at(11, 20)))))
        assertEquals(listOf<Long?>(null, 3_000, null, 3_000), suggestions(base() + pay(20_000, at(11, 30))))
        assertEquals(listOf<Long?>(null, null, null, null), suggestions(base() + pay(25_000, at(11, 30))))
        assertEquals(listOf<Long?>(null, null, null, null), suggestions(emptyList()))
    }

    @Test
    fun `the estimate is used only when the statement is unavailable`() {
        assertEquals(listOf<Long?>(null, 8_000, 18_000, 8_000), suggestions(case2(), card(cycle = null)))
        assertEquals(listOf<Long?>(null, 8_000, null, 8_000), suggestions(case2(), card(cycle = null), estimate = null))
        assertEquals(1_800_000L, FinanceRules.raisedCardPaymentAmount(AmountMode.VARIABLE, 1_800_000, CardPaymentType.STATEMENT_DUE, null))
    }
}

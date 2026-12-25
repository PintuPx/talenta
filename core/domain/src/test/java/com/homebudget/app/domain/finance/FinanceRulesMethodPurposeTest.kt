package com.homebudget.app.domain.finance

import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** Totals by payment method and by purpose. Methods: 1 = "UPI app X", 2 = "Card Y". Amounts in paise. */
class FinanceRulesMethodPurposeTest {

    private val bank = 1L
    private val card = 2L
    private val cash = 3L
    private val trip = 7L
    private val travel = 11L
    private val transport = 12L
    private val food = 13L
    private val gifts = 14L
    private val shopping = 15L

    private val november = DateRange.month(YearMonth.of(2026, 11))
    private val december = DateRange.month(YearMonth.of(2026, 12))
    private val year = DateRange.days(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))

    private fun date(month: Int, day: Int, y: Int = 2026) = LocalDateTime.of(y, month, day, 12, 0)

    private fun expense(
        amount: Long,
        at: LocalDateTime,
        method: Long? = null,
        account: Long = bank,
        category: Long? = food,
        purpose: Long? = null,
        refund: Boolean = false,
        lines: List<ExpenseLine> = emptyList(),
    ) = Transaction(
        type = TransactionType.EXPENSE, amount = amount, accountId = account, categoryId = category,
        isRefund = refund, occurredAt = at, lines = lines, paymentMethodId = method, purposeId = purpose,
    )

    private val report = listOf(
        expense(650_00, date(11, 3), method = 1),
        expense(350_00, date(11, 9), method = 1),
        expense(100_00, date(11, 12), method = 1, refund = true),
        expense(200_00, date(11, 15)),
        Transaction(
            type = TransactionType.INCOME, amount = 50_000_00, accountId = bank, occurredAt = date(11, 1),
        ),
        Transaction(
            type = TransactionType.TRANSFER, amount = 5_000_00, accountId = bank, toAccountId = card,
            occurredAt = date(11, 20),
        ),
        expense(500_00, date(12, 5), method = 2),
        expense(80_00, date(12, 8), refund = true),
    )

    private val tripData = listOf(
        expense(1_200_00, date(10, 12), category = transport, purpose = trip),
        expense(4_000_00, date(10, 13), category = travel, purpose = trip),
        expense(
            900_00, date(11, 28), category = null, purpose = trip,
            lines = listOf(
                ExpenseLine(uid = "a", item = "Item A", categoryId = food, amount = 600_00),
                ExpenseLine(uid = "b", item = "Item B", categoryId = gifts, amount = 300_00),
            ),
        ),
        expense(300_00, date(11, 29), category = gifts, purpose = trip, refund = true),
        expense(500_00, date(11, 30), category = shopping, purpose = trip, refund = true),
        expense(999_00, date(11, 2), category = food),
    )

    // --- by payment method ---

    @Test
    fun `a month has one line per method and Not set last`() {
        assertEquals(
            listOf(
                MethodSpend(1, null, 1_000_00, 100_00, 3),
                MethodSpend(null, null, 200_00, 0, 1),
            ),
            FinanceRules.spendingByMethod(report, november, emptySet()),
        )
    }

    @Test
    fun `a year has every method and the refunds of Not set`() {
        val lines = FinanceRules.spendingByMethod(report, year, emptySet())
        assertEquals(
            listOf(
                MethodSpend(1, null, 1_000_00, 100_00, 3),
                MethodSpend(2, null, 500_00, 0, 1),
                MethodSpend(null, null, 200_00, 80_00, 2),
            ),
            lines,
        )
        assertEquals(listOf(900_00L, 500_00L, 120_00L), lines.map { it.net })
    }

    @Test
    fun `the lines add up to the summary and leave out income and transfers`() {
        val expected = mapOf(
            november to Triple(1_200_00L, 100_00L, 1_100_00L),
            year to Triple(1_700_00L, 180_00L, 1_520_00L),
        )
        for ((range, totals) in expected) {
            val lines = FinanceRules.spendingByMethod(report, range, emptySet())
            val summary = FinanceRules.summarize(report, range)
            assertEquals(totals, Triple(lines.sumOf { it.gross }, lines.sumOf { it.refunds }, lines.sumOf { it.net }))
            assertEquals(totals, Triple(summary.grossExpense, summary.refunds, summary.netExpense))
        }
    }

    @Test
    fun `direct accounts get their own lines and the total is unchanged`() {
        val txns = listOf(
            expense(2_000_00, date(11, 4), account = card),
            expense(500_00, date(11, 5), account = cash),
            expense(300_00, date(11, 6), account = bank),
            expense(100_00, date(11, 7), account = card, method = 2),
        )
        val lines = FinanceRules.spendingByMethod(txns, november, setOf(card, cash))
        assertEquals(
            listOf(
                MethodSpend(null, card, 2_000_00, 0, 1),
                MethodSpend(null, cash, 500_00, 0, 1),
                MethodSpend(2, null, 100_00, 0, 1),
                MethodSpend(null, null, 300_00, 0, 1),
            ),
            lines,
        )
        assertEquals(2_900_00L, lines.sumOf { it.net })
        assertEquals(2_900_00L, FinanceRules.summarize(txns, november).netExpense)
    }

    @Test
    fun `an empty month has no lines`() {
        val january = DateRange.month(YearMonth.of(2026, 1))
        assertTrue(FinanceRules.spendingByMethod(report, january, setOf(card)).isEmpty())
    }

    @Test
    fun `the expenses of a line are exactly its entries`() {
        assertEquals(report.take(3), FinanceRules.expensesOfMethod(report, 1, null, november, emptySet()))
        assertEquals(listOf(report[3]), FinanceRules.expensesOfMethod(report, null, null, november, emptySet()))
        assertEquals(listOf(report[7]), FinanceRules.expensesOfMethod(report, null, null, december, emptySet()))
    }

    @Test
    fun `the expenses of a direct account are not in Not set`() {
        val direct = expense(500_00, date(11, 5), account = cash)
        val byMethod = expense(100_00, date(11, 6), account = cash, method = 1)
        val other = expense(300_00, date(11, 7), account = bank)
        val txns = listOf(direct, byMethod, other)
        assertEquals(listOf(direct), FinanceRules.expensesOfMethod(txns, null, cash, november, setOf(cash)))
        assertEquals(listOf(other), FinanceRules.expensesOfMethod(txns, null, null, november, setOf(cash)))
        assertEquals(listOf(byMethod), FinanceRules.expensesOfMethod(txns, 1, null, november, setOf(cash)))
    }

    // --- by purpose ---

    @Test
    fun `purpose totals over all dates`() {
        val entries = FinanceRules.expensesOfPurpose(tripData, trip, null)
        val totals = FinanceRules.summarize(entries, DateRange.ALL)
        assertEquals(6_100_00L, totals.grossExpense)
        assertEquals(800_00L, totals.refunds)
        assertEquals(5_300_00L, totals.netExpense)
        val categories = FinanceRules.netByCategory(entries, DateRange.ALL)
        assertEquals(
            listOf(
                CategorySpend(travel, 4_000_00),
                CategorySpend(transport, 1_200_00),
                CategorySpend(food, 600_00),
                CategorySpend(gifts, 0),
                CategorySpend(shopping, -500_00),
            ),
            categories,
        )
        assertEquals(totals.netExpense, categories.sumOf { it.amount })
    }

    @Test
    fun `purpose totals of one month`() {
        val entries = FinanceRules.expensesOfPurpose(tripData, trip, november)
        val totals = FinanceRules.summarize(entries, november)
        assertEquals(900_00L, totals.grossExpense)
        assertEquals(800_00L, totals.refunds)
        assertEquals(100_00L, totals.netExpense)
        assertEquals(
            listOf(CategorySpend(food, 600_00), CategorySpend(gifts, 0), CategorySpend(shopping, -500_00)),
            FinanceRules.netByCategory(entries, november),
        )
    }

    @Test
    fun `net by category rolls up into the main group`() {
        val entries = FinanceRules.expensesOfPurpose(tripData, trip, november)
        assertEquals(
            listOf(CategorySpend(99, 100_00)),
            FinanceRules.netByCategory(entries, november, rollUp = { 99L }),
        )
    }

    @Test
    fun `spending by category still drops categories at or below zero`() {
        val entries = FinanceRules.expensesOfPurpose(tripData, trip, november)
        assertEquals(listOf(CategorySpend(food, 600_00)), FinanceRules.spendingByCategory(entries, november))
    }

    // --- purpose dates ---

    @Test
    fun `purpose dates are the first and last expense and a later refund does not stretch them`() {
        assertEquals(
            LocalDate.of(2026, 10, 12)..LocalDate.of(2026, 11, 28),
            FinanceRules.purposeDates(tripData, trip),
        )
    }

    @Test
    fun `purpose dates of one day and over a year end`() {
        val one = expense(100_00, date(12, 30), purpose = trip)
        assertEquals(
            LocalDate.of(2026, 12, 30)..LocalDate.of(2026, 12, 30),
            FinanceRules.purposeDates(listOf(one), trip),
        )
        val next = expense(100_00, date(1, 2, 2027), purpose = trip)
        assertEquals(
            LocalDate.of(2026, 12, 30)..LocalDate.of(2027, 1, 2),
            FinanceRules.purposeDates(listOf(next, one), trip),
        )
    }

    @Test
    fun `purpose dates come from refunds only when there is nothing else`() {
        val refunds = listOf(
            expense(10_00, date(11, 3), purpose = trip, refund = true),
            expense(10_00, date(11, 8), purpose = trip, refund = true),
        )
        assertEquals(
            LocalDate.of(2026, 11, 3)..LocalDate.of(2026, 11, 8),
            FinanceRules.purposeDates(refunds, trip),
        )
    }

    @Test
    fun `a purpose without expenses has no dates`() {
        assertNull(FinanceRules.purposeDates(tripData, 8))
    }
}

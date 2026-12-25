package com.homebudget.app.domain.finance

import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth

/** Item lines (schema v6) in the money totals. Groups: A = 1 and B = 2 sit under main group M = 10. */
class FinanceRulesLinesTest {

    private val groupA = 1L
    private val groupB = 2L
    private val main = 10L
    private val nov = YearMonth.of(2026, 11)
    private val novRange = DateRange.month(nov)
    private val day = LocalDateTime.of(2026, 11, 6, 12, 0)
    private val rollUp: (Long?) -> Long? = { if (it == groupA || it == groupB) main else it }

    private fun line(id: Long, group: Long, amount: Long) =
        ExpenseLine(id = id, uid = "uid-$id", item = "Item $id", categoryId = group, amount = amount)

    private fun withLines(vararg lines: ExpenseLine, amount: Long = lines.sumOf { it.amount }) = Transaction(
        id = 1, type = TransactionType.EXPENSE, amount = amount, accountId = 1, categoryId = null,
        occurredAt = day, lines = lines.toList(),
    )

    private fun plain(amount: Long, cat: Long, refund: Boolean = false) = Transaction(
        id = 2, type = TransactionType.EXPENSE, amount = amount, accountId = 1, categoryId = cat,
        isRefund = refund, occurredAt = day,
    )

    private val threeLines = withLines(line(1, groupA, 60_00), line(2, groupA, 40_00), line(3, groupB, 50_00))

    // --- categoryParts ---

    @Test
    fun `an expense without lines is one part with its group and amount`() {
        assertEquals(listOf(CategoryPart(groupA, 12_34)), FinanceRules.categoryParts(plain(12_34, groupA)))
    }

    @Test
    fun `an expense with lines has one part per line in order`() {
        assertEquals(
            listOf(CategoryPart(groupA, 60_00), CategoryPart(groupA, 40_00), CategoryPart(groupB, 50_00)),
            FinanceRules.categoryParts(threeLines),
        )
    }

    // --- spendingByCategory ---

    @Test
    fun `spending by category counts each line under its own group`() {
        assertEquals(
            listOf(CategorySpend(groupA, 100_00), CategorySpend(groupB, 50_00)),
            FinanceRules.spendingByCategory(listOf(threeLines), novRange),
        )
    }

    @Test
    fun `spending by category rolls the lines up into the main group`() {
        assertEquals(
            listOf(CategorySpend(main, 150_00)),
            FinanceRules.spendingByCategory(listOf(threeLines), novRange, rollUp),
        )
    }

    @Test
    fun `an expense with lines is counted once in the totals`() {
        val txns = listOf(threeLines)
        assertEquals(150_00L, FinanceRules.summarize(txns, novRange).grossExpense)
        assertEquals(150_00L, FinanceRules.spendingByCategory(txns, novRange).sumOf { it.amount })
    }

    @Test
    fun `a refund without lines subtracts from its own group only`() {
        val result = FinanceRules.spendingByCategory(listOf(threeLines, plain(30_00, groupA, refund = true)), novRange)
        assertEquals(listOf(CategorySpend(groupA, 70_00), CategorySpend(groupB, 50_00)), result)
    }

    // --- budgetUsage ---

    @Test
    fun `a budget on a group counts only the lines in that group`() {
        val usage = FinanceRules.budgetUsage(BudgetLimit(1, nov, groupA, 200_00), listOf(threeLines), rollUp)
        assertEquals(100_00L, usage.spent)
    }

    @Test
    fun `a budget on a main group counts the lines of all its groups`() {
        val usage = FinanceRules.budgetUsage(BudgetLimit(1, nov, main, 200_00), listOf(threeLines), rollUp)
        assertEquals(150_00L, usage.spent)
    }

    @Test
    fun `the overall budget counts the whole expense`() {
        val usage = FinanceRules.budgetUsage(BudgetLimit(1, nov, null, 200_00), listOf(threeLines), rollUp)
        assertEquals(150_00L, usage.spent)
    }

    // --- withAmount ---

    @Test
    fun `withAmount with the same amount returns an equal transaction`() {
        assertEquals(threeLines, FinanceRules.withAmount(threeLines, 150_00))
    }

    @Test
    fun `withAmount on an expense without lines changes only the amount`() {
        val t = plain(10_00, groupA)
        assertEquals(t.copy(amount = 4_00), FinanceRules.withAmount(t, 4_00))
    }

    @Test
    fun `withAmount gives the leftover paisa to the earliest of equal remainders`() {
        val t = withLines(line(1, groupA, 100), line(2, groupA, 100), line(3, groupB, 100))
        val scaled = FinanceRules.withAmount(t, 100)
        assertEquals(100L, scaled.amount)
        assertEquals(listOf(34L, 33L, 33L), scaled.lines.map { it.amount })
    }

    @Test
    fun `withAmount gives leftover paise to the largest remainders`() {
        val t = withLines(line(1, groupA, 1), line(2, groupB, 2))
        val scaled = FinanceRules.withAmount(t, 2)
        assertEquals(listOf(1L, 1L), scaled.lines.map { it.amount })
    }

    @Test
    fun `scaled lines always add up to the new amount`() {
        val t = withLines(line(1, groupA, 100), line(2, groupA, 100), line(3, groupB, 100))
        for (target in 0L..300L) {
            val scaled = FinanceRules.withAmount(t, target)
            assertEquals("target $target", target, scaled.amount)
            assertEquals("target $target", target, scaled.lines.sumOf { it.amount })
        }
        listOf(7L, 93L, 200L).forEach { target ->
            assertEquals(target, FinanceRules.withAmount(t, target).lines.sumOf { it.amount })
        }
    }

    @Test
    fun `scaling near the maximum amount sums exactly without overflow`() {
        val t = withLines(line(1, groupA, 60_000_000_000_000), line(2, groupB, 40_000_000_000_000))
        assertEquals(Money.MAX_AMOUNT, t.amount)
        val target = 99_999_999_999_999L
        val scaled = FinanceRules.withAmount(t, target)
        assertEquals(target, scaled.amount)
        assertEquals(target, scaled.lines.sumOf { it.amount })
        assertTrue(scaled.lines.all { it.amount > 0 })
    }

    @Test
    fun `withAmount rejects a negative amount`() {
        assertThrows(IllegalArgumentException::class.java) { FinanceRules.withAmount(threeLines, -1) }
    }

    @Test
    fun `withAmount keeps line ids, uids, items and groups`() {
        val scaled = FinanceRules.withAmount(threeLines, 75_00)
        assertEquals(threeLines.lines.map { it.id }, scaled.lines.map { it.id })
        assertEquals(threeLines.lines.map { it.uid }, scaled.lines.map { it.uid })
        assertEquals(threeLines.lines.map { it.item }, scaled.lines.map { it.item })
        assertEquals(threeLines.lines.map { it.categoryId }, scaled.lines.map { it.categoryId })
    }

    // --- withinGroups (group filter on the transaction list) ---

    @Test
    fun `a group filter keeps only that group's lines and their sum`() {
        val result = FinanceRules.withinGroups(threeLines, setOf(groupA), rollUp)
        assertEquals(100_00L, result.amount)
        assertEquals(listOf(1L, 2L), result.lines.map { it.id })
        assertEquals(100_00L, FinanceRules.summarize(listOf(result), novRange).grossExpense)
    }

    @Test
    fun `a main group includes its groups and overlapping choices count a line once`() {
        assertEquals(150_00L, FinanceRules.withinGroups(threeLines, setOf(main), rollUp).amount)
        assertEquals(150_00L, FinanceRules.withinGroups(threeLines, setOf(main, groupA, groupB), rollUp).amount)
    }

    @Test
    fun `a transaction without lines is unchanged by a group filter`() {
        val refund = plain(30_00, groupA, refund = true)
        assertEquals(refund, FinanceRules.withinGroups(refund, setOf(groupA), rollUp))
    }
}

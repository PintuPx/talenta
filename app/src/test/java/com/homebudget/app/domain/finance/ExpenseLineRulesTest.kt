package com.homebudget.app.domain.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpenseLineRulesTest {
    private fun line(amount: Long, item: String = "Rice", q: Long? = null, unit: String? = null) =
        ExpenseLineRules.Line(item, amount, q, unit)

    private fun check(
        lines: List<ExpenseLineRules.Line>,
        amount: Long = lines.sumOf { it.amount },
        isExpense: Boolean = true,
        isRefund: Boolean = false,
        isRepeating: Boolean = false,
        hasOwnGroup: Boolean = false,
        fromBill: Boolean = false,
    ) = ExpenseLineRules.problem(isExpense, isRefund, isRepeating, hasOwnGroup, fromBill, amount, lines)

    @Test
    fun `valid lines pass and no lines is never a problem`() {
        assertNull(check(listOf(line(600), line(400, q = 2_000, unit = "KG"))))
        assertNull(check(emptyList(), amount = 500, isExpense = false, fromBill = true))
    }

    @Test
    fun `where lines are not allowed`() {
        val two = listOf(line(600), line(400))
        assertEquals("Only an expense can have items", check(two, isExpense = false))
        assertEquals("A refund can't have items", check(two, isRefund = true))
        assertEquals("A repeating entry can't have items", check(two, isRepeating = true))
        assertEquals("An expense from a bill can't have items", check(two, fromBill = true))
        assertEquals("An expense with items has no group of its own", check(two, hasOwnGroup = true))
    }

    @Test
    fun `count, amounts and sum`() {
        val many = List(ExpenseLineRules.MAX_LINES + 1) { line(1) }
        assertEquals("Too many items", check(many))
        assertNull(check(List(ExpenseLineRules.MAX_LINES) { line(1) }))
        assertEquals("Each item must have an amount", check(listOf(line(1_000), line(0))))
        assertEquals("The items don't add up to the amount", check(listOf(line(1_100), line(-100)), amount = 1_000))
        assertEquals("The items don't add up to the amount", check(listOf(line(600), line(400)), amount = 999))
        // Lines that would wrap a Long around are refused by the per-line bound before any sum.
        assertEquals("The items don't add up to the amount", check(listOf(line(Long.MAX_VALUE), line(Long.MAX_VALUE)), amount = 1))
    }

    @Test
    fun `item text, quantity and unit`() {
        assertEquals("An item name is too long", check(listOf(line(100, item = "x".repeat(ExpenseLineRules.MAX_ITEM + 1)))))
        assertNull(check(listOf(line(100, item = "  " + "x".repeat(ExpenseLineRules.MAX_ITEM) + "  "))))
        assertEquals("Enter a quantity for the unit", check(listOf(line(100, unit = "KG"))))
        assertEquals("Pick a unit from the list", check(listOf(line(100, q = 1_000, unit = "box"))))
        assertEquals("Enter a quantity above 0", check(listOf(line(100, q = 0))))
        assertEquals("pcs needs a whole number", check(listOf(line(100, q = 1_500, unit = "PCS"))))
    }
}

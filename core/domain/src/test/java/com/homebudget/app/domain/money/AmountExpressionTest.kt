package com.homebudget.app.domain.money

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmountExpressionTest {

    private fun ev(s: String, neg: Boolean = false) = AmountExpression.evaluate(s, neg)

    private fun valid(minor: Long, rounded: Boolean = false, expr: Boolean = true) =
        ExpressionResult.Valid(minor, rounded, expr)

    @Test
    fun `order of operations`() {
        assertEquals(valid(25_000), ev("150+50*2"))
        assertEquals(valid(5_000), ev("100-100/2"))
    }

    @Test
    fun `brackets`() {
        assertEquals(valid(40_000), ev("(150+50)*2"))
        assertEquals(valid(40_000), ev("((150+50))*2"))
    }

    @Test
    fun `unary minus and sign rule`() {
        assertEquals(valid(500), ev("-5+10"))
        assertEquals(ExpressionResult.NotPositive, ev("10-20"))
        assertEquals(valid(-1_000), ev("10-20", neg = true))
        assertEquals(valid(500, expr = false), ev("+5"))
        assertEquals(valid(-500, expr = false), ev("-5", neg = true))
    }

    @Test
    fun `zero handling`() {
        assertEquals(ExpressionResult.NotPositive, ev("0"))
        assertEquals(valid(0, expr = false), ev("0", neg = true))
    }

    @Test
    fun `division rounding`() {
        assertEquals(valid(3_333, rounded = true), ev("100/3"))
        assertEquals(valid(250, rounded = false), ev("10/4"))
        assertEquals(ExpressionResult.DivisionByZero, ev("1/0"))
        assertEquals(ExpressionResult.DivisionByZero, ev("1/(2-2)"))
    }

    @Test
    fun `empty and unfinished`() {
        assertEquals(ExpressionResult.Empty, ev(""))
        assertEquals(ExpressionResult.Empty, ev("  ₹ "))
        assertEquals(ExpressionResult.Unfinished, ev("150+"))
        assertEquals(ExpressionResult.Unfinished, ev("*5"))
        assertEquals(ExpressionResult.Unfinished, ev("()"))
        assertEquals(ExpressionResult.Unfinished, ev("5(2)"))
        assertEquals(ExpressionResult.Unfinished, ev("."))
        assertEquals(ExpressionResult.Unfinished, ev("1/0+"))
    }

    @Test
    fun `brackets must match`() {
        assertEquals(ExpressionResult.BracketsDontMatch, ev("(1+2"))
        assertEquals(ExpressionResult.BracketsDontMatch, ev("1+2)"))
        assertEquals(ExpressionResult.BracketsDontMatch, ev("("))
        assertEquals(ExpressionResult.BracketsDontMatch, ev(")5("))
    }

    @Test
    fun `unknown characters`() {
        assertEquals(ExpressionResult.UnknownCharacter(3), ev("2*3a"))
        assertEquals(ExpressionResult.UnknownCharacter(3), ev("1.2.3"))
        assertEquals(ExpressionResult.UnknownCharacter(1), ev("1,2+1")) // a decimal comma only works in a plain number
        assertEquals(ExpressionResult.UnknownCharacter(0), ev("a(")) // unknown beats brackets
    }

    @Test
    fun `too many decimals`() {
        assertEquals(ExpressionResult.TooManyDecimals, ev("1.234"))
        assertEquals(ExpressionResult.TooManyDecimals, ev("1+2.345"))
        assertEquals(valid(125, expr = false), ev("1.25"))
        assertEquals(valid(50, expr = false), ev(".5"))
        assertEquals(valid(500, expr = false), ev("5."))
    }

    @Test
    fun `size limits`() {
        assertEquals(valid(Money.MAX_AMOUNT, expr = false), ev("1000000000000"))
        assertEquals(ExpressionResult.TooLarge, ev("1000000000000.01"))
        assertEquals(ExpressionResult.TooLarge, ev("1".repeat(101)))
        assertEquals(ExpressionResult.TooLarge, ev("(".repeat(21) + "1" + ")".repeat(21)))
        assertTrue(ev("(".repeat(20) + "1" + ")".repeat(20)) is ExpressionResult.Valid)
        assertEquals(ExpressionResult.TooLarge, ev("999999999999*1000000", neg = true))
        assertEquals(ExpressionResult.TooLarge, ev("1000000000000000"))
        // an oversized intermediate is rejected even if the final result is small
        assertEquals(ExpressionResult.TooLarge, ev("999999999999*999999999999/999999999999*0+1"))
    }

    @Test
    fun `cleaning`() {
        assertEquals(valid(125_000, expr = false), ev("₹ 1,250.00"))
        assertEquals(valid(123_456_700, expr = false), ev("12,34,567"))
        assertEquals(valid(123_456_700, expr = false), ev("1,234,567"))
        assertEquals("1250.00", AmountExpression.clean("\$1,250.00"))
        assertEquals("1*2/3-4", AmountExpression.clean(" 1×2÷3−4 "))
        assertEquals("1*2*-3", AmountExpression.clean("1x2X–3"))
        assertEquals(valid(100, expr = false), ev("1 "))
        assertEquals("1,2", AmountExpression.clean("1,2"))
        assertEquals("1,2345", AmountExpression.clean("1,2345"))
    }

    @Test
    fun `symbol mapping evaluates`() {
        assertEquals(valid(600), ev("2×3"))
        assertEquals(valid(500), ev("10÷2"))
        assertEquals(valid(500), ev("10−5"))
        assertEquals(valid(500), ev("10x0.5"))
    }

    @Test
    fun `wasExpression flag`() {
        assertTrue((ev("1+1") as ExpressionResult.Valid).wasExpression)
        assertTrue((ev("(5)") as ExpressionResult.Valid).wasExpression)
        assertFalse((ev("250") as ExpressionResult.Valid).wasExpression)
        assertFalse((ev("-5", neg = true) as ExpressionResult.Valid).wasExpression)
    }

    @Test
    fun `plain numbers agree with AmountParser`() {
        val samples = listOf(
            "0.5", "100", "1,250.00", "99999999999999.99", "1000000000000", "1000000000000.01",
            "12,34,567", "1,234,567.89", ".5", "5.", "0.01", "123.45", "123.4", "0", "1.234", "007",
            "12,5", "1,25", "1,2",
        )
        for (s in samples) {
            val expected = AmountParser.parse(s)
            val actual = ev(s)
            when (expected) {
                is AmountParseResult.Valid ->
                    assertEquals(s, expected.minor, (actual as ExpressionResult.Valid).minor)
                AmountParseResult.TooLarge -> assertEquals(s, ExpressionResult.TooLarge, actual)
                AmountParseResult.NotPositive -> assertEquals(s, ExpressionResult.NotPositive, actual)
                AmountParseResult.TooManyDecimals -> assertEquals(s, ExpressionResult.TooManyDecimals, actual)
                else -> Unit
            }
        }
    }

    @Test
    fun `plain numbers keep today's decimal comma and sign rules`() {
        assertEquals(valid(1250, expr = false), ev("12,5"))
        assertEquals(valid(120, expr = false), ev("1,2"))
        assertEquals(valid(-1250, expr = false), ev("-12,5", neg = true))
        assertEquals(ExpressionResult.NotPositive, ev("-5"))
        assertEquals(ExpressionResult.Unfinished, ev("-", neg = true))
        assertEquals(ExpressionResult.UnknownCharacter(1), ev("1a"))
    }

    @Test
    fun `currency with no decimals rounds to whole units`() {
        assertEquals(ExpressionResult.Valid(3_300, rounded = true, wasExpression = true), AmountExpression.evaluate("100/3", maxFractionDigits = 0))
        assertEquals(ExpressionResult.Valid(25_000, rounded = false, wasExpression = true), AmountExpression.evaluate("150+100", maxFractionDigits = 0))
        assertEquals(ExpressionResult.TooManyDecimals, AmountExpression.evaluate("1.5+1", maxFractionDigits = 0))
        assertEquals(ExpressionResult.TooManyDecimals, AmountExpression.evaluate("1.5", maxFractionDigits = 0))
        assertEquals(ExpressionResult.Valid(300, rounded = true, wasExpression = true), AmountExpression.evaluate("5/2", maxFractionDigits = 0))
    }
}

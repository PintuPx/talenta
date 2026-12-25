package com.homebudget.app.ui.common

import com.homebudget.app.domain.money.ExpressionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmountFieldTextTest {
    @Test
    fun validAndEmptyHaveNoWarning() {
        assertNull(amountWarning(ExpressionResult.Valid(100, rounded = false, wasExpression = true), 2))
        assertNull(amountWarning(ExpressionResult.Empty, 2))
        assertNull(amountWarning(ExpressionResult.Empty, 0))
    }

    @Test
    fun everyProblemHasFriendlyText() {
        for (digits in listOf(0, 2)) {
            assertEquals("Finish the sum, for example 150+50", amountWarning(ExpressionResult.Unfinished, digits))
            assertEquals("Use only numbers and + − × ÷ ( )", amountWarning(ExpressionResult.UnknownCharacter(3), digits))
            assertEquals("Brackets don't match", amountWarning(ExpressionResult.BracketsDontMatch, digits))
            assertEquals("Can't divide by zero", amountWarning(ExpressionResult.DivisionByZero, digits))
            assertEquals("Amount is too large", amountWarning(ExpressionResult.TooLarge, digits))
            assertEquals("Amount must be more than zero", amountWarning(ExpressionResult.NotPositive, digits))
        }
    }

    @Test
    fun tooManyDecimalsNamesTheLimit() {
        assertEquals("Use at most 2 decimal places", amountWarning(ExpressionResult.TooManyDecimals, 2))
        assertEquals("Use whole numbers only", amountWarning(ExpressionResult.TooManyDecimals, 0))
    }

    @Test
    fun previewOnlyForValidSums() {
        val fmt: (Long) -> String = { "R" + it }
        assertEquals("= R35000", amountPreview(ExpressionResult.Valid(35000, rounded = false, wasExpression = true), fmt))
        assertEquals("= R3333 · rounded", amountPreview(ExpressionResult.Valid(3333, rounded = true, wasExpression = true), fmt))
        assertNull(amountPreview(ExpressionResult.Valid(25000, rounded = false, wasExpression = false), fmt))
        assertNull(amountPreview(ExpressionResult.Unfinished, fmt))
        assertNull(amountPreview(ExpressionResult.Empty, fmt))
        assertNull(amountPreview(ExpressionResult.DivisionByZero, fmt))
    }
}

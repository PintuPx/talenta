package com.homebudget.app.domain.money

import java.math.BigDecimal
import java.math.RoundingMode

sealed interface ExpressionResult {
    data class Valid(val minor: Long, val rounded: Boolean, val wasExpression: Boolean) : ExpressionResult
    data object Empty : ExpressionResult

    /** e.g. "150+", "(", "*5". */
    data object Unfinished : ExpressionResult

    /** [index] points into the text returned by [AmountExpression.clean]. */
    data class UnknownCharacter(val index: Int) : ExpressionResult
    data object BracketsDontMatch : ExpressionResult
    data object DivisionByZero : ExpressionResult

    /** |result| > [Money.MAX_AMOUNT], any intermediate |x| >= 10^15, or input too long or too deep. */
    data object TooLarge : ExpressionResult

    /** Result <= 0 when negatives are not allowed. Zero is allowed only when negatives are allowed. */
    data object NotPositive : ExpressionResult

    /** A typed number has more than [Money.MAX_FRACTION_DIGITS] decimals. */
    data object TooManyDecimals : ExpressionResult
}

/**
 * Evaluates a typed amount such as "150+50*2" or "(150+50)*2" without floating point.
 * Pure Kotlin; arithmetic uses [BigDecimal].
 */
object AmountExpression {
    const val MAX_LENGTH = 100
    const val MAX_DEPTH = 20

    private val LIMIT: BigDecimal = BigDecimal.TEN.pow(15)
    private val MAX_MINOR: BigDecimal = BigDecimal.valueOf(Money.MAX_AMOUNT)
    private val digitRun = Regex("[0-9][0-9,]*")
    private val westernGroups = Regex("^[0-9]{1,3}(,[0-9]{3})+$")
    private val indianGroups = Regex("^[0-9]{1,3}(,[0-9]{2})*,[0-9]{3}$")
    private const val OPS = "+-*/()"

    fun clean(input: String): String {
        val sb = StringBuilder()
        for (ch in input.trim()) {
            when {
                ch == '₹' || ch == '$' || ch == '€' || ch == '£' -> Unit
                Character.isWhitespace(ch) || ch == ' ' || ch == ' ' || ch == ' ' -> Unit
                ch == '×' || ch == 'x' || ch == 'X' -> sb.append('*')
                ch == '÷' -> sb.append('/')
                ch == '−' || ch == '–' -> sb.append('-')
                else -> sb.append(ch)
            }
        }
        val s = sb.toString()
        if (!s.contains(',')) return s
        return digitRun.replace(s) { m ->
            val prevIsDot = m.range.first > 0 && s[m.range.first - 1] == '.'
            val t = m.value
            if (!prevIsDot && (westernGroups.matches(t) || indianGroups.matches(t))) t.replace(",", "") else t
        }
    }

    fun evaluate(
        input: String,
        allowNegative: Boolean = false,
        maxFractionDigits: Int = Money.MAX_FRACTION_DIGITS,
    ): ExpressionResult {
        require(maxFractionDigits in 0..Money.MAX_FRACTION_DIGITS) { "maxFractionDigits must be 0..${Money.MAX_FRACTION_DIGITS}" }
        val s = clean(input)
        if (s.isEmpty()) return ExpressionResult.Empty
        if (s.length > MAX_LENGTH) return ExpressionResult.TooLarge
        // A plain number (no operator after an optional leading minus) keeps today's AmountParser
        // behaviour exactly, including "12,5" as a decimal comma. Only real sums use the parser below.
        if (s.drop(1).none { it in "+-*/()" } && s.first() !in "+*/()") return plainNumber(s, allowNegative, maxFractionDigits)

        // 1. Unknown characters and second dots in one number.
        var dots = 0
        for ((i, ch) in s.withIndex()) {
            when {
                ch in '0'..'9' -> Unit
                ch == '.' -> {
                    dots++
                    if (dots > 1) return ExpressionResult.UnknownCharacter(i)
                }
                OPS.indexOf(ch) >= 0 -> dots = 0
                else -> return ExpressionResult.UnknownCharacter(i)
            }
        }
        // 2. Brackets.
        var open = 0
        for (ch in s) {
            if (ch == '(') open++
            else if (ch == ')') {
                open--
                if (open < 0) return ExpressionResult.BracketsDontMatch
            }
        }
        if (open != 0) return ExpressionResult.BracketsDontMatch
        // 3. Decimals.
        var i = 0
        while (i < s.length) {
            if (s[i] == '.') {
                var j = i + 1
                while (j < s.length && s[j] in '0'..'9') j++
                if (j - i - 1 > maxFractionDigits) return ExpressionResult.TooManyDecimals
                i = j
            } else i++
        }

        // 4. Parse, then evaluate.
        val node = try {
            Parser(s).parseAll()
        } catch (e: Stop) {
            return e.result
        }
        val exact = try {
            eval(node)
        } catch (e: Stop) {
            return e.result
        }

        // Round to the currency's decimals; minor units are always hundredths (Money.SCALE).
        val scaled = exact.setScale(maxFractionDigits, RoundingMode.HALF_UP)
        val rounded = scaled.compareTo(exact) != 0
        val minorBd = scaled.movePointRight(Money.MAX_FRACTION_DIGITS).setScale(0)
        if (minorBd.abs() > MAX_MINOR) return ExpressionResult.TooLarge
        val minor = minorBd.longValueExact()
        if (!allowNegative && minor <= 0L) return ExpressionResult.NotPositive
        val wasExpression = s[0] == '(' || s.drop(1).any { OPS.indexOf(it) >= 0 }
        return ExpressionResult.Valid(minor, rounded, wasExpression)
    }

    private class Stop(val result: ExpressionResult) : RuntimeException(null, null, false, false)

    private sealed interface Node {
        class Num(val value: BigDecimal) : Node
        class Neg(val inner: Node) : Node
        class Bin(val op: Char, val left: Node, val right: Node) : Node
    }

    private fun check(v: BigDecimal): BigDecimal {
        if (v.abs() >= LIMIT) throw Stop(ExpressionResult.TooLarge)
        return v
    }

    private fun eval(n: Node): BigDecimal = when (n) {
        is Node.Num -> check(n.value)
        is Node.Neg -> eval(n.inner).negate()
        is Node.Bin -> {
            val l = eval(n.left)
            val r = eval(n.right)
            check(
                when (n.op) {
                    '+' -> l.add(r)
                    '-' -> l.subtract(r)
                    '*' -> l.multiply(r)
                    else -> {
                        if (r.signum() == 0) throw Stop(ExpressionResult.DivisionByZero)
                        l.divide(r, 10, RoundingMode.HALF_UP)
                    }
                },
            )
        }
    }

    private class Parser(private val s: String) {
        private var pos = 0
        private var depth = 0

        fun parseAll(): Node {
            val n = expr()
            if (pos < s.length) throw Stop(ExpressionResult.Unfinished)
            return n
        }

        private fun peek(): Char? = if (pos < s.length) s[pos] else null

        private fun expr(): Node {
            var left = term()
            while (true) {
                val c = peek()
                if (c == '+' || c == '-') {
                    pos++
                    left = Node.Bin(c, left, term())
                } else return left
            }
        }

        private fun term(): Node {
            var left = factor()
            while (true) {
                val c = peek()
                if (c == '*' || c == '/') {
                    pos++
                    left = Node.Bin(c, left, factor())
                } else return left
            }
        }

        private fun factor(): Node {
            val c = peek() ?: throw Stop(ExpressionResult.Unfinished)
            return when {
                c == '+' -> {
                    pos++
                    guarded { factor() }
                }
                c == '-' -> {
                    pos++
                    Node.Neg(guarded { factor() })
                }
                c == '(' -> {
                    pos++
                    val inner = guarded { expr() }
                    if (peek() != ')') throw Stop(ExpressionResult.Unfinished)
                    pos++
                    inner
                }
                c in '0'..'9' || c == '.' -> number()
                else -> throw Stop(ExpressionResult.Unfinished)
            }
        }

        private inline fun guarded(block: () -> Node): Node {
            depth++
            if (depth > MAX_DEPTH) throw Stop(ExpressionResult.TooLarge)
            val r = block()
            depth--
            return r
        }

        private fun number(): Node {
            val start = pos
            var digits = 0
            while (pos < s.length && (s[pos] in '0'..'9' || s[pos] == '.')) {
                if (s[pos] != '.') digits++
                pos++
            }
            if (digits == 0) throw Stop(ExpressionResult.Unfinished)
            var t = s.substring(start, pos)
            if (t.startsWith(".")) t = "0$t"
            if (t.endsWith(".")) t = t.dropLast(1)
            return Node.Num(BigDecimal(t))
        }
    }

    /** Maps [AmountParser] results for a plain number, so typing a single amount behaves exactly as before. */
    private fun plainNumber(s: String, allowNegative: Boolean, maxFractionDigits: Int): ExpressionResult {
        val r = if (allowNegative) AmountParser.parseSigned(s, maxFractionDigits) else AmountParser.parse(s, maxFractionDigits)
        return when (r) {
            is AmountParseResult.Valid -> ExpressionResult.Valid(r.minor, rounded = false, wasExpression = false)
            AmountParseResult.Empty -> ExpressionResult.Unfinished // only a sign was typed, e.g. "-"
            AmountParseResult.NotPositive -> ExpressionResult.NotPositive
            AmountParseResult.TooManyDecimals -> ExpressionResult.TooManyDecimals
            AmountParseResult.TooLarge -> ExpressionResult.TooLarge
            AmountParseResult.NotANumber -> {
                var dots = 0
                val bad = s.indices.firstOrNull { i ->
                    val ch = s[i]
                    if (ch == '.') ++dots > 1 else ch !in '0'..'9' && ch != ',' && !(i == 0 && ch == '-')
                }
                if (bad == null) ExpressionResult.Unfinished else ExpressionResult.UnknownCharacter(bad)
            }
        }
    }
}

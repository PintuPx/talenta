package com.homebudget.app.domain.finance

import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** Half-open period [start, endExclusive) in floating local time. */
data class DateRange(val start: LocalDateTime, val endExclusive: LocalDateTime) {
    init {
        require(endExclusive > start) { "Empty date range" }
    }

    operator fun contains(t: LocalDateTime): Boolean = t >= start && t < endExclusive

    companion object {
        /** Every representable date; used for "all time" totals. */
        val ALL = DateRange(LocalDateTime.of(1, 1, 1, 0, 0), LocalDateTime.of(9999, 12, 31, 23, 59, 59))

        fun month(ym: YearMonth): DateRange =
            DateRange(ym.atDay(1).atStartOfDay(), ym.plusMonths(1).atDay(1).atStartOfDay())

        fun days(fromInclusive: LocalDate, toInclusive: LocalDate): DateRange =
            DateRange(fromInclusive.atStartOfDay(), toInclusive.plusDays(1).atStartOfDay())
    }
}

/**
 * Totals for a period. [income], [grossExpense] and [refunds] are non-negative minor units;
 * [netExpense] and [netSavings] may be negative.
 */
data class PeriodSummary(
    val income: Long,
    /** Sum of non-refund expenses. */
    val grossExpense: Long,
    /** Sum of refunds (they reduce spending). */
    val refunds: Long,
) {
    /** What the user actually spent: gross expenses minus refunds. */
    val netExpense: Long get() = grossExpense - refunds
    val netSavings: Long get() = income - netExpense

    companion object {
        val ZERO = PeriodSummary(0, 0, 0)
    }
}

data class CategorySpend(val categoryId: Long?, val amount: Long)

/**
 * Spending of one line of the payment method report. [methodId] set: a method. [methodId] null and [accountId]
 * set: a direct account (credit card or cash). Both null: Not set. [count] includes refunds.
 */
data class MethodSpend(val methodId: Long?, val accountId: Long?, val gross: Long, val refunds: Long, val count: Int) {
    val net: Long get() = gross - refunds
}

/**
 * One part of a transaction's amount booked under one group: a line of an expense with item lines,
 * or the whole amount under [Transaction.categoryId] when it has none. Amounts are positive minor
 * units; a refund's sign is applied by the caller.
 */
data class CategoryPart(val categoryId: Long?, val amount: Long)

data class BudgetUsage(val limit: Long, val spent: Long) {
    val remaining: Long get() = limit - spent
    val isOverspent: Boolean get() = spent > limit

    /** Fraction for progress indicators only (UI); never used for money arithmetic. */
    val fractionUsed: Float
        get() = if (limit <= 0) (if (spent > 0) 1f else 0f) else spent.toFloat() / limit.toFloat()

    /** Integer comparison: spent >= limit * percent / 100. */
    fun reachedThreshold(percent: Int): Boolean = limit > 0 && spent * 100 >= limit * percent
}

/**
 * The single source of truth for every financial number shown in the app.
 * The dashboard, transaction list, account list and (future) reports all call these functions.
 * Rules are documented in docs/ACCOUNTING_RULES.md.
 */
object FinanceRules {

    /** Signed effect of [t] on the balance of account [accountId]. */
    fun balanceEffect(t: Transaction, accountId: Long): Long = when (t.type) {
        TransactionType.INCOME -> if (t.accountId == accountId) t.amount else 0
        TransactionType.EXPENSE ->
            if (t.accountId == accountId) (if (t.isRefund) t.amount else -t.amount) else 0
        TransactionType.TRANSFER -> {
            var e = 0L
            if (t.accountId == accountId) e -= t.amount
            if (t.toAccountId == accountId) e += t.amount
            e
        }
    }

    /** balance = openingBalance + Σ balanceEffect over all transactions (all dates). */
    fun accountBalances(accounts: List<Account>, transactions: List<Transaction>): Map<Long, Long> {
        val result = HashMap<Long, Long>(accounts.size * 2)
        accounts.forEach { result[it.id] = it.openingBalance }
        for (t in transactions) {
            when (t.type) {
                TransactionType.INCOME -> result.add(t.accountId, t.amount)
                TransactionType.EXPENSE -> result.add(t.accountId, if (t.isRefund) t.amount else -t.amount)
                TransactionType.TRANSFER -> {
                    val to = t.toAccountId ?: continue
                    if (to == t.accountId) continue
                    result.add(t.accountId, -t.amount)
                    result.add(to, t.amount)
                }
            }
        }
        return result
    }

    private fun HashMap<Long, Long>.add(key: Long, delta: Long) {
        val current = this[key] ?: return // ignore transactions of unknown accounts
        this[key] = current + delta
    }

    /**
     * What one group of the Accounts screen shows: the balances of its non-archived [accounts], whatever their Include
     * in total setting. The overall total is [totalBalance], which honours that setting.
     */
    fun groupBalance(accounts: List<Account>, balances: Map<Long, Long>): Long =
        accounts.filter { !it.archived }.sumOf { balances[it.id] ?: 0L }

    /** Sum of balances of non-archived accounts flagged includeInTotal. Credit-card debt reduces it. */
    fun totalBalance(accounts: List<Account>, balances: Map<Long, Long>): Long =
        accounts.filter { it.includeInTotal && !it.archived }.sumOf { balances[it.id] ?: 0L }

    // ---- 0.5.0 batch 2 contract (design .wip/design/0.5.0-batch2-accounts-cards.md § 2, § 4.1). ----

    /** Amount owed on a card with [balance]: max(0, -balance). A positive balance is "in credit" and owes 0. */
    fun cardOwed(balance: Long): Long = if (balance < 0) -balance else 0L

    /** The statement date of [month]: [statementDay] (1..31), or the month's last day when the month is shorter. */
    fun statementDate(statementDay: Int, month: YearMonth): LocalDate =
        month.atDay(minOf(statementDay, month.lengthOfMonth()))

    /**
     * Next payment due date on or after [today] for [cycle] (owner decision 2026-12-17): the EARLIEST
     * statementDate(k) + paymentDueDays that is >= today, over the statements of the 4 previous months, this
     * month and the next month. A term is 0..60 days (ceil(60/28) + 1 = 4 months back covers the longest term),
     * so an earlier statement's due date is never skipped because a later statement exists. A due date equal
     * to today is not yet passed (returned). The next month's statement is always after today, so a result exists.
     */
    fun nextDueDate(cycle: com.homebudget.app.domain.model.BillingCycle, today: LocalDate): LocalDate {
        val thisMonth = YearMonth.from(today)
        val term = cycle.paymentDueDays.toLong()
        for (back in 4L downTo 0L) {
            val due = statementDate(cycle.statementDay, thisMonth.minusMonths(back)).plusDays(term)
            if (due >= today) return due
        }
        return statementDate(cycle.statementDay, thisMonth.plusMonths(1)).plusDays(term)
    }

    /** Latest statement date strictly before [today]. */
    fun latestClosedStatementDate(statementDay: Int, today: LocalDate): LocalDate {
        val month = YearMonth.from(today)
        val thisMonth = statementDate(statementDay, month)
        return if (thisMonth < today) thisMonth else statementDate(statementDay, month.minusMonths(1))
    }

    /** The statement date of the month before [statementDate]'s month (clamped to that month's end). */
    fun previousStatementDate(statementDay: Int, statementDate: LocalDate): LocalDate =
        statementDate(statementDay, YearMonth.from(statementDate).minusMonths(1))

    /** Statement figures of [card] on [today]; works for any account with a billing cycle. */
    fun cardStatementFigures(card: Account, transactions: List<Transaction>, today: LocalDate): CardStatementFigures {
        fun owedAfter(entries: List<Transaction>): Long =
            cardOwed(card.openingBalance + entries.sumOf { balanceEffect(it, card.id) })

        val outstanding = owedAfter(transactions)
        val cycle = card.card?.cycle
            ?: return CardStatementFigures.Unavailable(StatementUnavailable.NO_BILLING_CYCLE, outstanding)
        val balanceDate = card.card?.balanceDate
        val closed = latestClosedStatementDate(cycle.statementDay, today)
        if (balanceDate != null && closed < balanceDate) {
            return CardStatementFigures.Unavailable(StatementUnavailable.BEFORE_BALANCE_DATE, outstanding)
        }
        val amount = owedAfter(transactions.filter { it.occurredAt.toLocalDate() <= closed })
        val paid = transactions
            .filter {
                it.type == TransactionType.TRANSFER && it.toAccountId == card.id && it.accountId != card.id &&
                    it.occurredAt.toLocalDate() > closed
            }
            .sumOf { it.amount }
        val previous = previousStatementDate(cycle.statementDay, closed)
        val spending = if (balanceDate != null && previous < balanceDate) {
            null
        } else {
            val from = previous.plusDays(1)
            CardCycleSpending(
                from = from,
                to = closed,
                totals = summarize(transactions.filter { it.accountId == card.id }, DateRange.days(from, closed)),
            )
        }
        return CardStatementFigures.Available(
            statementDate = closed,
            dueDate = closed.plusDays(cycle.paymentDueDays.toLong()),
            statementAmount = amount,
            paymentsAfter = paid,
            leftToPay = maxOf(0L, amount - paid),
            outstanding = outstanding,
            spending = spending,
        )
    }

    /** Suggested amount of a card payment; null = nothing to suggest. */
    fun cardPaymentSuggestion(type: CardPaymentType, figures: CardStatementFigures): Long? {
        if (figures.outstanding <= 0L) return null
        return when (type) {
            CardPaymentType.FULL_OUTSTANDING -> figures.outstanding
            CardPaymentType.STATEMENT_DUE -> (figures as? CardStatementFigures.Available)
                ?.let { minOf(it.leftToPay, it.outstanding) }
                ?.takeIf { it > 0L }
        }
    }

    /** Amount the form starts with when a repeating card payment is due; null = leave empty. */
    fun raisedCardPaymentAmount(
        amountMode: AmountMode,
        ruleAmount: Long?,
        type: CardPaymentType,
        figures: CardStatementFigures?,
    ): Long? {
        if (amountMode == AmountMode.FIXED) return ruleAmount
        if (figures != null && figures.outstanding <= 0L) return null
        val noStatement = figures == null || figures is CardStatementFigures.Unavailable
        if (type == CardPaymentType.STATEMENT_DUE && noStatement) return ruleAmount
        return figures?.let { cardPaymentSuggestion(type, it) }
    }

    /** The date for "Was due <date>", or null. */
    fun wasDueDate(figures: CardStatementFigures, today: LocalDate): LocalDate? =
        (figures as? CardStatementFigures.Available)
            ?.takeIf { it.leftToPay > 0L && it.outstanding > 0L && it.dueDate < today }
            ?.dueDate

    /**
     * Balance of an investment account with a saved value (D2.3): [value] plus the effect of every
     * transaction on [accountId] dated strictly after [valueDate] (local date). Same-day transfers are
     * already inside the value.
     */
    fun investmentBalance(value: Long, valueDate: LocalDate, accountId: Long, transactions: List<Transaction>): Long =
        value + transactions
            .filter { it.occurredAt.toLocalDate() > valueDate }
            .sumOf { balanceEffect(it, accountId) }

    /**
     * [accountBalances] with each account in [values] (account id -> value, value date) replaced by
     * [investmentBalance]. Replaces the plain overwrite in AccountRepository.observeBalances.
     */
    fun balancesWithValuations(
        accounts: List<Account>,
        transactions: List<Transaction>,
        values: Map<Long, Pair<Long, LocalDate>>,
    ): Map<Long, Long> {
        val result = HashMap(accountBalances(accounts, transactions))
        for ((accountId, valued) in values) {
            if (accountId !in result) continue
            result[accountId] = investmentBalance(valued.first, valued.second, accountId, transactions)
        }
        return result
    }

    // ---- 0.5.0 Batch A contract (A0; bodies by A1.3 and A1.5, callers changed by A8.2). ----

    /**
     * Average monthly spending of the Reports chart (row 252): the sum of [monthlySpending] (net expense of each
     * month with entries) divided by their count, rounded toward zero; 0 when the list is empty. Same result as
     * today's `ReportsViewModel` code it replaces.
     */
    fun averageMonthlySpending(monthlySpending: List<Long>): Long {
        if (monthlySpending.isEmpty()) return 0L
        val sum = monthlySpending.fold(BigInteger.ZERO) { acc, v -> acc.add(BigInteger.valueOf(v)) }
        return sum.divide(BigInteger.valueOf(monthlySpending.size.toLong())).toLong()
    }

    /**
     * Savings rate in whole percent ((income - netExpense) / income, rounded toward zero), or null when [income]
     * is not above 0 (row 260). Long-safe at Money.MAX_AMOUNT of either sign, capped to the Int range before display.
     * Replaces `Reports.savingsRatePercent`.
     */
    fun savingsRatePercent(income: Long, netExpense: Long): Int? {
        if (income <= 0) return null
        val pct = BigInteger.valueOf(income).subtract(BigInteger.valueOf(netExpense))
            .multiply(BigInteger.valueOf(100)).divide(BigInteger.valueOf(income))
        return pct.max(BigInteger.valueOf(Int.MIN_VALUE.toLong())).min(BigInteger.valueOf(Int.MAX_VALUE.toLong())).toInt()
    }

    /** Income / expense / refund totals for [range]. Transfers are always excluded. */
    fun summarize(transactions: List<Transaction>, range: DateRange): PeriodSummary {
        var income = 0L
        var expense = 0L
        var refunds = 0L
        for (t in transactions) {
            if (t.occurredAt !in range) continue
            when (t.type) {
                TransactionType.INCOME -> income += t.amount
                TransactionType.EXPENSE -> if (t.isRefund) refunds += t.amount else expense += t.amount
                TransactionType.TRANSFER -> Unit
            }
        }
        return PeriodSummary(income, expense, refunds)
    }

    /** Deposits from non-investment accounts into investments; transfers between investments are ignored. */
    fun investedThisPeriod(
        transactions: List<Transaction>,
        investmentAccountIds: Set<Long>,
        range: DateRange,
    ): Long = transactions.sumOf { transaction ->
        if (transaction.type == TransactionType.TRANSFER &&
            transaction.occurredAt in range &&
            transaction.toAccountId?.let { it in investmentAccountIds } == true &&
            transaction.accountId !in investmentAccountIds
        ) {
            transaction.amount
        } else {
            0L
        }
    }

    /**
     * The parts of [t] by group: one part per item line when it has lines (the lines add up to
     * [Transaction.amount], checked on save and on restore), otherwise one part with the whole
     * amount under [Transaction.categoryId]. Every per-group total (spending by group, budgets,
     * group filters) goes through this, so an expense with lines counts each line under its own
     * group. Totals that don't depend on the group ([summarize], balances, net worth) keep using
     * [Transaction.amount], so the expense counts once.
     */
    fun categoryParts(t: Transaction): List<CategoryPart> =
        if (t.lines.isEmpty()) {
            listOf(CategoryPart(t.categoryId, t.amount))
        } else {
            t.lines.map { CategoryPart(it.categoryId, it.amount) }
        }

    /**
     * [t] as counted under a group filter: an expense with item lines keeps only the lines in
     * [groupIds] (a main group includes its groups, matched through [rollUp]) and its amount becomes
     * their sum; a line matching more than one of them is counted once. A transaction without lines
     * is returned unchanged, so pass only transactions the filter already matched. For totals and
     * sorting; the result is never saved.
     */
    fun withinGroups(t: Transaction, groupIds: Set<Long>, rollUp: (Long?) -> Long?): Transaction {
        if (t.lines.isEmpty()) return t
        val lines = t.lines.filter { it.categoryId in groupIds || rollUp(it.categoryId) in groupIds }
        return t.copy(amount = linesTotal(lines.map { it.amount }), lines = lines)
    }

    /**
     * [t] counted at [amount] instead of its full amount, e.g. one person's "For" share in Reports.
     * Item lines are scaled in proportion so they still add up exactly to [amount]: each line gets
     * the whole-paisa floor of its share, and the paise left over go one each to the lines with the
     * largest remainders (a tie goes to the earlier line). Integer arithmetic only. The result is
     * for calculation and display; it is never saved.
     */
    fun withAmount(t: Transaction, amount: Long): Transaction {
        require(amount >= 0) { "Negative amount" }
        if (amount == t.amount) return t
        if (t.lines.isEmpty() || t.amount <= 0) return t.copy(amount = amount)
        val total = BigInteger.valueOf(t.amount)
        val target = BigInteger.valueOf(amount)
        val floors = LongArray(t.lines.size)
        val remainders = arrayOfNulls<BigInteger>(t.lines.size)
        t.lines.forEachIndexed { i, line ->
            val qr = BigInteger.valueOf(line.amount).multiply(target).divideAndRemainder(total)
            floors[i] = qr[0].toLong()
            remainders[i] = qr[1]
        }
        var leftover = amount - floors.sum()
        val order = t.lines.indices.sortedWith(compareByDescending<Int> { remainders[it]!! }.thenBy { it })
        for (i in order) {
            if (leftover <= 0) break
            floors[i] += 1
            leftover -= 1
        }
        return t.copy(amount = amount, lines = t.lines.mapIndexed { i, line -> line.copy(amount = floors[i]) })
    }

    /**
     * The amount of a line bought as [quantityMilli] thousandths at [rateMinor] per unit (e.g. 2.1 kg
     * at ₹90 = ₹189), rounded half-up to the currency's [fractionDigits] (minor units are always
     * hundredths, so 0 decimals rounds to whole units). Integer arithmetic only. Null when the result
     * is above [Money.MAX_AMOUNT].
     */
    fun lineAmount(quantityMilli: Long, rateMinor: Long, fractionDigits: Int = Money.MAX_FRACTION_DIGITS): Long? {
        require(quantityMilli > 0 && rateMinor > 0) { "Quantity and rate must be above 0" }
        require(fractionDigits in 0..Money.MAX_FRACTION_DIGITS) { "fractionDigits must be 0..${Money.MAX_FRACTION_DIGITS}" }
        val step = BigInteger.TEN.pow(Money.MAX_FRACTION_DIGITS - fractionDigits)
        val divisor = BigInteger.valueOf(1000).multiply(step)
        val exact = BigInteger.valueOf(quantityMilli).multiply(BigInteger.valueOf(rateMinor))
        val result = exact.add(divisor.shiftRight(1)).divide(divisor).multiply(step)
        return if (result > BigInteger.valueOf(Money.MAX_AMOUNT)) null else result.toLong()
    }

    /**
     * Price of one unit of the line's own unit: [amount] ÷ quantity, rounded half-up to whole minor
     * units. No quantity counts as 1, so the price is the amount.
     */
    fun unitPrice(amount: Long, quantityMilli: Long?): Long = pricePer(amount, quantityMilli, 1L)

    /**
     * Price per base unit of the line's unit family (per kg for g, per L for ml), so lines in kg and g
     * (or L and ml) compare; pcs and pack stay as they are. No quantity counts as 1 of [unit].
     */
    fun unitPriceInBase(amount: Long, quantityMilli: Long?, unit: StockUnit?): Long =
        pricePer(amount, quantityMilli, unit?.let { LineQuantity.perBase(it) } ?: 1L)

    /**
     * Total of item line amounts (each at most [Money.MAX_AMOUNT], at most [ExpenseLineRules.MAX_LINES]
     * lines, so far from overflow; [Math.addExact] makes any overflow an error instead of a wrong total).
     */
    fun linesTotal(amounts: Iterable<Long>): Long = amounts.fold(0L) { acc, a -> Math.addExact(acc, a) }

    /** Mean of [prices], rounded down to whole minor units; exact for any Long values. */
    fun averagePrice(prices: List<Long>): Long {
        require(prices.isNotEmpty()) { "No prices" }
        val sum = prices.fold(BigInteger.ZERO) { acc, p -> acc.add(BigInteger.valueOf(p)) }
        return sum.divide(BigInteger.valueOf(prices.size.toLong())).toLong()
    }

    /**
     * Change from [first] to [latest] in whole percent (rounded toward zero), or null when [first] is
     * not above 0. Exact for any Long values; capped to the Int range.
     */
    fun priceChangePercent(first: Long, latest: Long): Int? {
        if (first <= 0) return null
        val pct = BigInteger.valueOf(latest).subtract(BigInteger.valueOf(first))
            .multiply(BigInteger.valueOf(100)).divide(BigInteger.valueOf(first))
        return pct.max(BigInteger.valueOf(Int.MIN_VALUE.toLong())).min(BigInteger.valueOf(Int.MAX_VALUE.toLong())).toInt()
    }

    private fun pricePer(amount: Long, quantityMilli: Long?, perBase: Long): Long {
        require(amount >= 0) { "Negative amount" }
        val q = quantityMilli ?: 1000L
        require(q > 0) { "Quantity must be above 0" }
        val n = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(1000L * perBase))
        val d = BigInteger.valueOf(q)
        return n.add(d.shiftRight(1)).divide(d).longValueExact()
    }

    /**
     * Net spending per expense category in [range] (expenses minus refunds), largest first.
     * Categories whose refunds equal or exceed their expenses are omitted. An expense with item
     * lines adds each line under its own group.
     */
    fun spendingByCategory(
        transactions: List<Transaction>,
        range: DateRange,
        /** Maps a category to the one it is reported under, e.g. a group to its main group. */
        rollUp: (Long?) -> Long? = { it },
    ): List<CategorySpend> = spendingByCategoryWhere(transactions, range, includePart = { true }, rollUp = rollUp)

    /**
     * As [spendingByCategory], counting only the parts whose own (not rolled-up) group passes
     * [includePart], e.g. the lines inside one main group.
     */
    fun spendingByCategoryWhere(
        transactions: List<Transaction>,
        range: DateRange,
        includePart: (Long?) -> Boolean,
        rollUp: (Long?) -> Long? = { it },
    ): List<CategorySpend> {
        val map = LinkedHashMap<Long?, Long>()
        for (t in transactions) {
            if (t.type != TransactionType.EXPENSE || t.occurredAt !in range) continue
            for (part in categoryParts(t)) {
                if (!includePart(part.categoryId)) continue
                val delta = if (t.isRefund) -part.amount else part.amount
                val key = rollUp(part.categoryId)
                map[key] = (map[key] ?: 0L) + delta
            }
        }
        return map.filterValues { it > 0 }
            .map { CategorySpend(it.key, it.value) }
            .sortedByDescending { it.amount }
    }

    // ---- Payment methods and purposes. ----

    /**
     * Expenses in [range] by their own method; without a method, by account for [directAccountIds], else Not set.
     * Largest net first, Not set last; only lines with entries. The sums equal [summarize] of the same entries.
     */
    fun spendingByMethod(
        transactions: List<Transaction>,
        range: DateRange,
        directAccountIds: Set<Long>,
    ): List<MethodSpend> =
        transactions.filter { it.type == TransactionType.EXPENSE && it.occurredAt in range }
            .groupBy { methodKey(it, directAccountIds) }
            .map { (key, entries) ->
                val totals = summarize(entries, range)
                MethodSpend(key.first, key.second, totals.grossExpense, totals.refunds, entries.size)
            }
            .sortedWith(
                compareBy<MethodSpend> { it.methodId == null && it.accountId == null }.thenByDescending { it.net },
            )

    /** The expenses and refunds behind one line of [spendingByMethod], in the given order. */
    fun expensesOfMethod(
        transactions: List<Transaction>,
        methodId: Long?,
        accountId: Long?,
        range: DateRange,
        directAccountIds: Set<Long>,
    ): List<Transaction> {
        val wanted: Pair<Long?, Long?> = methodId to (if (methodId == null) accountId else null)
        return transactions.filter {
            it.type == TransactionType.EXPENSE && it.occurredAt in range && methodKey(it, directAccountIds) == wanted
        }
    }

    private fun methodKey(t: Transaction, directAccountIds: Set<Long>): Pair<Long?, Long?> =
        if (t.paymentMethodId != null) {
            t.paymentMethodId to null
        } else {
            null to t.accountId.takeIf { it in directAccountIds }
        }

    /** Expenses and refunds of a purpose; [range] null = all dates. */
    fun expensesOfPurpose(transactions: List<Transaction>, purposeId: Long, range: DateRange?): List<Transaction> =
        transactions.filter {
            it.type == TransactionType.EXPENSE && it.purposeId == purposeId && (range == null || it.occurredAt in range)
        }

    /** First and last expense date of a purpose. Refunds count only when there is nothing else. */
    fun purposeDates(transactions: List<Transaction>, purposeId: Long): ClosedRange<LocalDate>? {
        val all = expensesOfPurpose(transactions, purposeId, null)
        val dates = all.filterNot { it.isRefund }.ifEmpty { all }.map { it.occurredAt.toLocalDate() }
        val first = dates.minOrNull() ?: return null
        val last = dates.maxOrNull() ?: return null
        return first..last
    }

    /**
     * Signed net per category in [range], largest first. Unlike [spendingByCategory], categories at zero or below
     * are kept, so the lines add up to [PeriodSummary.netExpense].
     */
    fun netByCategory(
        transactions: List<Transaction>,
        range: DateRange,
        rollUp: (Long?) -> Long? = { it },
    ): List<CategorySpend> {
        val map = LinkedHashMap<Long?, Long>()
        for (t in transactions) {
            if (t.type != TransactionType.EXPENSE || t.occurredAt !in range) continue
            for (part in categoryParts(t)) {
                val key = rollUp(part.categoryId)
                map[key] = (map[key] ?: 0L) + if (t.isRefund) -part.amount else part.amount
            }
        }
        return map.map { CategorySpend(it.key, it.value) }.sortedByDescending { it.amount }
    }

    /**
     * Budget usage for [budget] in its month. Spending = net expense (refunds subtract),
     * restricted to [BudgetLimit.categoryId] when set (only the matching lines of an expense with
     * item lines count). Never negative.
     */
    fun budgetUsage(
        budget: BudgetLimit,
        transactions: List<Transaction>,
        /** Maps a group to its main group, so a main-group budget includes its groups' spending. */
        rollUp: (Long?) -> Long? = { it },
    ): BudgetUsage {
        val range = DateRange.month(budget.month)
        var spent = 0L
        for (t in transactions) {
            if (t.type != TransactionType.EXPENSE || t.occurredAt !in range) continue
            for (part in categoryParts(t)) {
                if (budget.categoryId != null && part.categoryId != budget.categoryId && rollUp(part.categoryId) != budget.categoryId) continue
                spent += if (t.isRefund) -part.amount else part.amount
            }
        }
        return BudgetUsage(budget.limit, spent.coerceAtLeast(0))
    }

    /** Effect on overall net worth: income +, expense −, refund +, transfer 0. */
    fun netWorthEffect(t: Transaction): Long = when (t.type) {
        TransactionType.INCOME -> t.amount
        TransactionType.EXPENSE -> if (t.isRefund) t.amount else -t.amount
        TransactionType.TRANSFER -> 0
    }

    /**
     * Investment gain (positive) or loss (negative): the latest recorded current value minus the
     * money put in, where [contributions] is the account's ledger balance (opening balance plus
     * transfers in minus transfers out). Both are bounded by Money.MAX_AMOUNT, so this cannot overflow.
     */
    fun investmentGain(currentValue: Long, contributions: Long): Long = currentValue - contributions
}

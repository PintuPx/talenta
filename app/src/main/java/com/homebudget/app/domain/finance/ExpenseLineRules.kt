package com.homebudget.app.domain.finance

/**
 * The rules for an expense's item lines that need no database, in one place, so saving
 * (`TransactionRepository`), the Admin's approval of a member's change and backup restore check exactly
 * the same thing. Group checks (exists, is an expense group, active) need the database and stay with
 * each caller. Pure Kotlin.
 */
object ExpenseLineRules {
    const val MAX_LINES = 200

    /** Matches a bill line's description limit. */
    const val MAX_ITEM = 80

    /** What the rules need of one line. */
    data class Line(val item: String, val amount: Long, val quantityMilli: Long?, val unit: String?)

    /**
     * The first problem with [lines] on a transaction, or null. Only called when there are lines.
     * An expense from a bill never has lines: its items belong to the bill.
     */
    fun problem(
        isExpense: Boolean,
        isRefund: Boolean,
        isRepeating: Boolean,
        hasOwnGroup: Boolean,
        fromBill: Boolean,
        amount: Long,
        lines: List<Line>,
    ): String? {
        if (lines.isEmpty()) return null
        if (!isExpense) return "Only an expense can have items"
        if (isRefund) return "A refund can't have items"
        if (isRepeating) return "A repeating entry can't have items"
        if (fromBill) return "An expense from a bill can't have items"
        if (hasOwnGroup) return "An expense with items has no group of its own"
        if (lines.size > MAX_LINES) return "Too many items"
        var sum = 0L
        for (line in lines) {
            if (line.amount <= 0) return "Each item must have an amount"
            // Each line is at most the amount and there are at most MAX_LINES, so the sum stays far from overflow.
            if (line.amount > amount) return "The items don't add up to the amount"
            sum += line.amount
            if (line.item.trim().length > MAX_ITEM) return "An item name is too long"
            LineQuantity.problem(line.quantityMilli, line.unit?.trim()?.ifEmpty { null })?.let { return it }
        }
        if (sum != amount) return "The items don't add up to the amount"
        return null
    }
}

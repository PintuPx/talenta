package com.homebudget.app.domain.finance

import java.time.LocalDate

// CardPaymentType { STATEMENT_DUE, FULL_OUTSTANDING } is declared by B7 with its stored column (B9 Q9).

enum class StatementUnavailable { NO_BILLING_CYCLE, BEFORE_BALANCE_DATE }

/** Spending from [from] to [to], both included. Use grossExpense, refunds and netExpense; ignore income. */
data class CardCycleSpending(val from: LocalDate, val to: LocalDate, val totals: PeriodSummary)

/** What a card's last closed statement was and what is left to pay on it; derived, never stored. */
sealed interface CardStatementFigures {
    /** cardOwed of the card's ledger balance over all dates. */
    val outstanding: Long

    data class Available(
        val statementDate: LocalDate,
        val dueDate: LocalDate,
        val statementAmount: Long,
        val paymentsAfter: Long,
        val leftToPay: Long,
        override val outstanding: Long,
        /** Null when the previous statement is before the card's balance date. */
        val spending: CardCycleSpending?,
    ) : CardStatementFigures {
        val nothingDue: Boolean get() = statementAmount == 0L
        /** Refunds or credits cover what payments left of the statement: nothing is owed on the card. */
        val covered: Boolean get() = leftToPay > 0L && outstanding <= 0L
        val paid: Boolean get() = statementAmount > 0L && leftToPay == 0L
    }

    data class Unavailable(val reason: StatementUnavailable, override val outstanding: Long) : CardStatementFigures
}

package com.homebudget.app.data.repository

import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import java.time.LocalDateTime

/** Types a card can be paid from, and that can be a card's default payment account (D2.5, D2.8). */
val PAYMENT_SOURCE_TYPES: Set<AccountType> =
    setOf(AccountType.CASH, AccountType.SAVINGS, AccountType.CURRENT, AccountType.OTHER)

/**
 * A repeating income or expense that uses an account, listed by the "Move repeating entries?" dialog (M031-04)
 * when the account is changed to Investment. One entry per rule, even when several of its versions use the account.
 * [label] is the rule's payee, else its note, else its category name (of its latest version).
 * [type], [frequency], [interval] and [startAt] come from the rule's latest version ("monthly, 1st"); with G1 that
 * version's [startAt] is the due date-time of its anchor cycle, so its day of month is the rule's due day.
 * [deleted]: the rule was deleted but still has kept cycles that can be raised; the dialog adds "(deleted)" (Q-A1).
 */
data class RuleUse(
    val ruleId: Long,
    val label: String,
    val type: TransactionType,
    val frequency: Frequency,
    val interval: Int,
    val startAt: LocalDateTime,
    val deleted: Boolean = false,
)

/** A type change to Investment refused because repeating incomes or expenses use the account; [rules] lists them. */
class RulesUseAccountException(val rules: List<RuleUse>) :
    IntegrityException("Repeating incomes or expenses use this account. Move them to another account first.")

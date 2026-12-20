package com.homebudget.app.ui.common.help

import com.homebudget.app.domain.help.HelpCategory

/**
 * Stable help IDs (an ID never changes when a label changes) and the one category of each. Pure data, no
 * Android types. The texts are string resources named by [titleResourceName] and [textResourceName]; the
 * mapping to resource ids is in [HelpTopics]. An unknown ID resolves to null: no sheet, no crash.
 */
object HelpIds {
    const val EXPENSE_REFUND = "expense.refund"
    const val PAYMENT_FULL_OUTSTANDING = "payment.full_outstanding"
    const val ACCOUNTS_INCLUDE_IN_TOTAL = "accounts.include_in_total"
    const val CARD_BALANCE_DATE = "card.balance_date"
    const val CARD_STATEMENT_DAY = "card.statement_day"
    const val CARD_DUE_AFTER = "card.due_after"
    const val REPEATING_AMOUNT_MODE = "repeating.amount_mode"
    const val REPEATING_BILL_DATE = "repeating.bill_date"
    const val REPEATING_WHEN_DUE = "repeating.when_due"
    const val CALENDAR_STATUS = "calendar.status"
    const val SETTINGS_PRIVATE_MODE = "settings.private_mode"
    const val ACCOUNTS_CREDIT_CARD = "accounts.credit_card"
    const val ACCOUNTS_RECORD_PAYMENT = "accounts.record_payment"
    const val TRANSACTIONS_MOVE_PRIVATE_SHARED = "transactions.move_private_shared"
    const val REPEATING_ASK_OR_AUTO = "repeating.ask_or_auto"
    const val REPEATING_CALENDAR = "repeating.calendar"
    const val SETTINGS_BACKUP_AND_DATA = "settings.backup_and_data"
    const val SETTINGS_CORE_HELP = "settings.core_help"

    /** Id to category. The order the Help list shows the topics in is the menu tree in `domain/help/HelpMenu.kt`. */
    val categories: Map<String, HelpCategory> = linkedMapOf(
        REPEATING_WHEN_DUE to HelpCategory.PROCESSES,
        REPEATING_AMOUNT_MODE to HelpCategory.FIELDS,
        REPEATING_BILL_DATE to HelpCategory.FIELDS,
        CARD_BALANCE_DATE to HelpCategory.FIELDS,
        CARD_STATEMENT_DAY to HelpCategory.FIELDS,
        CARD_DUE_AFTER to HelpCategory.FIELDS,
        ACCOUNTS_INCLUDE_IN_TOTAL to HelpCategory.FIELDS,
        PAYMENT_FULL_OUTSTANDING to HelpCategory.FINANCIAL_CONCEPTS,
        SETTINGS_PRIVATE_MODE to HelpCategory.PRIVACY,
        CALENDAR_STATUS to HelpCategory.STATUSES,
        EXPENSE_REFUND to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_CREDIT_CARD to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_RECORD_PAYMENT to HelpCategory.FINANCIAL_CONCEPTS,
        TRANSACTIONS_MOVE_PRIVATE_SHARED to HelpCategory.PRIVACY,
        REPEATING_ASK_OR_AUTO to HelpCategory.PROCESSES,
        REPEATING_CALENDAR to HelpCategory.PROCESSES,
        SETTINGS_BACKUP_AND_DATA to HelpCategory.PROCESSES,
        SETTINGS_CORE_HELP to HelpCategory.FIELDS,
    )

    val all: List<String> get() = categories.keys.toList()

    /** The category of [id], or null for an unknown ID. */
    fun categoryOf(id: String): HelpCategory? = categories[id]

    fun titleResourceName(id: String): String = "help_${id.replace('.', '_')}_title"

    fun textResourceName(id: String): String = "help_${id.replace('.', '_')}_text"
}

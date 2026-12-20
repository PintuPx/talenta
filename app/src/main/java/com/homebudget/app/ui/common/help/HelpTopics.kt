package com.homebudget.app.ui.common.help

import androidx.annotation.StringRes
import com.homebudget.app.R
import com.homebudget.app.domain.help.HelpCategory

/** A help topic as the UI needs it: its ID, category and the two string resources. */
data class HelpTopic(
    val id: String,
    val category: HelpCategory,
    @StringRes val title: Int,
    @StringRes val text: Int,
)

/** UI-side mapping of each help ID to its string resources. Keys must equal [HelpIds.all] (tested). */
object HelpTopics {
    private val resources: Map<String, Pair<Int, Int>> = mapOf(
        HelpIds.REPEATING_WHEN_DUE to (R.string.help_repeating_when_due_title to R.string.help_repeating_when_due_text),
        HelpIds.REPEATING_AMOUNT_MODE to (R.string.help_repeating_amount_mode_title to R.string.help_repeating_amount_mode_text),
        HelpIds.REPEATING_BILL_DATE to (R.string.help_repeating_bill_date_title to R.string.help_repeating_bill_date_text),
        HelpIds.CARD_BALANCE_DATE to (R.string.help_card_balance_date_title to R.string.help_card_balance_date_text),
        HelpIds.CARD_STATEMENT_DAY to (R.string.help_card_statement_day_title to R.string.help_card_statement_day_text),
        HelpIds.CARD_DUE_AFTER to (R.string.help_card_due_after_title to R.string.help_card_due_after_text),
        HelpIds.ACCOUNTS_INCLUDE_IN_TOTAL to (R.string.help_accounts_include_in_total_title to R.string.help_accounts_include_in_total_text),
        HelpIds.PAYMENT_FULL_OUTSTANDING to (R.string.help_payment_full_outstanding_title to R.string.help_payment_full_outstanding_text),
        HelpIds.SETTINGS_PRIVATE_MODE to (R.string.help_settings_private_mode_title to R.string.help_settings_private_mode_text),
        HelpIds.CALENDAR_STATUS to (R.string.help_calendar_status_title to R.string.help_calendar_status_text),
        HelpIds.EXPENSE_REFUND to (R.string.help_expense_refund_title to R.string.help_expense_refund_text),
        HelpIds.ACCOUNTS_CREDIT_CARD to (R.string.help_accounts_credit_card_title to R.string.help_accounts_credit_card_text),
        HelpIds.ACCOUNTS_RECORD_PAYMENT to (R.string.help_accounts_record_payment_title to R.string.help_accounts_record_payment_text),
        HelpIds.TRANSACTIONS_MOVE_PRIVATE_SHARED to (R.string.help_transactions_move_private_shared_title to R.string.help_transactions_move_private_shared_text),
        HelpIds.REPEATING_ASK_OR_AUTO to (R.string.help_repeating_ask_or_auto_title to R.string.help_repeating_ask_or_auto_text),
        HelpIds.REPEATING_CALENDAR to (R.string.help_repeating_calendar_title to R.string.help_repeating_calendar_text),
        HelpIds.SETTINGS_BACKUP_AND_DATA to (R.string.help_settings_backup_and_data_title to R.string.help_settings_backup_and_data_text),
        HelpIds.SETTINGS_CORE_HELP to (R.string.help_settings_core_help_title to R.string.help_settings_core_help_text),
    )

    /** IDs that have string resources here. */
    val ids: Set<String> get() = resources.keys

    /** The topic for [id], or null when the ID is unknown. */
    fun find(id: String): HelpTopic? {
        val category = HelpIds.categoryOf(id) ?: return null
        val (title, text) = resources[id] ?: return null
        return HelpTopic(id, category, title, text)
    }

    /** Every topic (the Help list order is the menu tree, `HelpMenu`). */
    fun all(): List<HelpTopic> = HelpIds.all.mapNotNull(::find)
}

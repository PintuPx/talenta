package com.homebudget.app.ui.common.help

import androidx.annotation.StringRes
import com.homebudget.app.core.ui.R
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
        HelpIds.REPEATING_REMIND_ME to (R.string.help_repeating_remind_me_title to R.string.help_repeating_remind_me_text),
        HelpIds.REPEATING_SNOOZE to (R.string.help_repeating_snooze_title to R.string.help_repeating_snooze_text),
        HelpIds.REPEATING_NOTIFICATIONS_OFF to (R.string.help_repeating_notifications_off_title to R.string.help_repeating_notifications_off_text),
        HelpIds.CARD_BALANCE_DATE to (R.string.help_card_balance_date_title to R.string.help_card_balance_date_text),
        HelpIds.CARD_STATEMENT_DAY to (R.string.help_card_statement_day_title to R.string.help_card_statement_day_text),
        HelpIds.CARD_DUE_AFTER to (R.string.help_card_due_after_title to R.string.help_card_due_after_text),
        HelpIds.ACCOUNTS_INCLUDE_IN_TOTAL to (R.string.help_accounts_include_in_total_title to R.string.help_accounts_include_in_total_text),
        HelpIds.CARD_STATEMENT_AMOUNT to (R.string.help_card_statement_amount_title to R.string.help_card_statement_amount_text),
        HelpIds.CARD_PAID_SO_FAR to (R.string.help_card_paid_so_far_title to R.string.help_card_paid_so_far_text),
        HelpIds.CARD_LEFT_TO_PAY to (R.string.help_card_left_to_pay_title to R.string.help_card_left_to_pay_text),
        HelpIds.CARD_CYCLE_SPENDING to (R.string.help_card_cycle_spending_title to R.string.help_card_cycle_spending_text),
        HelpIds.PAYMENT_PAYMENT_TYPE to (R.string.help_payment_payment_type_title to R.string.help_payment_payment_type_text),
        HelpIds.SETTINGS_PRIVATE_MODE to (R.string.help_settings_private_mode_title to R.string.help_settings_private_mode_text),
        HelpIds.CALENDAR_STATUS to (R.string.help_calendar_status_title to R.string.help_calendar_status_text),
        HelpIds.EXPENSE_REFUND to (R.string.help_expense_refund_title to R.string.help_expense_refund_text),
        HelpIds.ACCOUNTS_CREDIT_CARD to (R.string.help_accounts_credit_card_title to R.string.help_accounts_credit_card_text),
        HelpIds.ACCOUNTS_RECORD_PAYMENT to (R.string.help_accounts_record_payment_title to R.string.help_accounts_record_payment_text),
        HelpIds.ACCOUNTS_GIFT_RELOADABLE to (R.string.help_accounts_gift_reloadable_title to R.string.help_accounts_gift_reloadable_text),
        HelpIds.ACCOUNTS_RELOAD to (R.string.help_accounts_reload_title to R.string.help_accounts_reload_text),
        HelpIds.ACCOUNTS_VOUCHERS to (R.string.help_accounts_vouchers_title to R.string.help_accounts_vouchers_text),
        HelpIds.ACCOUNTS_REWARD_POINTS to (R.string.help_accounts_reward_points_title to R.string.help_accounts_reward_points_text),
        HelpIds.TRANSACTIONS_MOVE_PRIVATE_SHARED to (R.string.help_transactions_move_private_shared_title to R.string.help_transactions_move_private_shared_text),
        HelpIds.TRANSACTIONS_EDIT_APPROVED_BILL to (R.string.help_transactions_edit_approved_bill_title to R.string.help_transactions_edit_approved_bill_text),
        HelpIds.REPEATING_ASK_OR_AUTO to (R.string.help_repeating_ask_or_auto_title to R.string.help_repeating_ask_or_auto_text),
        HelpIds.REPEATING_CALENDAR to (R.string.help_repeating_calendar_title to R.string.help_repeating_calendar_text),
        HelpIds.SETTINGS_BACKUP_AND_DATA to (R.string.help_settings_backup_and_data_title to R.string.help_settings_backup_and_data_text),
        HelpIds.SETTINGS_CORE_HELP to (R.string.help_settings_core_help_title to R.string.help_settings_core_help_text),
        HelpIds.PAYMENT_METHODS_ABOUT to (R.string.help_payment_methods_about_title to R.string.help_payment_methods_about_text),
        HelpIds.PAYMENT_METHODS_CREATE to (R.string.help_payment_methods_create_title to R.string.help_payment_methods_create_text),
        HelpIds.PAYMENT_METHODS_LINK_ACCOUNTS to (R.string.help_payment_methods_link_accounts_title to R.string.help_payment_methods_link_accounts_text),
        HelpIds.PAYMENT_METHODS_DEFAULT_ACCOUNT to (R.string.help_payment_methods_default_account_title to R.string.help_payment_methods_default_account_text),
        HelpIds.PAYMENT_METHODS_EDIT_DEACTIVATE to (R.string.help_payment_methods_edit_deactivate_title to R.string.help_payment_methods_edit_deactivate_text),
        HelpIds.PAYMENT_METHODS_NO_BALANCE to (R.string.help_payment_methods_no_balance_title to R.string.help_payment_methods_no_balance_text),
        HelpIds.EXPENSE_PAY_WITH_UPI to (R.string.help_expense_pay_with_upi_title to R.string.help_expense_pay_with_upi_text),
        HelpIds.EXPENSE_PAY_WITH_AMAZON_PAY to (R.string.help_expense_pay_with_amazon_pay_title to R.string.help_expense_pay_with_amazon_pay_text),
        HelpIds.EXPENSE_WRONG_DEFAULT_ACCOUNT to (R.string.help_expense_wrong_default_account_title to R.string.help_expense_wrong_default_account_text),
        HelpIds.EXPENSE_METHOD_UNAVAILABLE to (R.string.help_expense_method_unavailable_title to R.string.help_expense_method_unavailable_text),
        HelpIds.EXPENSE_PURPOSE to (R.string.help_expense_purpose_title to R.string.help_expense_purpose_text),
        HelpIds.REPORTS_PAYMENT_METHODS to (R.string.help_reports_payment_methods_title to R.string.help_reports_payment_methods_text),
        HelpIds.REPORTS_PAYMENT_METHOD_MISSING to (R.string.help_reports_payment_method_missing_title to R.string.help_reports_payment_method_missing_text),
        HelpIds.REPORTS_PURPOSE_PAGE to (R.string.help_reports_purpose_page_title to R.string.help_reports_purpose_page_text),
        HelpIds.SHOPPING_PRIORITY to (R.string.help_shopping_priority_title to R.string.help_shopping_priority_text),
        HelpIds.SHOPPING_BUY_BY to (R.string.help_shopping_buy_by_title to R.string.help_shopping_buy_by_text),
        HelpIds.STOCK_RECORDED_AND_ESTIMATED to (R.string.help_stock_recorded_and_estimated_title to R.string.help_stock_recorded_and_estimated_text),
        HelpIds.STOCK_CHECK_QUANTITY to (R.string.help_stock_check_quantity_title to R.string.help_stock_check_quantity_text),
        HelpIds.STOCK_FORECAST_LIMITS to (R.string.help_stock_forecast_limits_title to R.string.help_stock_forecast_limits_text),
        HelpIds.STOCK_NOT_IN_STOCK to (R.string.help_stock_not_in_stock_title to R.string.help_stock_not_in_stock_text),
        HelpIds.EXPENSE_RECORD to (R.string.help_expense_record_title to R.string.help_expense_record_text),
        HelpIds.EXPENSE_EDIT to (R.string.help_expense_edit_title to R.string.help_expense_edit_text),
        HelpIds.EXPENSE_CHECK to (R.string.help_expense_check_title to R.string.help_expense_check_text),
        HelpIds.EXPENSE_RECORD_REFUND to (R.string.help_expense_record_refund_title to R.string.help_expense_record_refund_text),
        HelpIds.TRANSACTIONS_RECORD_TRANSFER to (R.string.help_transactions_record_transfer_title to R.string.help_transactions_record_transfer_text),
        HelpIds.TRANSACTIONS_WHICH_TYPE to (R.string.help_transactions_which_type_title to R.string.help_transactions_which_type_text),
        HelpIds.ACCOUNTS_SET_UP to (R.string.help_accounts_set_up_title to R.string.help_accounts_set_up_text),
        HelpIds.ACCOUNTS_CREATE to (R.string.help_accounts_create_title to R.string.help_accounts_create_text),
        HelpIds.ACCOUNTS_EDIT to (R.string.help_accounts_edit_title to R.string.help_accounts_edit_text),
        HelpIds.ACCOUNTS_BALANCE to (R.string.help_accounts_balance_title to R.string.help_accounts_balance_text),
        HelpIds.ACCOUNTS_PAY_CARD to (R.string.help_accounts_pay_card_title to R.string.help_accounts_pay_card_text),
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

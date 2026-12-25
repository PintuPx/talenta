package com.homebudget.app.ui.common.help

import com.homebudget.app.domain.help.HelpCategory

/**
 * Stable help IDs (an ID never changes when a label changes) and the one category of each. Pure data, no
 * Android types. The texts are string resources named by [titleResourceName] and [textResourceName]; the
 * mapping to resource ids is in [HelpTopics]. An unknown ID resolves to null: no sheet, no crash.
 */
object HelpIds {
    const val EXPENSE_REFUND = "expense.refund"
    const val CARD_STATEMENT_AMOUNT = "card.statement_amount"
    const val CARD_PAID_SO_FAR = "card.paid_so_far"
    const val CARD_LEFT_TO_PAY = "card.left_to_pay"
    const val CARD_CYCLE_SPENDING = "card.cycle_spending"
    const val PAYMENT_PAYMENT_TYPE = "payment.payment_type"
    const val ACCOUNTS_INCLUDE_IN_TOTAL = "accounts.include_in_total"
    const val CARD_BALANCE_DATE = "card.balance_date"
    const val CARD_STATEMENT_DAY = "card.statement_day"
    const val CARD_DUE_AFTER = "card.due_after"
    const val REPEATING_AMOUNT_MODE = "repeating.amount_mode"
    const val REPEATING_BILL_DATE = "repeating.bill_date"
    const val REPEATING_WHEN_DUE = "repeating.when_due"
    const val REPEATING_REMIND_ME = "repeating.remind_me"
    const val REPEATING_SNOOZE = "repeating.snooze"
    const val REPEATING_NOTIFICATIONS_OFF = "repeating.notifications_off"
    const val CALENDAR_STATUS = "calendar.status"
    const val SETTINGS_PRIVATE_MODE = "settings.private_mode"
    const val ACCOUNTS_CREDIT_CARD = "accounts.credit_card"
    const val ACCOUNTS_RECORD_PAYMENT = "accounts.record_payment"
    const val ACCOUNTS_GIFT_RELOADABLE = "accounts.gift_reloadable"
    const val ACCOUNTS_RELOAD = "accounts.reload"
    const val ACCOUNTS_VOUCHERS = "accounts.vouchers"
    const val ACCOUNTS_REWARD_POINTS = "accounts.reward_points"
    const val TRANSACTIONS_MOVE_PRIVATE_SHARED = "transactions.move_private_shared"
    const val TRANSACTIONS_EDIT_APPROVED_BILL = "transactions.edit_approved_bill"
    const val REPEATING_ASK_OR_AUTO = "repeating.ask_or_auto"
    const val REPEATING_CALENDAR = "repeating.calendar"
    const val SETTINGS_BACKUP_AND_DATA = "settings.backup_and_data"
    const val SETTINGS_CORE_HELP = "settings.core_help"
    const val PAYMENT_METHODS_ABOUT = "payment_methods.about"
    const val PAYMENT_METHODS_CREATE = "payment_methods.create"
    const val PAYMENT_METHODS_LINK_ACCOUNTS = "payment_methods.link_accounts"
    const val PAYMENT_METHODS_DEFAULT_ACCOUNT = "payment_methods.default_account"
    const val PAYMENT_METHODS_EDIT_DEACTIVATE = "payment_methods.edit_deactivate"
    const val PAYMENT_METHODS_NO_BALANCE = "payment_methods.no_balance"
    const val EXPENSE_PAY_WITH_UPI = "expense.pay_with_upi"
    const val EXPENSE_PAY_WITH_AMAZON_PAY = "expense.pay_with_amazon_pay"
    const val EXPENSE_WRONG_DEFAULT_ACCOUNT = "expense.wrong_default_account"
    const val EXPENSE_METHOD_UNAVAILABLE = "expense.method_unavailable"
    const val EXPENSE_PURPOSE = "expense.purpose"
    const val REPORTS_PAYMENT_METHODS = "reports.payment_methods"
    const val REPORTS_PAYMENT_METHOD_MISSING = "reports.payment_method_missing"
    const val REPORTS_PURPOSE_PAGE = "reports.purpose_page"
    const val SHOPPING_PRIORITY = "shopping.priority"
    const val SHOPPING_BUY_BY = "shopping.buy_by"
    const val STOCK_RECORDED_AND_ESTIMATED = "stock.recorded_and_estimated"
    const val STOCK_CHECK_QUANTITY = "stock.check_quantity"
    const val STOCK_FORECAST_LIMITS = "stock.forecast_limits"
    const val STOCK_NOT_IN_STOCK = "stock.not_in_stock"
    const val EXPENSE_RECORD = "expense.record"
    const val EXPENSE_EDIT = "expense.edit"
    const val EXPENSE_CHECK = "expense.check"
    const val EXPENSE_RECORD_REFUND = "expense.record_refund"
    const val TRANSACTIONS_RECORD_TRANSFER = "transactions.record_transfer"
    const val TRANSACTIONS_WHICH_TYPE = "transactions.which_type"
    const val ACCOUNTS_SET_UP = "accounts.set_up"
    const val ACCOUNTS_CREATE = "accounts.create"
    const val ACCOUNTS_EDIT = "accounts.edit"
    const val ACCOUNTS_BALANCE = "accounts.balance"
    const val ACCOUNTS_PAY_CARD = "accounts.pay_card"

    /** Id to category. The order the Help list shows the topics in is the menu tree in `domain/help/HelpMenu.kt`. */
    val categories: Map<String, HelpCategory> = linkedMapOf(
        REPEATING_WHEN_DUE to HelpCategory.PROCESSES,
        REPEATING_AMOUNT_MODE to HelpCategory.FIELDS,
        REPEATING_BILL_DATE to HelpCategory.FIELDS,
        REPEATING_REMIND_ME to HelpCategory.FIELDS,
        REPEATING_SNOOZE to HelpCategory.PROCESSES,
        REPEATING_NOTIFICATIONS_OFF to HelpCategory.PRIVACY,
        CARD_BALANCE_DATE to HelpCategory.FIELDS,
        CARD_STATEMENT_DAY to HelpCategory.FIELDS,
        CARD_DUE_AFTER to HelpCategory.FIELDS,
        ACCOUNTS_INCLUDE_IN_TOTAL to HelpCategory.FIELDS,
        CARD_STATEMENT_AMOUNT to HelpCategory.FINANCIAL_CONCEPTS,
        CARD_PAID_SO_FAR to HelpCategory.FINANCIAL_CONCEPTS,
        CARD_LEFT_TO_PAY to HelpCategory.FINANCIAL_CONCEPTS,
        CARD_CYCLE_SPENDING to HelpCategory.FINANCIAL_CONCEPTS,
        PAYMENT_PAYMENT_TYPE to HelpCategory.FINANCIAL_CONCEPTS,
        SETTINGS_PRIVATE_MODE to HelpCategory.PRIVACY,
        CALENDAR_STATUS to HelpCategory.STATUSES,
        EXPENSE_REFUND to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_CREDIT_CARD to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_RECORD_PAYMENT to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_GIFT_RELOADABLE to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_RELOAD to HelpCategory.PROCESSES,
        ACCOUNTS_VOUCHERS to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_REWARD_POINTS to HelpCategory.FINANCIAL_CONCEPTS,
        TRANSACTIONS_MOVE_PRIVATE_SHARED to HelpCategory.PRIVACY,
        TRANSACTIONS_EDIT_APPROVED_BILL to HelpCategory.PROCESSES,
        REPEATING_ASK_OR_AUTO to HelpCategory.PROCESSES,
        REPEATING_CALENDAR to HelpCategory.PROCESSES,
        SETTINGS_BACKUP_AND_DATA to HelpCategory.PROCESSES,
        SETTINGS_CORE_HELP to HelpCategory.FIELDS,
        PAYMENT_METHODS_ABOUT to HelpCategory.FINANCIAL_CONCEPTS,
        PAYMENT_METHODS_CREATE to HelpCategory.PROCESSES,
        PAYMENT_METHODS_LINK_ACCOUNTS to HelpCategory.PROCESSES,
        PAYMENT_METHODS_DEFAULT_ACCOUNT to HelpCategory.FIELDS,
        PAYMENT_METHODS_EDIT_DEACTIVATE to HelpCategory.PROCESSES,
        PAYMENT_METHODS_NO_BALANCE to HelpCategory.FINANCIAL_CONCEPTS,
        EXPENSE_PAY_WITH_UPI to HelpCategory.PROCESSES,
        EXPENSE_PAY_WITH_AMAZON_PAY to HelpCategory.PROCESSES,
        EXPENSE_WRONG_DEFAULT_ACCOUNT to HelpCategory.PROCESSES,
        EXPENSE_METHOD_UNAVAILABLE to HelpCategory.PROCESSES,
        EXPENSE_PURPOSE to HelpCategory.FIELDS,
        REPORTS_PAYMENT_METHODS to HelpCategory.PROCESSES,
        REPORTS_PAYMENT_METHOD_MISSING to HelpCategory.PROCESSES,
        REPORTS_PURPOSE_PAGE to HelpCategory.PROCESSES,
        SHOPPING_PRIORITY to HelpCategory.FIELDS,
        SHOPPING_BUY_BY to HelpCategory.FIELDS,
        STOCK_RECORDED_AND_ESTIMATED to HelpCategory.STATUSES,
        STOCK_CHECK_QUANTITY to HelpCategory.STATUSES,
        STOCK_FORECAST_LIMITS to HelpCategory.PROCESSES,
        STOCK_NOT_IN_STOCK to HelpCategory.STATUSES,
        EXPENSE_RECORD to HelpCategory.PROCESSES,
        EXPENSE_EDIT to HelpCategory.PROCESSES,
        EXPENSE_CHECK to HelpCategory.PROCESSES,
        EXPENSE_RECORD_REFUND to HelpCategory.PROCESSES,
        TRANSACTIONS_RECORD_TRANSFER to HelpCategory.PROCESSES,
        TRANSACTIONS_WHICH_TYPE to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_SET_UP to HelpCategory.PROCESSES,
        ACCOUNTS_CREATE to HelpCategory.PROCESSES,
        ACCOUNTS_EDIT to HelpCategory.PROCESSES,
        ACCOUNTS_BALANCE to HelpCategory.FINANCIAL_CONCEPTS,
        ACCOUNTS_PAY_CARD to HelpCategory.PROCESSES,
    )

    val all: List<String> get() = categories.keys.toList()

    /** The category of [id], or null for an unknown ID. */
    fun categoryOf(id: String): HelpCategory? = categories[id]

    fun titleResourceName(id: String): String = "help_${id.replace('.', '_')}_title"

    fun textResourceName(id: String): String = "help_${id.replace('.', '_')}_text"
}

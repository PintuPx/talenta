package com.homebudget.app.ui.navigation

import com.homebudget.app.domain.model.TransactionType
import kotlinx.serialization.Serializable

// Type-safe routes. 0 is used as "none" for optional ids.
@Serializable object HomeRoute
@Serializable data class TransactionsRoute(val accountId: Long = 0)
@Serializable object AccountsRoute
/** The Household tab: Shopping list and, while Household stock is on, Stock. */
@Serializable object HouseholdRoute
@Serializable object SettingsRoute
/** [createName] and [createKind] open the editor for a new category with that name, used by the category panel's Create row. */
@Serializable data class CategoriesRoute(val createName: String? = null, val createKind: String? = null)

/** Saved-state key the Categories screen uses to hand a just-created category id back to the previous screen. */
const val CREATED_CATEGORY_KEY = "createdCategoryId"
/** Saved-state key Add stock item uses to hand the item of a line back to the expense form or bill review. */
const val ADDED_STOCK_ITEM_KEY = "addedStockItemUid"
/** Set on the screen below the bill review when the review closes, so a bill expense reloads from the database. */
const val BILL_CHANGED_KEY = "billChanged"
@Serializable object PrivacyRoute
/** The Backup and data page under Settings (M050-27); its rows come with the Settings regroup (A9.4). */
@Serializable object BackupAndDataRoute
@Serializable object BugReportsRoute
@Serializable data class BugReportEditRoute(val id: String = "")
@Serializable object ReportsRoute
@Serializable object BudgetsRoute
@Serializable object RecurringRoute
@Serializable object AdminHistoryRoute
@Serializable object AdminReviewRoute
@Serializable object MonthCloseRoute
@Serializable object ModeSettingsRoute
@Serializable object FamilySetupRoute
@Serializable object FamilyRecoveryRoute
@Serializable object FamilyHandOverRoute
@Serializable object ExpenseFamilyRoute
@Serializable data class EntryHistoryRoute(val entityType: String, val entityUid: String)

/** Bill list. [startWithAdd] opens the "Add a bill" options immediately (dashboard "Scan bill"). */
@Serializable data class BillsRoute(val startWithAdd: Boolean = false)

/** Review / edit one bill. */
@Serializable data class BillRoute(val id: Long)

/**
 * Add/edit transaction. [id] > 0 edits; [duplicateOf] > 0 prefills a new transaction from another one.
 * [type] is the initial type for a new transaction.
 */
@Serializable data class EditTransactionRoute(
    val id: Long = 0,
    val type: String = TransactionType.EXPENSE.name,
    val duplicateOf: Long = 0,
    /** > 0 edits that repeating transaction (rule) instead of a transaction. */
    val recurringId: Long = 0,
    /** Opens a new transaction with "Every month" preselected. */
    val repeat: Boolean = false,
    /** > 0 opens a new transaction with the entry kept by "Entry discarded - Restore" (see DiscardedEntryStore). */
    val restoreToken: Long = 0,
    /** > 0 opens Record payment for that credit card (a transfer to it; 0.5.0 row 227). */
    val cardPaymentFor: Long = 0,
    /**
     * > 0 opens Raise transaction for cycle [raiseCycle] of that repeating transaction (row 236, M050-20): prefilled
     * from the cycle's version and the rule's active people, type locked, Repeat hidden, saved with
     * `RecurringRepository.saveForCycle`. A transfer to a credit card opens in Record payment mode with the rule's
     * source account (D2.7); the date is the due date when it is today or past and its month is open, else today (Q5, D3.11).
     */
    val raiseRuleId: Long = 0,
    /** The cycle to raise; read only when [raiseRuleId] > 0 (cycle 0 is a real cycle). */
    val raiseCycle: Int = 0,
    /**
     * "Repeat this reload" (B20): > 0 opens a new monthly entry that puts money on that reloadable card, a transfer into
     * it or, with [type] INCOME, income on it. The next three are what the Reload form held; 0 = none.
     */
    val reloadInto: Long = 0,
    val reloadFrom: Long = 0,
    val reloadCategory: Long = 0,
    val reloadAmount: Long = 0,
    /** Not empty: Create expense on the shopping list; one line per list item, by uid. */
    val listUids: List<String> = emptyList(),
)

@Serializable object ShoppingListRoute

/** Adds a shopping list item, or edits [uid]. */
@Serializable data class ShoppingItemRoute(val uid: String = "")

@Serializable object StockListRoute

/**
 * Adds a stock item. [fromLine]: "Add to stock" on an expense or bill line, which gets the item through [ADDED_STOCK_ITEM_KEY];
 * the line's name, unit and group are filled in.
 */
@Serializable data class AddStockItemRoute(
    val name: String = "",
    val unit: String = "",
    val categoryId: Long = 0,
    val fromLine: Boolean = false,
)

/** One stock item; [editUse] and [setStock] open that sheet once. */
@Serializable data class StockItemRoute(val uid: String, val editUse: Boolean = false, val setStock: Boolean = false)
@Serializable object StockSuggestionsRoute

/** [fromStock]: opened from the Stock list, which closes too when Household stock is turned off. */
@Serializable data class TrackStockRoute(val fromStock: Boolean = false)

/** Drill-in list of one Accounts group ([com.homebudget.app.ui.accounts.AccountGroup] name; M050-14). */
@Serializable data class AccountGroupRoute(val group: String)

/** What + on Accounts can add (B20). */
@Serializable data object AddNewRoute

/** Add ([id] 0) or edit a gift or reloadable card. [type] is an `AccountType` name, read only for a new card. */
@Serializable data class StoredCardEditRoute(val id: Long = 0, val type: String = "")

/** The Reload form of a reloadable card. */
@Serializable data class ReloadRoute(val cardId: Long)
@Serializable data object VouchersRoute
@Serializable data class VoucherRoute(val id: Long)
@Serializable data class VoucherEditRoute(val id: Long = 0)
@Serializable data class RewardProgramRoute(val id: Long)
@Serializable data class RewardProgramEditRoute(val id: Long = 0)

/** One account's page: balance, payment methods, transactions (B11). */
@Serializable data class AccountPageRoute(val accountId: Long)

/**
 * Credit card setup (row 226, M050-09). [id] > 0 edits that card; [handoff] is an
 * [com.homebudget.app.ui.accounts.AccountEditorHandoff] JSON carried from the account dialog ("" = none).
 */
@Serializable data class CardSetupRoute(val id: Long = 0, val handoff: String = "")

/** Expenses of one line of the payment method report. [methodId] and [accountId] 0 = Not set; [family] is the people filter of Reports. */
@Serializable data class PaymentMethodExpensesRoute(val methodId: Long, val accountId: Long = 0, val period: String, val month: String, val family: String = "none")
@Serializable data object PurposesRoute
@Serializable data class PurposeRoute(val id: Long)

package com.homebudget.app.domain.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * Domain models. These are plain Kotlin types with no Android or Room dependencies so that
 * financial rules can be unit-tested on the JVM. All monetary values are [Long] minor units
 * (see [com.homebudget.app.domain.money.Money]).
 */
enum class TransactionType { INCOME, EXPENSE, TRANSFER }

enum class AccountType { CASH, SAVINGS, CURRENT, CREDIT_CARD, INVESTMENT, OTHER, GIFT_CARD, RELOADABLE_CARD }

/** A gift card or reloadable card. It holds money, and only these types have an expiry date. */
val AccountType.isStoredValueCard: Boolean
    get() = this == AccountType.GIFT_CARD || this == AccountType.RELOADABLE_CARD

enum class CategoryKind { INCOME, EXPENSE }

data class Account(
    val id: Long = 0,
    val name: String,
    val type: AccountType,
    /** Balance on the day tracking started. Negative for money owed (e.g. credit-card debt). */
    val openingBalance: Long = 0,
    /** Whether this account contributes to the dashboard "total balance". */
    val includeInTotal: Boolean = true,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
    /** Credit card settings (v7); null for every other type. */
    val card: CardDetails? = null,
    /** v8: gift and reloadable cards only; null = no expiry date. */
    val expiresOn: LocalDate? = null,
)

/**
 * Settings of a credit card (v7). Every field is optional: cards created before v7 have none.
 * [defaultPaymentAccountId] is the account preselected in Record payment; it is stored by uid and
 * mapped to an id by the repository.
 */
data class CardDetails(
    /** Minor units, 1..Money.MAX_AMOUNT when set; never blocks a purchase. */
    val creditLimit: Long? = null,
    /** Day the opening debt was counted; an entry dated earlier shows a warning. */
    val balanceDate: java.time.LocalDate? = null,
    val cycle: BillingCycle? = null,
    val defaultPaymentAccountId: Long? = null,
)

/** Statement day 1..31 (the last day in shorter months) and payment due [paymentDueDays] 0..60 days after it. */
data class BillingCycle(val statementDay: Int, val paymentDueDays: Int)

/**
 * A category is either a top-level "main group" (e.g. Groceries, [parentId] == null) or a "group"
 * inside one (e.g. Vegetables, [parentId] == Groceries.id). Only two levels exist. A transaction
 * may use either; reports roll a group's spending up into its main group.
 */
data class Category(
    val id: Long = 0,
    val name: String,
    val kind: CategoryKind,
    val iconKey: String,
    val colorArgb: Long,
    val sortOrder: Int = 0,
    val active: Boolean = true,
    val parentId: Long? = null,
    /** v8: Track stock; null = follows the main group, or off for a main group. */
    val trackStock: Boolean? = null,
) {
    val isGroup: Boolean get() = parentId != null
}

/** id of the main group [categoryId] belongs to (itself if it is already a main group). */
fun Map<Long, Category>.mainGroupId(categoryId: Long?): Long? =
    categoryId?.let { this[it]?.parentId ?: it }

/** "Vegetables · Groceries" for a group, "Groceries" for a main group. */
fun Map<Long, Category>.pathLabel(categoryId: Long?): String? {
    val c = categoryId?.let { this[it] } ?: return null
    val parent = c.parentId?.let { this[it] } ?: return c.name
    return "${c.name} · ${parent.name}"
}

/**
 * One logical financial operation.
 *
 * - INCOME:   money enters [accountId]. Requires an INCOME category.
 * - EXPENSE:  money leaves [accountId]. Requires an EXPENSE category.
 *             If [isRefund] is true the money instead ENTERS [accountId] and reduces spending
 *             in the category (a purchase being reversed).
 * - TRANSFER: money moves from [accountId] to [toAccountId]. No category. Never income/expense.
 *             A credit-card bill payment is a TRANSFER from a bank account to the card account.
 *
 * [amount] is always strictly positive; direction is determined by the type, never by sign.
 * [occurredAt] is a "floating" local date-time: it is not shifted when the device time zone changes,
 * so a purchase made on 31 March always stays in March.
 */
data class Transaction(
    val id: Long = 0,
    val type: TransactionType,
    val amount: Long,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val isRefund: Boolean = false,
    val occurredAt: LocalDateTime,
    val note: String = "",
    val payee: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** Set when the transaction was created by approving a bill. */
    val billId: Long? = null,
    /** Set when the transaction was added automatically by a [RecurringRule]. */
    val recurringId: Long? = null,
    /**
     * v6: item lines entered with Add items. Empty = one group ([categoryId]), as before. When not
     * empty, [categoryId] is null and the lines' amounts add up to [amount] (checked on save).
     */
    val lines: List<ExpenseLine> = emptyList(),
    /**
     * v7: the cycle of [recurringId] this transaction was saved for (one transaction per cycle, D3.1); null for
     * entries without a rule and for those added before v7. Set only together with [recurringId].
     */
    val recurringCycle: Int? = null,
    /** v8: how an expense was paid ([PaymentMethod]); null = not given. */
    val paymentMethodId: Long? = null,
    /** v8: what an expense was for ([Purpose]); null = not given. */
    val purposeId: Long? = null,
)

/**
 * One item line of an expense, e.g. "Milk" ₹60.00 in group Dairy. [uid] stays the same while the
 * line is edited, so unchanged lines keep their stored ids. [systemAdded] is set only by the Missed
 * item check, never by typing.
 */
data class ExpenseLine(
    val id: Long = 0,
    val uid: String = java.util.UUID.randomUUID().toString(),
    val item: String,
    val categoryId: Long,
    val amount: Long,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val systemAdded: Boolean = false,
    /** The stock item of the line, by uid (v8). */
    val link: StockLink = StockLink(null, false),
    /** Size of one pack in thousandths of [packUnit]; both set or both null. */
    val packMilli: Long? = null,
    val packUnit: String? = null,
)

enum class BillStatus {
    /** Being reviewed; no transactions exist yet. */
    DRAFT,

    /** Approved; its line items have been added as expense transactions. */
    POSTED,
}

/**
 * A stored bill / receipt. [imageFile] is a file name inside the app's private bills folder
 * (null for a bill entered without a photo). [total] is the total printed on the bill, if known.
 */
data class Bill(
    val id: Long = 0,
    val merchant: String = "",
    val billDate: LocalDateTime,
    val total: Long? = null,
    val accountId: Long? = null,
    val imageFile: String? = null,
    val ocrText: String? = null,
    val status: BillStatus = BillStatus.DRAFT,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** v6: started from Scan bill; set once when the bill is created, never changed. */
    val scanned: Boolean = false,
    /** v6: number printed on the receipt; never a key and not unique. */
    val receiptNumber: String? = null,
    /** v6: kept for warranty until this date; null = not kept. */
    val keepUntil: LocalDateTime? = null,
    /** v8: payment method chosen on bill review; kept here while the bill is a draft. */
    val paymentMethodId: Long? = null,
    /** v8: purpose chosen on bill review; approving puts it on every expense of the bill. */
    val purposeId: Long? = null,
)

/** One line on a bill, e.g. "Veggie" ₹40.00 → group Vegetables (main group Groceries). */
data class BillItem(
    val id: Long = 0,
    val billId: Long = 0,
    val position: Int,
    val description: String,
    val amount: Long,
    val categoryId: Long?,
    /** False when the user excluded the line (e.g. an OCR misread); it is kept but not posted. */
    val included: Boolean = true,
    /** v6: quantity in thousandths; null = not given. */
    val quantityMilli: Long? = null,
    val unit: String? = null,
    /** v6: added by the Missed item check; left out of Item prices. */
    val systemAdded: Boolean = false,
    /** The stock item of the line, by uid (v8). */
    val link: StockLink = StockLink(null, false),
    /** Size of one pack in thousandths of [packUnit]; both set or both null. */
    val packMilli: Long? = null,
    val packUnit: String? = null,
)

/** A learned "item name → category" mapping, recorded each time the user approves a bill. */
data class ItemRule(val key: String, val categoryId: Long, val useCount: Int)

/** A monthly spending limit. [categoryId] == null means the overall monthly budget. */
data class BudgetLimit(
    val id: Long = 0,
    val month: YearMonth,
    val categoryId: Long?,
    val limit: Long,
)

enum class Frequency { DAILY, WEEKLY, MONTHLY, YEARLY }

/** v8: a label only; no rule depends on it. */
enum class PaymentMethodType { UPI, CARD, WALLET_APP, NET_BANKING, CASH, OTHER }

/**
 * v8: a way of paying. [accountIds] are the accounts linked to it. [defaultAccountIds] are those of them that
 * have this method as their default; an account has at most one default method.
 * No logic reads [name]; the same name may be used twice.
 */
data class PaymentMethod(
    val id: Long = 0,
    val name: String,
    val type: PaymentMethodType,
    val active: Boolean = true,
    val accountIds: Set<Long> = emptySet(),
    val defaultAccountIds: Set<Long> = emptySet(),
    val sortOrder: Int = 0,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** v8: what an expense was for. It holds no money, date or total. */
data class Purpose(
    val id: Long = 0,
    val name: String,
    val active: Boolean = true,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** v8: whether a voucher has been used. Expired is worked out from the date, never stored. */
enum class VoucherState { ACTIVE, USED }

/** v8: a voucher. It is a benefit, not money: no balance, budget or report includes it. No code or PIN. */
data class Voucher(
    val id: Long = 0,
    val name: String,
    val merchant: String = "",
    val valueMinor: Long? = null,
    val validFrom: LocalDate? = null,
    val expiresOn: LocalDate? = null,
    val state: VoucherState = VoucherState.ACTIVE,
    /** Set exactly when [state] is used. */
    val usedOn: LocalDate? = null,
    /** Hidden in the archive; [state] and [usedOn] are kept. */
    val archived: Boolean = false,
    val note: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** v8: a reward points program. Points are a plain count, never money. */
data class RewardProgram(
    val id: Long = 0,
    val name: String,
    /** null = not known. */
    val points: Long? = null,
    /** Set exactly when [points] are. */
    val pointsAsOf: LocalDate? = null,
    val expiresOn: LocalDate? = null,
    val active: Boolean = true,
    val note: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/**
 * A transaction that repeats, e.g. rent every month. It works like a template: each due occurrence
 * is added as an ordinary [Transaction] (with [Transaction.recurringId] set).
 *
 * Occurrence n (0-based) happens at [startAt] + n × [interval] × [frequency], always counted from
 * [startAt], so a rule starting on 31 January posts on 28/29 February and then on 31 March again.
 * [postedCount] occurrences have been added so far; the next one is occurrence [postedCount].
 */
data class RecurringRule(
    val id: Long = 0,
    val type: TransactionType,
    val amount: Long,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val isRefund: Boolean = false,
    val note: String = "",
    val payee: String = "",
    val frequency: Frequency,
    val interval: Int = 1,
    val startAt: LocalDateTime,
    val postedCount: Int = 0,
    val active: Boolean = true,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** Due expenses wait for the user to enter each occurrence's amount. */
    val amountChanges: Boolean = false,
)

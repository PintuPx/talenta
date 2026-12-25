package com.homebudget.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.inventory.StockEventKind
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.proposal.ProposalKind
import com.homebudget.app.domain.proposal.ProposalStatus
import com.homebudget.app.domain.shopping.ShoppingPriority
import java.util.UUID

/*
 * Room schema v8 (v2 added category groups, bills, bill items and item rules; v3 added recurring rules; v4 adds identity, private-space and history tables; v5 adds expense attribution, investment values and changing recurring amounts; v6 adds expense lines, bill line quantity/unit/system_added and bill scanned/receipt number/keep until; v7 adds credit card fields on accounts, transactions.recurring_cycle, and repeating rules rebuilt as header + versions + cycles + pauses + members; v8 adds stock, shopping list, payment methods, purposes, reminder records, card payment type, reminder days, member order, the expiry date of gift and reloadable cards, vouchers and reward programs). Money columns are INTEGER minor units (hundredths). Enums are stored as TEXT names.
 * Dates are stored as "floating local" epoch seconds: LocalDateTime.toEpochSecond(ZoneOffset.UTC).
 * Exported schema JSON lives in app/schemas and must be committed; every schema change needs a
 * version bump plus a Migration (see docs/ARCHITECTURE.md -> "Schema migrations").
 */

private fun newEntityUid(): String = UUID.randomUUID().toString()

@Entity(tableName = "accounts", indices = [Index(value = ["uid"], unique = true)])
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AccountType,
    @ColumnInfo(name = "opening_balance") val openingBalance: Long,
    @ColumnInfo(name = "include_in_total") val includeInTotal: Boolean,
    val archived: Boolean,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    /** v7: credit card only (null on every other type): limit in minor units, never blocks a purchase. */
    @ColumnInfo(name = "credit_limit") val creditLimit: Long? = null,
    /** v7: card only. Floating local date (start of day) the opening debt was counted; null = not set (existing cards). */
    @ColumnInfo(name = "balance_date") val balanceDate: Long? = null,
    /** v7: card only, 1..31; set together with [paymentDueDays] or both null. */
    @ColumnInfo(name = "statement_day") val statementDay: Int? = null,
    /** v7: card only, 0..60. */
    @ColumnInfo(name = "payment_due_days") val paymentDueDays: Int? = null,
    /** v7: card only. Uid of the default "Paid from" account; deliberately no foreign key (kept by the repository and the backup validator). */
    @ColumnInfo(name = "default_payment_account_uid") val defaultPaymentAccountUid: String? = null,
    /** v8: gift and reloadable cards only. Floating local date (start of day); null = no expiry date. */
    @ColumnInfo(name = "expires_on") val expiresOn: Long? = null,
)

@Entity(
    tableName = "categories",
    foreignKeys = [
        // A main group that still has groups cannot be deleted.
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["parent_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index(value = ["kind", "sort_order"]), Index("parent_id"), Index(value = ["uid"], unique = true)],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: CategoryKind,
    @ColumnInfo(name = "icon_key") val iconKey: String,
    @ColumnInfo(name = "color_argb") val colorArgb: Long,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    val active: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** v2: main group of this group; null for a main group. */
    @ColumnInfo(name = "parent_id") val parentId: Long? = null,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    /** v8: Track stock; null = follows the main group, or off for a main group. */
    @ColumnInfo(name = "track_stock") val trackStock: Boolean? = null,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        // RESTRICT: an account/category that is referenced cannot be deleted; it must be archived.
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["to_account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.RESTRICT),
        // The repository deletes a bill's transactions together with the bill; SET NULL is a safety net.
        ForeignKey(entity = BillEntity::class, parentColumns = ["id"], childColumns = ["bill_id"], onDelete = ForeignKey.SET_NULL),
        // Deleting a recurring rule keeps the transactions it already added.
        ForeignKey(entity = RecurringRuleEntity::class, parentColumns = ["id"], childColumns = ["recurring_id"], onDelete = ForeignKey.SET_NULL),
        // v8: a method or purpose that is in use cannot be deleted.
        ForeignKey(entity = PaymentMethodEntity::class, parentColumns = ["id"], childColumns = ["payment_method_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = PurposeEntity::class, parentColumns = ["id"], childColumns = ["purpose_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index("account_id"),
        Index("to_account_id"),
        Index("category_id"),
        Index("occurred_at"),
        Index("bill_id"),
        Index("recurring_id"),
        Index(value = ["uid"], unique = true),
        // v7: one transaction per cycle of a rule; NULL cycles (every row before v7) are distinct, so they never clash.
        Index(value = ["recurring_id", "recurring_cycle"], unique = true),
        Index("payment_method_id"),
        Index("purpose_id"),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: TransactionType,
    /** Always > 0. Direction comes from [type] / [isRefund]. */
    val amount: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    /** Destination account; non-null only for TRANSFER. */
    @ColumnInfo(name = "to_account_id") val toAccountId: Long?,
    /** Null only for TRANSFER. */
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "is_refund") val isRefund: Boolean,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    val note: String,
    val payee: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** v2: bill this transaction was created from, if any. */
    @ColumnInfo(name = "bill_id") val billId: Long? = null,
    /** v3: recurring rule that added this transaction, if any. */
    @ColumnInfo(name = "recurring_id") val recurringId: Long? = null,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    /** v7: the cycle of [recurringId] this transaction was saved for; non-null only with [recurringId]. */
    @ColumnInfo(name = "recurring_cycle") val recurringCycle: Int? = null,
    /** v8: expenses only. */
    @ColumnInfo(name = "payment_method_id") val paymentMethodId: Long? = null,
    /** v8: expenses only. */
    @ColumnInfo(name = "purpose_id") val purposeId: Long? = null,
)

/** v2. A stored bill. [imageFile] is a file name in filesDir/bills (never a path or URI). */
@Entity(
    tableName = "bills",
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = PaymentMethodEntity::class, parentColumns = ["id"], childColumns = ["payment_method_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = PurposeEntity::class, parentColumns = ["id"], childColumns = ["purpose_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index("account_id"),
        Index("bill_date"),
        Index(value = ["uid"], unique = true),
        Index("payment_method_id"),
        Index("purpose_id"),
    ],
)
data class BillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val merchant: String,
    @ColumnInfo(name = "bill_date") val billDate: Long,
    val total: Long?,
    @ColumnInfo(name = "account_id") val accountId: Long?,
    @ColumnInfo(name = "image_file") val imageFile: String?,
    @ColumnInfo(name = "ocr_text") val ocrText: String?,
    val status: BillStatus,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    /** v6: started from Scan bill (only these get a bill card). */
    @ColumnInfo(defaultValue = "0") val scanned: Boolean = false,
    /** v6: receipt or invoice number printed on the bill. */
    @ColumnInfo(name = "receipt_number") val receiptNumber: String? = null,
    /** v6: keep the bill photo until this floating local date (epoch seconds); null = normal clean-up. */
    @ColumnInfo(name = "keep_until") val keepUntil: Long? = null,
    /** v8: chosen on bill review; kept here while the bill is a draft. */
    @ColumnInfo(name = "payment_method_id") val paymentMethodId: Long? = null,
    @ColumnInfo(name = "purpose_id") val purposeId: Long? = null,
)

/** v2. One line of a bill. Lines are deleted with their bill. */
@Entity(
    tableName = "bill_items",
    foreignKeys = [
        ForeignKey(entity = BillEntity::class, parentColumns = ["id"], childColumns = ["bill_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.RESTRICT),
        // v8: a safety net only; an item with lines is archived, not deleted.
        ForeignKey(entity = InventoryItemEntity::class, parentColumns = ["id"], childColumns = ["stock_item_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("bill_id"), Index("category_id"), Index(value = ["uid"], unique = true), Index("stock_item_id")],
)
data class BillItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "bill_id") val billId: Long,
    val position: Int,
    val description: String,
    val amount: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    val included: Boolean,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    /** v6: quantity in thousandths (1.5 kg = 1500); null = not given. */
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long? = null,
    /** v6: unit of [quantityMilli], e.g. "kg"; null = not given. */
    val unit: String? = null,
    /** v6: added by the Missed item check, never by typing; left out of Item prices. */
    @ColumnInfo(name = "system_added", defaultValue = "0") val systemAdded: Boolean = false,
    /** v8: the stock item this line bought. */
    @ColumnInfo(name = "stock_item_id") val stockItemId: Long? = null,
    /** v8: the user chose the link; without [stockItemId] it means "Not a stock item". */
    @ColumnInfo(name = "stock_picked", defaultValue = "0") val stockPicked: Boolean = false,
    /** v8: size of one pack, set together with [packUnit]. */
    @ColumnInfo(name = "pack_milli") val packMilli: Long? = null,
    @ColumnInfo(name = "pack_unit") val packUnit: StockUnit? = null,
)

/**
 * v6. One item line of an expense entered with Add items. Lines add up to the expense amount, and the
 * expense then has no category of its own. Lines are deleted with their expense (CASCADE); Undo
 * re-inserts them with the same ids and uids.
 */
@Entity(
    tableName = "expense_lines",
    foreignKeys = [
        ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["transaction_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = InventoryItemEntity::class, parentColumns = ["id"], childColumns = ["stock_item_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("transaction_id"), Index("category_id"), Index(value = ["uid"], unique = true), Index("stock_item_id")],
)
data class ExpenseLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "transaction_id") val transactionId: Long,
    val position: Int,
    val item: String,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    /** Always > 0, minor units. */
    val amount: Long,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long? = null,
    val unit: String? = null,
    @ColumnInfo(name = "system_added", defaultValue = "0") val systemAdded: Boolean = false,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    /** v8: as on [BillItemEntity]. */
    @ColumnInfo(name = "stock_item_id") val stockItemId: Long? = null,
    @ColumnInfo(name = "stock_picked", defaultValue = "0") val stockPicked: Boolean = false,
    @ColumnInfo(name = "pack_milli") val packMilli: Long? = null,
    @ColumnInfo(name = "pack_unit") val packUnit: StockUnit? = null,
)

/** v2. Learned item-name -> category mapping (see CategorySuggester). */
@Entity(
    tableName = "item_rules",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("category_id"), Index(value = ["uid"], unique = true)],
)
data class ItemRuleEntity(
    @PrimaryKey val key: String,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "use_count") val useCount: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
)

@Entity(
    tableName = "budgets",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["month", "category_id"]), Index("category_id"), Index(value = ["uid"], unique = true)],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** yyyyMM, e.g. 202611. */
    val month: Int,
    /** Null = overall monthly budget. */
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "limit_amount") val limitAmount: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
)

/**
 * v7: the header of a repeating rule. Everything configurable lives in [RecurringRuleVersionEntity]; cycles that
 * need a record are in [RecurringCycleEntity], pauses in [RecurringPauseEntity], people in [RecurringRuleMemberEntity].
 * Deleting a rule never removes the transactions it already added (`transactions.recurring_id` is SET NULL).
 */
@Entity(tableName = "recurring_rules", indices = [Index(value = ["uid"], unique = true)])
data class RecurringRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** ASK ("Ask me first") or AUTO ("Automatically add"). */
    @ColumnInfo(name = "execution_mode", defaultValue = "'ASK'") val executionMode: ExecutionMode = ExecutionMode.ASK,
    /** Cycles below this number are pre-v7 history and are never derived. */
    @ColumnInfo(name = "tracked_from_cycle", defaultValue = "0") val trackedFromCycle: Int = 0,
    /** Instant (ms) of the soft delete; null = live. Set together with [endCycle]. */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
    /** First cycle that no longer exists after a delete; null = live. */
    @ColumnInfo(name = "end_cycle") val endCycle: Int? = null,
)

/**
 * v7: one effective-dated configuration of a rule. Cycle n uses the version with the greatest
 * [effectiveFromCycle] <= n; its due date is `occurrence(startAt, frequency, interval, n - anchorCycle)` (G1).
 */
@Entity(
    tableName = "recurring_rule_versions",
    foreignKeys = [
        ForeignKey(entity = RecurringRuleEntity::class, parentColumns = ["id"], childColumns = ["rule_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["to_account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index(value = ["rule_id", "effective_from_cycle"], unique = true),
        Index("account_id"),
        Index("to_account_id"),
        Index("category_id"),
        Index(value = ["uid"], unique = true),
    ],
)
data class RecurringRuleVersionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "rule_id") val ruleId: Long,
    @ColumnInfo(name = "effective_from_cycle") val effectiveFromCycle: Int,
    /** Cycle number whose due date-time is [startAt]; 0 <= anchorCycle <= effectiveFromCycle (G1). */
    @ColumnInfo(name = "anchor_cycle") val anchorCycle: Int,
    val type: TransactionType,
    /** FIXED or VARIABLE. */
    @ColumnInfo(name = "amount_mode") val amountMode: AmountMode,
    /** FIXED: the amount of every cycle; VARIABLE: the optional estimate. Minor units. */
    val amount: Long?,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "to_account_id") val toAccountId: Long?,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "is_refund") val isRefund: Boolean,
    val note: String,
    val payee: String,
    val frequency: Frequency,
    @ColumnInfo(name = "repeat_interval") val interval: Int,
    /** Floating local epoch seconds: due date-time of cycle [anchorCycle]. */
    @ColumnInfo(name = "start_at") val startAt: Long,
    /** Bill date = due date - N days; null = no bill date. */
    @ColumnInfo(name = "bill_offset_days") val billOffsetDays: Int?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    /** v8: only for a Variable transfer into a credit card; null reads as Statement due. */
    @ColumnInfo(name = "card_payment_type") val cardPaymentType: CardPaymentType? = null,
    /** v8: remind this many days before the bill and due dates (0, 1, 3 or 7); null = off. */
    @ColumnInfo(name = "reminder_days") val reminderDays: Int? = null,
)

/** v7: sparse record of a cycle (written only when an action needs it): SKIPPED, RECORDED or KEPT. */
@Entity(
    tableName = "recurring_cycles",
    foreignKeys = [
        ForeignKey(entity = RecurringRuleEntity::class, parentColumns = ["id"], childColumns = ["rule_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["rule_id", "cycle"], unique = true), Index(value = ["uid"], unique = true)],
)
data class RecurringCycleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "rule_id") val ruleId: Long,
    val cycle: Int,
    val state: CycleState,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** v7: cycles in [[fromCycle], [toCycle]) are Paused, not owed. [toCycle] null = paused now. */
@Entity(
    tableName = "recurring_pauses",
    foreignKeys = [
        ForeignKey(entity = RecurringRuleEntity::class, parentColumns = ["id"], childColumns = ["rule_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("rule_id"), Index(value = ["uid"], unique = true)],
)
data class RecurringPauseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "rule_id") val ruleId: Long,
    @ColumnInfo(name = "from_cycle") val fromCycle: Int,
    @ColumnInfo(name = "to_cycle") val toCycle: Int?,
    @ColumnInfo(name = "paused_at") val pausedAt: Long,
    @ColumnInfo(name = "resumed_at") val resumedAt: Long?,
)

/** v7: a person a repeating expense is for (per rule, not per version). Follows its rule's space. */
@Entity(
    tableName = "recurring_rule_members",
    foreignKeys = [
        ForeignKey(entity = RecurringRuleEntity::class, parentColumns = ["uid"], childColumns = ["rule_uid"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = FamilyPersonEntity::class, parentColumns = ["uid"], childColumns = ["person_uid"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index(value = ["uid"], unique = true),
        Index(value = ["rule_uid", "person_uid"], unique = true),
        Index("person_uid"),
        Index("is_private"),
    ],
)
data class RecurringRuleMemberEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "rule_uid") val ruleUid: String,
    @ColumnInfo(name = "person_uid") val personUid: String,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
)

@Entity(
    tableName = "entity_versions",
    indices = [
        Index(value = ["entity_type", "entity_uid", "version"]),
        Index("status"),
        Index("created_at"),
        Index(value = ["event_uid"], unique = true),
    ],
)
data class EntityVersionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "entity_uid") val entityUid: String,
    val version: Int,
    val status: String,
    @ColumnInfo(name = "base_version") val baseVersion: Int,
    val kind: String,
    val deleted: Boolean,
    val snapshot: String,
    @ColumnInfo(name = "snapshot_format") val snapshotFormat: Int,
    @ColumnInfo(name = "author_id") val authorId: String,
    @ColumnInfo(name = "author_name") val authorName: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "decided_by") val decidedBy: String? = null,
    @ColumnInfo(name = "decided_at") val decidedAt: Long? = null,
    @ColumnInfo(name = "decision_note") val decisionNote: String? = null,
    @ColumnInfo(name = "bulk_id") val bulkId: String? = null,
    @ColumnInfo(name = "is_private") val isPrivate: Boolean = false,
    @ColumnInfo(name = "event_uid") val eventUid: String,
    val archived: Boolean = false,
)

@Entity(tableName = "month_locks")
data class MonthLockEntity(
    @PrimaryKey val month: Int,
    @ColumnInfo(name = "closed_at") val closedAt: Long,
    @ColumnInfo(name = "closed_by") val closedBy: String,
)

@Entity(tableName = "members")
data class MemberEntity(
    @PrimaryKey @ColumnInfo(name = "member_id") val memberId: String,
    val email: String,
    val name: String,
    val role: String,
    val active: Boolean,
    @ColumnInfo(name = "app_version_code") val appVersionCode: Int,
    @ColumnInfo(name = "app_version_name") val appVersionName: String,
    @ColumnInfo(name = "sync_format") val syncFormat: Int,
    @ColumnInfo(name = "last_seen_at") val lastSeenAt: Long? = null,
)

@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "family_people", indices = [Index(value = ["uid"], unique = true)])
data class FamilyPersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val active: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    /** v8: member order; ties are read by name, then uid. */
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int = 0,
)

@Entity(tableName = "family_tags", indices = [Index(value = ["uid"], unique = true)])
data class FamilyTagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val active: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
)

@Entity(
    tableName = "family_tag_members",
    foreignKeys = [
        ForeignKey(entity = FamilyTagEntity::class, parentColumns = ["uid"], childColumns = ["tag_uid"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = FamilyPersonEntity::class, parentColumns = ["uid"], childColumns = ["person_uid"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index(value = ["uid"], unique = true),
        Index(value = ["tag_uid", "person_uid"], unique = true),
        Index("person_uid"),
    ],
)
data class FamilyTagMemberEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "tag_uid") val tagUid: String,
    @ColumnInfo(name = "person_uid") val personUid: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
)

@Entity(
    tableName = "transaction_members",
    foreignKeys = [
        ForeignKey(entity = FamilyPersonEntity::class, parentColumns = ["uid"], childColumns = ["person_uid"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index(value = ["uid"], unique = true),
        Index(value = ["transaction_uid", "person_uid"], unique = true),
        Index("person_uid"),
        Index("is_private"),
    ],
)
// No transaction FK so immediate Undo can restore a transaction with its allocations.
data class TransactionMemberEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "transaction_uid") val transactionUid: String,
    @ColumnInfo(name = "person_uid") val personUid: String,
    @ColumnInfo(name = "share_amount") val shareAmount: Long,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
)

@Entity(
    tableName = "investment_values",
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index(value = ["uid"], unique = true), Index("account_id"), Index("is_private")],
)
data class InvestmentValueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "value_minor") val valueMinor: Long,
    @ColumnInfo(name = "recorded_at") val recordedAt: Long,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
)

/** v8: a household stock item. It holds no stored stock or estimate; quantities are Long thousandths. */
@Entity(
    tableName = "inventory_items",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = InventoryItemEntity::class, parentColumns = ["id"], childColumns = ["merged_into"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [
        Index(value = ["uid"], unique = true),
        Index(value = ["is_private", "name_key"], unique = true),
        Index("category_id"),
        Index("merged_into"),
    ],
)
data class InventoryItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    val name: String,
    @ColumnInfo(name = "name_key") val nameKey: String,
    val unit: StockUnit,
    @ColumnInfo(name = "pack_milli") val packMilli: Long? = null,
    @ColumnInfo(name = "pack_unit") val packUnit: StockUnit? = null,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "low_stock_milli", defaultValue = "0") val lowStockMilli: Long = 0,
    @ColumnInfo(name = "keep_days") val keepDays: Int? = null,
    val note: String = "",
    val verified: Boolean = false,
    val active: Boolean = true,
    @ColumnInfo(name = "merged_into") val mergedInto: Long? = null,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** v8: [quantityMilli] is used per [days] days from [fromDate] (floating local, start of day) onwards. */
@Entity(
    tableName = "stock_use",
    foreignKeys = [
        ForeignKey(entity = InventoryItemEntity::class, parentColumns = ["id"], childColumns = ["item_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["item_id", "from_date"], unique = true)],
)
data class StockUseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "item_id") val itemId: Long,
    @ColumnInfo(name = "from_date") val fromDate: Long,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    val unit: StockUnit,
    val days: Int,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
)

/** v8: another name ([key]) of a stock item. */
@Entity(
    tableName = "item_aliases",
    foreignKeys = [
        ForeignKey(entity = InventoryItemEntity::class, parentColumns = ["id"], childColumns = ["item_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["is_private", "key"], unique = true), Index("item_id")],
)
data class ItemAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    @ColumnInfo(name = "item_id") val itemId: Long,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
)

/** v8: a name that is not a stock item. */
@Entity(tableName = "not_stock_names", primaryKeys = ["is_private", "key"])
data class NotStockNameEntity(
    val key: String,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
)

/** v8: a count, waste or return. The id decides the order of events of the same minute. */
@Entity(
    tableName = "stock_events",
    foreignKeys = [
        ForeignKey(entity = InventoryItemEntity::class, parentColumns = ["id"], childColumns = ["item_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["uid"], unique = true), Index(value = ["item_id", "at"])],
)
data class StockEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "item_id") val itemId: Long,
    val kind: StockEventKind,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    val unit: StockUnit,
    /** Floating local epoch seconds, cut to the minute. */
    val at: Long,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
)

/** v8: an entry of the shopping list; it holds no money. */
@Entity(
    tableName = "shopping_items",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = InventoryItemEntity::class, parentColumns = ["id"], childColumns = ["stock_item_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [
        Index(value = ["uid"], unique = true),
        Index(value = ["stock_item_id"], unique = true),
        Index("category_id"),
    ],
)
data class ShoppingItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    val name: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long? = null,
    val unit: StockUnit? = null,
    val priority: ShoppingPriority,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    /** Floating local date (start of day). */
    @ColumnInfo(name = "buy_by") val buyBy: Long? = null,
    @ColumnInfo(name = "stock_item_id") val stockItemId: Long? = null,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** v8: a way of paying. Its accounts are in [PaymentMethodAccountEntity]. */
@Entity(tableName = "payment_methods", indices = [Index(value = ["uid"], unique = true)])
data class PaymentMethodEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    val name: String,
    val type: PaymentMethodType,
    val active: Boolean = true,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** v8: an account linked to a method. An account has at most one default link (kept by the repository). */
@Entity(
    tableName = "payment_method_accounts",
    foreignKeys = [
        ForeignKey(entity = PaymentMethodEntity::class, parentColumns = ["id"], childColumns = ["method_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["method_id", "account_id"], unique = true), Index("account_id")],
)
data class PaymentMethodAccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "method_id") val methodId: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "is_default", defaultValue = "0") val isDefault: Boolean = false,
)

/** v8: what an expense was for. */
@Entity(tableName = "purposes", indices = [Index(value = ["uid"], unique = true)])
data class PurposeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    val name: String,
    val active: Boolean = true,
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** v8: a voucher. A benefit, not money; no code or PIN. Expired is worked out from [expiresOn]. */
@Entity(tableName = "vouchers", indices = [Index(value = ["uid"], unique = true)])
data class VoucherEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    val name: String,
    val merchant: String = "",
    @ColumnInfo(name = "value_minor") val valueMinor: Long? = null,
    /** Floating local date (start of day), like [expiresOn] and [usedOn]. */
    @ColumnInfo(name = "valid_from") val validFrom: Long? = null,
    @ColumnInfo(name = "expires_on") val expiresOn: Long? = null,
    val state: VoucherState = VoucherState.ACTIVE,
    /** Set exactly when [state] is used. */
    @ColumnInfo(name = "used_on") val usedOn: Long? = null,
    /** Separate from [state]: archiving never changes it. */
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    val note: String = "",
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** v8: a reward points program. Points are a plain count, never money; History keeps the earlier counts. */
@Entity(tableName = "reward_programs", indices = [Index(value = ["uid"], unique = true)])
data class RewardProgramEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    val name: String,
    /** null = not known. */
    val points: Long? = null,
    /** Floating local date (start of day); set exactly when [points] are. */
    @ColumnInfo(name = "points_as_of") val pointsAsOf: Long? = null,
    @ColumnInfo(name = "expires_on") val expiresOn: Long? = null,
    val active: Boolean = true,
    val note: String = "",
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * v8: a reminder that was delivered, snoozed, cancelled or skipped; coming reminders are not stored. The space
 * follows the rule. One row per rule, cycle and kind.
 */
@Entity(
    tableName = "reminder_occurrences",
    foreignKeys = [
        ForeignKey(entity = RecurringRuleEntity::class, parentColumns = ["id"], childColumns = ["rule_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["uid"], unique = true),
        Index(value = ["rule_id", "cycle", "kind"], unique = true),
        Index(value = ["state", "fire_on"]),
    ],
)
data class ReminderOccurrenceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = newEntityUid(),
    @ColumnInfo(name = "rule_id") val ruleId: Long,
    val cycle: Int,
    /** BILL_DATE or DUE_DATE. */
    val kind: String,
    /** DELIVERED, SNOOZED, CANCELLED or SKIPPED_ON_RESTORE. */
    val state: String,
    /** Floating local date (start of day): the day it fired, or fires next while Snoozed. */
    @ColumnInfo(name = "fire_on") val fireOn: Long,
    /** Floating local date (start of day) it was last shown; null = never. */
    @ColumnInfo(name = "delivered_on") val deliveredOn: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Staged for Release A: pending changes are represented by entity versions instead. */
@Entity(tableName = "proposals", indices = [Index(value = ["uuid"], unique = true), Index("status")])
data class ProposalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uuid: String,
    val kind: ProposalKind,
    val status: ProposalStatus,
    @ColumnInfo(name = "author_id") val authorId: String,
    @ColumnInfo(name = "author_name") val authorName: String,
    val payload: String,
    val summary: String,
    val reason: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "decided_at") val decidedAt: Long?,
    @ColumnInfo(name = "result_id") val resultId: Long?,
)

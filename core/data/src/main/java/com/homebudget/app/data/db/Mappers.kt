package com.homebudget.app.data.db

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.Bill
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.investment.InvestmentValue
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.LegacyRule
import com.homebudget.app.domain.shopping.ShoppingPriority
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import com.homebudget.app.domain.model.StockLink

/** Floating local time <-> stored epoch seconds. UTC is used only as a fixed reference, never converted. */
object FloatingTime {
    fun toStored(t: LocalDateTime): Long = t.toEpochSecond(ZoneOffset.UTC)
    fun fromStored(s: Long): LocalDateTime = LocalDateTime.ofEpochSecond(s, 0, ZoneOffset.UTC)
}

fun YearMonth.toStoredMonth(): Int = year * 100 + monthValue
fun Int.toYearMonth(): YearMonth = YearMonth.of(this / 100, this % 100)

/** A floating date column (start of day) as a date, and back. */
fun Long.toStoredLocalDate(): LocalDate = FloatingTime.fromStored(this).toLocalDate()
fun LocalDate.toStoredDay(): Long = FloatingTime.toStored(atStartOfDay())

/**
 * [defaultPaymentAccountId] is the id of [AccountEntity.defaultPaymentAccountUid]; the repository looks it up
 * (the column stores a uid, not an id). A credit card always has [CardDetails] (all fields null for cards that
 * existed before v7); every other type has none.
 */
fun AccountEntity.toDomain(defaultPaymentAccountId: Long? = null) = Account(
    id, name, type, openingBalance, includeInTotal, archived, sortOrder,
    card = if (type == AccountType.CREDIT_CARD) cardDetails(defaultPaymentAccountId) else null,
    expiresOn = expiresOn?.toStoredLocalDate(),
)

private fun AccountEntity.cardDetails(defaultPaymentAccountId: Long?) = CardDetails(
    creditLimit = creditLimit,
    balanceDate = balanceDate?.let { FloatingTime.fromStored(it).toLocalDate() },
    // The cycle is optional as a whole: both parts set, or none.
    cycle = if (statementDay != null && paymentDueDays != null) BillingCycle(statementDay, paymentDueDays) else null,
    defaultPaymentAccountId = defaultPaymentAccountId,
)

/** The five v7 card columns; every column is null for a non-card account or an empty field. */
data class CardColumns(
    val creditLimit: Long?,
    val balanceDate: Long?,
    val statementDay: Int?,
    val paymentDueDays: Int?,
    val defaultPaymentAccountUid: String?,
)

/**
 * Stored card columns of [account]: all null unless it is a credit card. [defaultPaymentAccountUid] is the uid of
 * `account.card.defaultPaymentAccountId`, looked up by the repository.
 */
fun cardColumns(account: Account, defaultPaymentAccountUid: String?): CardColumns {
    val card = account.card?.takeIf { account.type == AccountType.CREDIT_CARD }
        ?: return CardColumns(null, null, null, null, null)
    return CardColumns(
        creditLimit = card.creditLimit,
        balanceDate = card.balanceDate?.let { FloatingTime.toStored(it.atStartOfDay()) },
        statementDay = card.cycle?.statementDay,
        paymentDueDays = card.cycle?.paymentDueDays,
        defaultPaymentAccountUid = defaultPaymentAccountUid,
    )
}

fun CategoryEntity.toDomain() =
    Category(id, name, kind, iconKey, colorArgb, sortOrder, active, parentId, trackStock = trackStock)

/** [lines] are the stored expense lines of this transaction (v6); empty for one group. */
fun TransactionEntity.toDomain(
    lines: List<ExpenseLineEntity> = emptyList(),
    /** Stock item row id to uid; without it the lines carry no item. */
    itemUids: Map<Long, String> = emptyMap(),
) = Transaction(
    id = id,
    type = type,
    amount = amount,
    accountId = accountId,
    toAccountId = toAccountId,
    categoryId = categoryId,
    isRefund = isRefund,
    occurredAt = FloatingTime.fromStored(occurredAt),
    note = note,
    payee = payee,
    createdAt = createdAt,
    updatedAt = updatedAt,
    billId = billId,
    recurringId = recurringId,
    lines = lines.sortedWith(compareBy({ it.position }, { it.id }))
        .map { it.toDomain(it.stockItemId?.let(itemUids::get)) },
    recurringCycle = recurringCycle,
    paymentMethodId = paymentMethodId,
    purposeId = purposeId,
)

fun TransactionWithLinesRow.toDomain() = transaction.toDomain(lines)

/**
 * The link a stored line carries: a row holds the item's id, the model its uid, so [itemUid] is looked up by
 * the caller. Without it the line carries no item and no picked mark; a picked line without an item keeps the
 * mark ("Not a stock item").
 */
fun storedStockLink(stockItemId: Long?, stockPicked: Boolean, itemUid: String?): StockLink = when {
    stockItemId == null -> StockLink(null, stockPicked)
    itemUid == null -> StockLink(null, false)
    else -> StockLink(itemUid, stockPicked)
}

/** [itemUid] is the uid of [ExpenseLineEntity.stockItemId]. What is read without it is not saved again. */
fun ExpenseLineEntity.toDomain(itemUid: String? = null) = ExpenseLine(
    id = id, uid = uid, item = item, categoryId = categoryId, amount = amount,
    quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded,
    link = storedStockLink(stockItemId, stockPicked, itemUid), packMilli = packMilli, packUnit = packUnit?.name,
)

/** Stored row for line [position] of transaction [transactionId]. */
fun ExpenseLine.toEntity(transactionId: Long, position: Int) = ExpenseLineEntity(
    id = id, transactionId = transactionId, position = position, item = item, categoryId = categoryId,
    amount = amount, quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded, uid = uid,
    // The item's row id is set by the repository, in the entry's space.
    stockPicked = link.picked && link.itemUid == null,
    packMilli = packMilli, packUnit = packUnit?.let { name -> StockUnit.entries.firstOrNull { it.name == name } },
)

/** Lines are stored in their own table; see [ExpenseLine.toEntity]. */
fun Transaction.toEntity() = TransactionEntity(
    id = id,
    type = type,
    amount = amount,
    accountId = accountId,
    toAccountId = toAccountId,
    categoryId = categoryId,
    isRefund = isRefund,
    occurredAt = FloatingTime.toStored(occurredAt),
    note = note,
    payee = payee,
    createdAt = createdAt,
    updatedAt = updatedAt,
    billId = billId,
    recurringId = recurringId,
    recurringCycle = recurringCycle,
    paymentMethodId = paymentMethodId,
    purposeId = purposeId,
)

fun BudgetEntity.toDomain() = BudgetLimit(id, month.toYearMonth(), categoryId, limitAmount)

fun BillEntity.toDomain() = Bill(
    id = id, merchant = merchant, billDate = FloatingTime.fromStored(billDate), total = total, accountId = accountId,
    imageFile = imageFile, ocrText = ocrText, status = status, createdAt = createdAt, updatedAt = updatedAt,
    scanned = scanned, receiptNumber = receiptNumber, keepUntil = keepUntil?.let(FloatingTime::fromStored),
    paymentMethodId = paymentMethodId, purposeId = purposeId,
)

fun Bill.toEntity() = BillEntity(
    id = id, merchant = merchant, billDate = FloatingTime.toStored(billDate), total = total, accountId = accountId,
    imageFile = imageFile, ocrText = ocrText, status = status, createdAt = createdAt, updatedAt = updatedAt,
    scanned = scanned, receiptNumber = receiptNumber, keepUntil = keepUntil?.let(FloatingTime::toStored),
    paymentMethodId = paymentMethodId, purposeId = purposeId,
)

/** As [ExpenseLineEntity.toDomain]. */
fun BillItemEntity.toDomain(itemUid: String? = null) = BillItem(
    id, billId, position, description, amount, categoryId, included,
    quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded,
    link = storedStockLink(stockItemId, stockPicked, itemUid), packMilli = packMilli, packUnit = packUnit?.name,
)

fun BillItem.toEntity() = BillItemEntity(
    id, billId, position, description, amount, categoryId, included,
    quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded,
    // As for an expense line.
    stockPicked = link.picked && link.itemUid == null,
    packMilli = packMilli, packUnit = packUnit?.let { name -> StockUnit.entries.firstOrNull { it.name == name } },
)

fun BudgetLimit.toEntity() = BudgetEntity(id, month.toStoredMonth(), categoryId, limit)

/** [links] are this method's rows of `payment_method_accounts`. */
fun PaymentMethodEntity.toDomain(links: List<PaymentMethodAccountEntity> = emptyList()) = PaymentMethod(
    id = id, name = name, type = type, active = active,
    accountIds = links.map { it.accountId }.toSet(),
    defaultAccountIds = links.filter { it.isDefault }.map { it.accountId }.toSet(),
    sortOrder = sortOrder, createdAt = createdAt, updatedAt = updatedAt,
)

/** Uid and space are not part of the model: an update copies them from the stored row. Links: [linkEntities]. */
fun PaymentMethod.toEntity() = PaymentMethodEntity(
    id = id, name = name, type = type, active = active, sortOrder = sortOrder,
    createdAt = createdAt, updatedAt = updatedAt,
)

/** New link rows of this method, stored as method [methodId]. */
fun PaymentMethod.linkEntities(methodId: Long) = accountIds.sorted().map {
    PaymentMethodAccountEntity(methodId = methodId, accountId = it, isDefault = it in defaultAccountIds)
}

fun PurposeEntity.toDomain() = Purpose(id, name, active, createdAt, updatedAt)

/** Uid and space are not part of the model: an update copies them from the stored row. */
fun Purpose.toEntity() = PurposeEntity(
    id = id, name = name, active = active, createdAt = createdAt, updatedAt = updatedAt,
)

fun VoucherEntity.toDomain() = Voucher(
    id = id, name = name, merchant = merchant, valueMinor = valueMinor,
    validFrom = validFrom?.toStoredLocalDate(), expiresOn = expiresOn?.toStoredLocalDate(), state = state,
    usedOn = usedOn?.toStoredLocalDate(), archived = archived, note = note, createdAt = createdAt, updatedAt = updatedAt,
)

fun RewardProgramEntity.toDomain() = RewardProgram(
    id = id, name = name, points = points, pointsAsOf = pointsAsOf?.toStoredLocalDate(),
    expiresOn = expiresOn?.toStoredLocalDate(), active = active, note = note, createdAt = createdAt, updatedAt = updatedAt,
)

@Serializable
data class AccountSnapshot(
    val id: Long,
    val uid: String,
    val name: String,
    val type: String,
    val openingBalance: Long,
    val includeInTotal: Boolean,
    val archived: Boolean,
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val isPrivate: Boolean,
    /** v7 card fields; null on every other type and in older snapshots. */
    val creditLimit: Long? = null,
    val balanceDate: Long? = null,
    val statementDay: Int? = null,
    val paymentDueDays: Int? = null,
    val defaultPaymentAccountUid: String? = null,
    /** v8: gift and reloadable cards only, stored like the column; null in older snapshots. */
    val expiresOn: Long? = null,
)

@Serializable
data class CategorySnapshot(
    val id: Long,
    val uid: String,
    val name: String,
    val kind: String,
    val iconKey: String,
    val colorArgb: Long,
    val sortOrder: Int,
    val active: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val parentUid: String?,
    /** v8. A stored version without the key keeps the current value (checked on the JSON by the caller). */
    val trackStock: Boolean? = null,
)

@Serializable
data class TransactionSnapshot(
    val id: Long,
    val uid: String,
    val type: String,
    val amount: Long,
    val accountUid: String,
    val toAccountUid: String?,
    val categoryUid: String?,
    val isRefund: Boolean,
    val occurredAt: Long,
    val note: String,
    val payee: String,
    val createdAt: Long,
    val updatedAt: Long,
    val billUid: String?,
    val recurringUid: String?,
    val isPrivate: Boolean,
    /** v6: the expense's lines travel in the same History event, so they are always written together. */
    val lines: List<ExpenseLineSnapshot> = emptyList(),
    /** v7: the cycle of [recurringUid] this transaction was saved for (null before v7). */
    val recurringCycle: Int? = null,
    /** v8. */
    val paymentMethodUid: String? = null,
    val purposeUid: String? = null,
)

@Serializable
data class ExpenseLineSnapshot(
    val id: Long,
    val uid: String,
    val position: Int,
    val item: String,
    val categoryUid: String,
    val amount: Long,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val systemAdded: Boolean = false,
    /** v8. */
    val stockItemUid: String? = null,
    val stockPicked: Boolean = false,
    val packMilli: Long? = null,
    val packUnit: String? = null,
)

@Serializable
data class BillSnapshot(
    val id: Long,
    val uid: String,
    val merchant: String,
    val billDate: Long,
    val total: Long?,
    val accountUid: String?,
    val imageFile: String?,
    val ocrText: String?,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val isPrivate: Boolean,
    val scanned: Boolean = false,
    val receiptNumber: String? = null,
    val keepUntil: Long? = null,
    /** v8. */
    val paymentMethodUid: String? = null,
    val purposeUid: String? = null,
)

@Serializable
data class BillItemSnapshot(
    val id: Long,
    val uid: String,
    val billUid: String,
    val position: Int,
    val description: String,
    val amount: Long,
    val categoryUid: String?,
    val included: Boolean,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val systemAdded: Boolean = false,
    /** v8. */
    val stockItemUid: String? = null,
    val stockPicked: Boolean = false,
    val packMilli: Long? = null,
    val packUnit: String? = null,
)

@Serializable
data class BudgetSnapshot(
    val id: Long,
    val uid: String,
    val month: Int,
    val categoryUid: String?,
    val limitAmount: Long,
    val isPrivate: Boolean,
)

@Serializable
data class RecurringRuleSnapshot(
    val id: Long,
    val uid: String,
    val isPrivate: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val executionMode: String,
    val trackedFromCycle: Int,
    val deletedAt: Long? = null,
    val endCycle: Int? = null,
)

@Serializable
data class RecurringRuleVersionSnapshot(
    val id: Long,
    val uid: String,
    val ruleUid: String,
    val effectiveFromCycle: Int,
    val anchorCycle: Int,
    val type: String,
    val amountMode: String,
    val amount: Long?,
    val accountUid: String,
    val toAccountUid: String?,
    val categoryUid: String?,
    val isRefund: Boolean,
    val note: String,
    val payee: String,
    val frequency: String,
    val interval: Int,
    val startAt: Long,
    val billOffsetDays: Int?,
    val createdAt: Long,
    /** v8. */
    val cardPaymentType: String? = null,
    val reminderDays: Int? = null,
)

@Serializable
data class RecurringCycleSnapshot(
    val id: Long,
    val uid: String,
    val ruleUid: String,
    val cycle: Int,
    val state: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class RecurringPauseSnapshot(
    val id: Long,
    val uid: String,
    val ruleUid: String,
    val fromCycle: Int,
    val toCycle: Int? = null,
    val pausedAt: Long,
    val resumedAt: Long? = null,
)

@Serializable
data class RecurringRuleMemberSnapshot(
    val uid: String,
    val ruleUid: String,
    val personUid: String,
    val isPrivate: Boolean,
) {
    val entityUid: String get() = uid
}

/**
 * History snapshot format 1 of a repeating rule (the v6 flat rule). Old rows are never rewritten; they decode into
 * this class and map to v7 through [toLegacyRule] and `LegacyRuleMapping`.
 */
@Serializable
data class LegacyRecurringRuleSnapshot(
    val id: Long,
    val uid: String,
    val type: String,
    val amount: Long,
    val accountUid: String,
    val toAccountUid: String?,
    val categoryUid: String?,
    val isRefund: Boolean,
    val note: String,
    val payee: String,
    val frequency: String,
    val interval: Int,
    val startAt: Long,
    val postedCount: Int,
    val active: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val isPrivate: Boolean,
    val amountChanges: Boolean = false,
)

@Serializable
data class ItemRuleSnapshot(
    val key: String,
    val uid: String,
    val categoryUid: String,
    val useCount: Int,
    val updatedAt: Long,
)

@Serializable
data class MonthLockSnapshot(
    val month: Int,
    val closedAt: Long,
    val closedBy: String,
) {
    val entityUid: String get() = month.toString()
}

@Serializable
data class MemberSnapshot(
    val memberId: String,
    val email: String,
    val name: String,
    val role: String,
    val active: Boolean,
    val appVersionCode: Int,
    val appVersionName: String,
    val syncFormat: Int,
    val lastSeenAt: Long?,
) {
    val entityUid: String get() = memberId
}

@Serializable
data class FamilyPersonSnapshot(
    val uid: String,
    val name: String,
    val active: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    /** v8; null in older versions, which keep the member's current place. */
    val sortOrder: Int? = null,
)

@Serializable
data class FamilyTagSnapshot(
    val uid: String,
    val name: String,
    val active: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class FamilyTagMemberSnapshot(
    val uid: String,
    val tagUid: String,
    val personUid: String,
    val createdAt: Long,
)

@Serializable
data class TransactionMemberSnapshot(
    val uid: String,
    val transactionUid: String,
    val personUid: String,
    val shareAmount: Long,
    val isPrivate: Boolean,
) {
    val entityUid: String get() = uid
}

@Serializable
data class InvestmentValueSnapshot(
    val id: Long,
    val uid: String,
    val accountUid: String,
    val valueMinor: Long,
    val recordedAt: Long,
    val isPrivate: Boolean,
)

/** v8. References are uids. */
@Serializable
data class StockItemSnapshot(
    val id: Long,
    val uid: String,
    val name: String,
    val nameKey: String,
    val unit: String,
    val packMilli: Long? = null,
    val packUnit: String? = null,
    val categoryUid: String? = null,
    val lowStockMilli: Long = 0,
    val keepDays: Int? = null,
    val note: String = "",
    val verified: Boolean = false,
    val active: Boolean = true,
    val mergedIntoUid: String? = null,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v8. [buyBy] is stored like the column (floating local date). */
@Serializable
data class ShoppingItemSnapshot(
    val id: Long,
    val uid: String,
    val name: String,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val priority: String,
    val categoryUid: String? = null,
    val buyBy: Long? = null,
    val stockItemUid: String? = null,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v8. Both uid lists are sorted, so an unchanged save compares equal. */
@Serializable
data class PaymentMethodSnapshot(
    val id: Long,
    val uid: String,
    val name: String,
    val type: String,
    val active: Boolean = true,
    val sortOrder: Int = 0,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val accountUids: List<String> = emptyList(),
    /** The accounts this method is the default of. */
    val defaultAccountUids: List<String> = emptyList(),
)

/** v8. */
@Serializable
data class PurposeSnapshot(
    val id: Long,
    val uid: String,
    val name: String,
    val active: Boolean = true,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v8. Dates are stored like the columns (floating local date). */
@Serializable
data class VoucherSnapshot(
    val id: Long,
    val uid: String,
    val name: String,
    val merchant: String = "",
    val valueMinor: Long? = null,
    val validFrom: Long? = null,
    val expiresOn: Long? = null,
    val state: String,
    val usedOn: Long? = null,
    val archived: Boolean = false,
    val note: String = "",
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v8. Dates are stored like the columns (floating local date). */
@Serializable
data class RewardProgramSnapshot(
    val id: Long,
    val uid: String,
    val name: String,
    val points: Long? = null,
    val pointsAsOf: Long? = null,
    val expiresOn: Long? = null,
    val active: Boolean = true,
    val note: String = "",
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A payment method with the links being written with it, for its History snapshot (v8). */
data class PaymentMethodWithAccounts(
    val method: PaymentMethodEntity,
    val links: List<PaymentMethodAccountEntity>,
)

/** A transaction with the lines being written with it, for its History snapshot (v6). */
data class TransactionWithLines(
    val transaction: TransactionEntity,
    val lines: List<ExpenseLineEntity>,
)

data class SnapshotReferences(
    val accountUidsById: Map<Long, String> = emptyMap(),
    val categoryUidsById: Map<Long, String> = emptyMap(),
    val billUidsById: Map<Long, String> = emptyMap(),
    val recurringRuleUidsById: Map<Long, String> = emptyMap(),
    val stockItemUidsById: Map<Long, String> = emptyMap(),
    val paymentMethodUidsById: Map<Long, String> = emptyMap(),
    val purposeUidsById: Map<Long, String> = emptyMap(),
)

data class LocalEntityReferences(
    val accountIdsByUid: Map<String, Long> = emptyMap(),
    val categoryIdsByUid: Map<String, Long> = emptyMap(),
    val billIdsByUid: Map<String, Long> = emptyMap(),
    val recurringRuleIdsByUid: Map<String, Long> = emptyMap(),
    val stockItemIdsByUid: Map<String, Long> = emptyMap(),
    val paymentMethodIdsByUid: Map<String, Long> = emptyMap(),
    val purposeIdsByUid: Map<String, Long> = emptyMap(),
)

fun AccountEntity.toSnapshot() = AccountSnapshot(
    id = id,
    uid = uid,
    name = name,
    type = type.name,
    openingBalance = openingBalance,
    includeInTotal = includeInTotal,
    archived = archived,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
    isPrivate = isPrivate,
    creditLimit = creditLimit,
    balanceDate = balanceDate,
    statementDay = statementDay,
    paymentDueDays = paymentDueDays,
    defaultPaymentAccountUid = defaultPaymentAccountUid,
    expiresOn = expiresOn,
)

fun AccountSnapshot.toEntity(id: Long = this.id) = AccountEntity(
    id = id,
    name = name,
    type = com.homebudget.app.domain.model.AccountType.valueOf(type),
    openingBalance = openingBalance,
    includeInTotal = includeInTotal,
    archived = archived,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
    uid = uid,
    isPrivate = isPrivate,
    creditLimit = creditLimit,
    balanceDate = balanceDate,
    statementDay = statementDay,
    paymentDueDays = paymentDueDays,
    defaultPaymentAccountUid = defaultPaymentAccountUid,
    expiresOn = expiresOn,
)

fun CategoryEntity.toSnapshot(references: SnapshotReferences) = CategorySnapshot(
    id = id,
    uid = uid,
    name = name,
    kind = kind.name,
    iconKey = iconKey,
    colorArgb = colorArgb,
    sortOrder = sortOrder,
    active = active,
    createdAt = createdAt,
    updatedAt = updatedAt,
    parentUid = parentId?.let { references.categoryUidsById.required(it, "category") },
    trackStock = trackStock,
)

fun CategorySnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = CategoryEntity(
    id = id,
    name = name,
    kind = com.homebudget.app.domain.model.CategoryKind.valueOf(kind),
    iconKey = iconKey,
    colorArgb = colorArgb,
    sortOrder = sortOrder,
    active = active,
    createdAt = createdAt,
    updatedAt = updatedAt,
    parentId = parentUid?.let { references.categoryIdsByUid.required(it, "parent category") },
    uid = uid,
    trackStock = trackStock,
)

/** [lines] must be this transaction's lines (stored ones, or the ones being written). */
fun TransactionEntity.toSnapshot(
    references: SnapshotReferences,
    lines: List<ExpenseLineEntity> = emptyList(),
) = TransactionSnapshot(
    id = id,
    uid = uid,
    type = type.name,
    amount = amount,
    accountUid = references.accountUidsById.required(accountId, "account"),
    toAccountUid = toAccountId?.let { references.accountUidsById.required(it, "destination account") },
    categoryUid = categoryId?.let { references.categoryUidsById.required(it, "category") },
    isRefund = isRefund,
    occurredAt = occurredAt,
    note = note,
    payee = payee,
    createdAt = createdAt,
    updatedAt = updatedAt,
    billUid = billId?.let { references.billUidsById.required(it, "bill") },
    recurringUid = recurringId?.let { references.recurringRuleUidsById.required(it, "recurring rule") },
    isPrivate = isPrivate,
    recurringCycle = recurringCycle,
    paymentMethodUid = paymentMethodId?.let { references.paymentMethodUidsById.required(it, "payment method") },
    purposeUid = purposeId?.let { references.purposeUidsById.required(it, "purpose") },
    lines = lines.sortedWith(compareBy({ it.position }, { it.id })).map {
        ExpenseLineSnapshot(
            id = it.id, uid = it.uid, position = it.position, item = it.item,
            categoryUid = references.categoryUidsById.required(it.categoryId, "line category"),
            amount = it.amount, quantityMilli = it.quantityMilli, unit = it.unit, systemAdded = it.systemAdded,
            stockItemUid = it.stockItemId?.let { id -> references.stockItemUidsById.required(id, "stock item") },
            stockPicked = it.stockPicked, packMilli = it.packMilli, packUnit = it.packUnit?.name,
        )
    },
)

/** Line rows of this snapshot for transaction [transactionId]; ids come from [keepIdsByUid] (0 = new). */
fun TransactionSnapshot.lineEntities(
    references: LocalEntityReferences,
    transactionId: Long,
    keepIdsByUid: Map<String, Long> = emptyMap(),
) = lines.sortedBy { it.position }.mapIndexed { index, line ->
    // A stock item that no longer exists becomes no link.
    val stockItemId = line.stockItemUid?.let { references.stockItemIdsByUid[it] }
    ExpenseLineEntity(
        id = keepIdsByUid[line.uid] ?: 0,
        transactionId = transactionId,
        position = index,
        item = line.item,
        categoryId = references.categoryIdsByUid.required(line.categoryUid, "line category"),
        amount = line.amount,
        quantityMilli = line.quantityMilli,
        unit = line.unit,
        systemAdded = line.systemAdded,
        uid = line.uid,
        stockItemId = stockItemId,
        // A dropped link must not turn into "Not a stock item" (picked without an item).
        stockPicked = line.stockPicked && (line.stockItemUid == null || stockItemId != null),
        packMilli = line.packMilli,
        packUnit = line.packUnit?.let(StockUnit::valueOf),
    )
}

fun TransactionSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = TransactionEntity(
    id = id,
    type = com.homebudget.app.domain.model.TransactionType.valueOf(type),
    amount = amount,
    accountId = references.accountIdsByUid.required(accountUid, "account"),
    toAccountId = toAccountUid?.let { references.accountIdsByUid.required(it, "destination account") },
    categoryId = categoryUid?.let { references.categoryIdsByUid.required(it, "category") },
    isRefund = isRefund,
    occurredAt = occurredAt,
    note = note,
    payee = payee,
    createdAt = createdAt,
    updatedAt = updatedAt,
    billId = billUid?.let { references.billIdsByUid.required(it, "bill") },
    recurringId = recurringUid?.let { references.recurringRuleIdsByUid.required(it, "recurring rule") },
    uid = uid,
    isPrivate = isPrivate,
    recurringCycle = recurringCycle,
    paymentMethodId = paymentMethodUid?.let { references.paymentMethodIdsByUid.required(it, "payment method") },
    purposeId = purposeUid?.let { references.purposeIdsByUid.required(it, "purpose") },
)

fun BillEntity.toSnapshot(references: SnapshotReferences) = BillSnapshot(
    id = id,
    uid = uid,
    merchant = merchant,
    billDate = billDate,
    total = total,
    accountUid = accountId?.let { references.accountUidsById.required(it, "account") },
    imageFile = imageFile,
    ocrText = ocrText,
    status = status.name,
    createdAt = createdAt,
    updatedAt = updatedAt,
    isPrivate = isPrivate,
    scanned = scanned,
    receiptNumber = receiptNumber,
    keepUntil = keepUntil,
    paymentMethodUid = paymentMethodId?.let { references.paymentMethodUidsById.required(it, "payment method") },
    purposeUid = purposeId?.let { references.purposeUidsById.required(it, "purpose") },
)

fun BillSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = BillEntity(
    id = id,
    merchant = merchant,
    billDate = billDate,
    total = total,
    accountId = accountUid?.let { references.accountIdsByUid.required(it, "account") },
    imageFile = imageFile,
    ocrText = ocrText,
    status = com.homebudget.app.domain.model.BillStatus.valueOf(status),
    createdAt = createdAt,
    updatedAt = updatedAt,
    uid = uid,
    isPrivate = isPrivate,
    scanned = scanned,
    receiptNumber = receiptNumber,
    keepUntil = keepUntil,
    paymentMethodId = paymentMethodUid?.let { references.paymentMethodIdsByUid.required(it, "payment method") },
    purposeId = purposeUid?.let { references.purposeIdsByUid.required(it, "purpose") },
)

fun BillItemEntity.toSnapshot(references: SnapshotReferences) = BillItemSnapshot(
    id = id,
    uid = uid,
    billUid = references.billUidsById.required(billId, "bill"),
    position = position,
    description = description,
    amount = amount,
    categoryUid = categoryId?.let { references.categoryUidsById.required(it, "category") },
    included = included,
    quantityMilli = quantityMilli,
    unit = unit,
    systemAdded = systemAdded,
    stockItemUid = stockItemId?.let { references.stockItemUidsById.required(it, "stock item") },
    stockPicked = stockPicked,
    packMilli = packMilli,
    packUnit = packUnit?.name,
)

fun BillItemSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = BillItemEntity(
    id = id,
    billId = references.billIdsByUid.required(billUid, "bill"),
    position = position,
    description = description,
    amount = amount,
    categoryId = categoryUid?.let { references.categoryIdsByUid.required(it, "category") },
    included = included,
    uid = uid,
    quantityMilli = quantityMilli,
    unit = unit,
    systemAdded = systemAdded,
    stockItemId = stockItemUid?.let { references.stockItemIdsByUid[it] },
    // A dropped link must not turn into "Not a stock item" (picked without an item).
    stockPicked = stockPicked && (stockItemUid == null || references.stockItemIdsByUid[stockItemUid] != null),
    packMilli = packMilli,
    packUnit = packUnit?.let(StockUnit::valueOf),
)

fun BudgetEntity.toSnapshot(references: SnapshotReferences) = BudgetSnapshot(
    id = id,
    uid = uid,
    month = month,
    categoryUid = categoryId?.let { references.categoryUidsById.required(it, "category") },
    limitAmount = limitAmount,
    isPrivate = isPrivate,
)

fun BudgetSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = BudgetEntity(
    id = id,
    month = month,
    categoryId = categoryUid?.let { references.categoryIdsByUid.required(it, "category") },
    limitAmount = limitAmount,
    uid = uid,
    isPrivate = isPrivate,
)

fun RecurringRuleEntity.toSnapshot() = RecurringRuleSnapshot(
    id = id,
    uid = uid,
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
    executionMode = executionMode.name,
    trackedFromCycle = trackedFromCycle,
    deletedAt = deletedAt,
    endCycle = endCycle,
)

fun RecurringRuleSnapshot.toEntity(id: Long = this.id) = RecurringRuleEntity(
    id = id,
    uid = uid,
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
    executionMode = ExecutionMode.valueOf(executionMode),
    trackedFromCycle = trackedFromCycle,
    deletedAt = deletedAt,
    endCycle = endCycle,
)

fun RecurringRuleVersionEntity.toSnapshot(references: SnapshotReferences) = RecurringRuleVersionSnapshot(
    id = id,
    uid = uid,
    ruleUid = references.recurringRuleUidsById.required(ruleId, "recurring rule"),
    effectiveFromCycle = effectiveFromCycle,
    anchorCycle = anchorCycle,
    type = type.name,
    amountMode = amountMode.name,
    amount = amount,
    accountUid = references.accountUidsById.required(accountId, "account"),
    toAccountUid = toAccountId?.let { references.accountUidsById.required(it, "destination account") },
    categoryUid = categoryId?.let { references.categoryUidsById.required(it, "category") },
    isRefund = isRefund,
    note = note,
    payee = payee,
    frequency = frequency.name,
    interval = interval,
    startAt = startAt,
    billOffsetDays = billOffsetDays,
    createdAt = createdAt,
    cardPaymentType = cardPaymentType?.name,
    reminderDays = reminderDays,
)

fun RecurringRuleVersionSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = RecurringRuleVersionEntity(
    id = id,
    uid = uid,
    ruleId = references.recurringRuleIdsByUid.required(ruleUid, "recurring rule"),
    effectiveFromCycle = effectiveFromCycle,
    anchorCycle = anchorCycle,
    type = com.homebudget.app.domain.model.TransactionType.valueOf(type),
    amountMode = AmountMode.valueOf(amountMode),
    amount = amount,
    accountId = references.accountIdsByUid.required(accountUid, "account"),
    toAccountId = toAccountUid?.let { references.accountIdsByUid.required(it, "destination account") },
    categoryId = categoryUid?.let { references.categoryIdsByUid.required(it, "category") },
    isRefund = isRefund,
    note = note,
    payee = payee,
    frequency = com.homebudget.app.domain.model.Frequency.valueOf(frequency),
    interval = interval,
    startAt = startAt,
    billOffsetDays = billOffsetDays,
    createdAt = createdAt,
    cardPaymentType = cardPaymentType?.let(CardPaymentType::valueOf),
    reminderDays = reminderDays,
)

fun RecurringCycleEntity.toSnapshot(references: SnapshotReferences) = RecurringCycleSnapshot(
    id = id,
    uid = uid,
    ruleUid = references.recurringRuleUidsById.required(ruleId, "recurring rule"),
    cycle = cycle,
    state = state.name,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun RecurringCycleSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = RecurringCycleEntity(
    id = id,
    uid = uid,
    ruleId = references.recurringRuleIdsByUid.required(ruleUid, "recurring rule"),
    cycle = cycle,
    state = CycleState.valueOf(state),
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun RecurringPauseEntity.toSnapshot(references: SnapshotReferences) = RecurringPauseSnapshot(
    id = id,
    uid = uid,
    ruleUid = references.recurringRuleUidsById.required(ruleId, "recurring rule"),
    fromCycle = fromCycle,
    toCycle = toCycle,
    pausedAt = pausedAt,
    resumedAt = resumedAt,
)

fun RecurringPauseSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = RecurringPauseEntity(
    id = id,
    uid = uid,
    ruleId = references.recurringRuleIdsByUid.required(ruleUid, "recurring rule"),
    fromCycle = fromCycle,
    toCycle = toCycle,
    pausedAt = pausedAt,
    resumedAt = resumedAt,
)

fun RecurringRuleMemberEntity.toSnapshot() = RecurringRuleMemberSnapshot(uid, ruleUid, personUid, isPrivate)

fun RecurringRuleMemberSnapshot.toEntity(id: Long = 0) = RecurringRuleMemberEntity(id, uid, ruleUid, personUid, isPrivate)

/**
 * A format 1 History snapshot as the input of `LegacyRuleMapping` (D3.3). Ids come from [references]; the pause
 * instant of a paused rule is the snapshot's [LegacyRecurringRuleSnapshot.updatedAt].
 */
fun LegacyRecurringRuleSnapshot.toLegacyRule(references: LocalEntityReferences) = LegacyRule(
    type = com.homebudget.app.domain.model.TransactionType.valueOf(type),
    amount = amount,
    accountId = references.accountIdsByUid.required(accountUid, "account"),
    toAccountId = toAccountUid?.let { references.accountIdsByUid.required(it, "destination account") },
    categoryId = categoryUid?.let { references.categoryIdsByUid.required(it, "category") },
    isRefund = isRefund,
    note = note,
    payee = payee,
    frequency = com.homebudget.app.domain.model.Frequency.valueOf(frequency),
    interval = interval,
    startAt = FloatingTime.fromStored(startAt),
    postedCount = postedCount,
    active = active,
    amountChanges = amountChanges,
    updatedAt = updatedAt,
)

fun ItemRuleEntity.toSnapshot(references: SnapshotReferences) = ItemRuleSnapshot(
    key = key,
    uid = uid,
    categoryUid = references.categoryUidsById.required(categoryId, "category"),
    useCount = useCount,
    updatedAt = updatedAt,
)

fun ItemRuleSnapshot.toEntity(references: LocalEntityReferences) = ItemRuleEntity(
    key = key,
    categoryId = references.categoryIdsByUid.required(categoryUid, "category"),
    useCount = useCount,
    updatedAt = updatedAt,
    uid = uid,
)

fun MonthLockEntity.toSnapshot() = MonthLockSnapshot(
    month = month,
    closedAt = closedAt,
    closedBy = closedBy,
)

fun MonthLockSnapshot.toEntity() = MonthLockEntity(
    month = month,
    closedAt = closedAt,
    closedBy = closedBy,
)

fun MemberEntity.toSnapshot() = MemberSnapshot(
    memberId = memberId,
    email = email,
    name = name,
    role = role,
    active = active,
    appVersionCode = appVersionCode,
    appVersionName = appVersionName,
    syncFormat = syncFormat,
    lastSeenAt = lastSeenAt,
)

fun MemberSnapshot.toEntity() = MemberEntity(
    memberId = memberId,
    email = email,
    name = name,
    role = role,
    active = active,
    appVersionCode = appVersionCode,
    appVersionName = appVersionName,
    syncFormat = syncFormat,
    lastSeenAt = lastSeenAt,
)

fun FamilyPersonEntity.toSnapshot() = FamilyPersonSnapshot(uid, name, active, createdAt, updatedAt, sortOrder)

/** [currentSortOrder] is the member's place now, kept when the version is older than member order. */
fun FamilyPersonSnapshot.toEntity(id: Long = 0, currentSortOrder: Int = 0) =
    FamilyPersonEntity(id, name, active, createdAt, updatedAt, uid, sortOrder ?: currentSortOrder)

fun FamilyTagEntity.toSnapshot() = FamilyTagSnapshot(uid, name, active, createdAt, updatedAt)

fun FamilyTagSnapshot.toEntity(id: Long = 0) = FamilyTagEntity(id, name, active, createdAt, updatedAt, uid)

fun FamilyTagMemberEntity.toSnapshot() = FamilyTagMemberSnapshot(uid, tagUid, personUid, createdAt)

fun FamilyTagMemberSnapshot.toEntity(id: Long = 0) = FamilyTagMemberEntity(id, tagUid, personUid, createdAt, uid)

fun TransactionMemberEntity.toSnapshot() =
    TransactionMemberSnapshot(uid, transactionUid, personUid, shareAmount, isPrivate)

fun TransactionMemberSnapshot.toEntity(id: Long = 0) =
    TransactionMemberEntity(id, transactionUid, personUid, shareAmount, isPrivate, uid)

/** [zone] turns [InvestmentValueEntity.recordedAt] into the value's local date; the repository passes its Clock's zone. */
fun InvestmentValueEntity.toDomain(zone: java.time.ZoneId = java.time.ZoneId.systemDefault()) = InvestmentValue(
    accountId, valueMinor, recordedAt,
    java.time.Instant.ofEpochMilli(recordedAt).atZone(zone).toLocalDate(),
)

fun InvestmentValueEntity.toSnapshot(references: SnapshotReferences) = InvestmentValueSnapshot(
    id = id,
    uid = uid,
    accountUid = references.accountUidsById.required(accountId, "account"),
    valueMinor = valueMinor,
    recordedAt = recordedAt,
    isPrivate = isPrivate,
)

fun InvestmentValueSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = InvestmentValueEntity(
    id = id,
    accountId = references.accountIdsByUid.required(accountUid, "account"),
    valueMinor = valueMinor,
    recordedAt = recordedAt,
    isPrivate = isPrivate,
    uid = uid,
)

fun InventoryItemEntity.toSnapshot(references: SnapshotReferences) = StockItemSnapshot(
    id = id,
    uid = uid,
    name = name,
    nameKey = nameKey,
    unit = unit.name,
    packMilli = packMilli,
    packUnit = packUnit?.name,
    categoryUid = categoryId?.let { references.categoryUidsById.required(it, "category") },
    lowStockMilli = lowStockMilli,
    keepDays = keepDays,
    note = note,
    verified = verified,
    active = active,
    mergedIntoUid = mergedInto?.let { references.stockItemUidsById.required(it, "stock item") },
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/** A category or item that no longer exists becomes no link, as their delete rule (SET NULL) does. */
fun StockItemSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = InventoryItemEntity(
    id = id,
    uid = uid,
    name = name,
    nameKey = nameKey,
    unit = StockUnit.valueOf(unit),
    packMilli = packMilli,
    packUnit = packUnit?.let(StockUnit::valueOf),
    categoryId = categoryUid?.let { references.categoryIdsByUid[it] },
    lowStockMilli = lowStockMilli,
    keepDays = keepDays,
    note = note,
    verified = verified,
    active = active,
    mergedInto = mergedIntoUid?.let { references.stockItemIdsByUid[it] },
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun ShoppingItemEntity.toSnapshot(references: SnapshotReferences) = ShoppingItemSnapshot(
    id = id,
    uid = uid,
    name = name,
    quantityMilli = quantityMilli,
    unit = unit?.name,
    priority = priority.name,
    categoryUid = categoryId?.let { references.categoryUidsById.required(it, "category") },
    buyBy = buyBy,
    stockItemUid = stockItemId?.let { references.stockItemUidsById.required(it, "stock item") },
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun ShoppingItemSnapshot.toEntity(
    references: LocalEntityReferences,
    id: Long = this.id,
) = ShoppingItemEntity(
    id = id,
    uid = uid,
    name = name,
    quantityMilli = quantityMilli,
    unit = unit?.let(StockUnit::valueOf),
    priority = ShoppingPriority.valueOf(priority),
    categoryId = categoryUid?.let { references.categoryIdsByUid[it] },
    buyBy = buyBy,
    stockItemId = stockItemUid?.let { references.stockItemIdsByUid[it] },
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/** [links] must be this method's links (stored ones, or the ones being written). */
fun PaymentMethodEntity.toSnapshot(
    references: SnapshotReferences,
    links: List<PaymentMethodAccountEntity>,
) = PaymentMethodSnapshot(
    id = id,
    uid = uid,
    name = name,
    type = type.name,
    active = active,
    sortOrder = sortOrder,
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
    accountUids = links.map { references.accountUidsById.required(it.accountId, "account") }.sorted(),
    defaultAccountUids = links.filter { it.isDefault }
        .map { references.accountUidsById.required(it.accountId, "account") }.sorted(),
)

fun PaymentMethodSnapshot.toEntity(id: Long = this.id) = PaymentMethodEntity(
    id = id,
    uid = uid,
    name = name,
    type = PaymentMethodType.valueOf(type),
    active = active,
    sortOrder = sortOrder,
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/**
 * Link rows of this snapshot for method [methodId]; ids come from [keepIdsByAccountId] (0 = new). An account that
 * no longer exists has no link.
 */
fun PaymentMethodSnapshot.linkEntities(
    references: LocalEntityReferences,
    methodId: Long,
    keepIdsByAccountId: Map<Long, Long> = emptyMap(),
) = accountUids.mapNotNull { accountUid ->
    references.accountIdsByUid[accountUid]?.let { accountId ->
        PaymentMethodAccountEntity(
            id = keepIdsByAccountId[accountId] ?: 0,
            methodId = methodId,
            accountId = accountId,
            isDefault = accountUid in defaultAccountUids,
        )
    }
}

fun PurposeEntity.toSnapshot() = PurposeSnapshot(id, uid, name, active, isPrivate, createdAt, updatedAt)

fun PurposeSnapshot.toEntity(id: Long = this.id) = PurposeEntity(
    id = id,
    uid = uid,
    name = name,
    active = active,
    isPrivate = isPrivate,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun VoucherEntity.toSnapshot() = VoucherSnapshot(
    id = id, uid = uid, name = name, merchant = merchant, valueMinor = valueMinor, validFrom = validFrom,
    expiresOn = expiresOn, state = state.name, usedOn = usedOn, archived = archived, note = note,
    isPrivate = isPrivate, createdAt = createdAt, updatedAt = updatedAt,
)

fun VoucherSnapshot.toEntity(id: Long = this.id) = VoucherEntity(
    id = id, uid = uid, name = name, merchant = merchant, valueMinor = valueMinor, validFrom = validFrom,
    expiresOn = expiresOn, state = VoucherState.valueOf(state), usedOn = usedOn, archived = archived, note = note,
    isPrivate = isPrivate, createdAt = createdAt, updatedAt = updatedAt,
)

fun RewardProgramEntity.toSnapshot() = RewardProgramSnapshot(
    id = id, uid = uid, name = name, points = points, pointsAsOf = pointsAsOf, expiresOn = expiresOn,
    active = active, note = note, isPrivate = isPrivate, createdAt = createdAt, updatedAt = updatedAt,
)

fun RewardProgramSnapshot.toEntity(id: Long = this.id) = RewardProgramEntity(
    id = id, uid = uid, name = name, points = points, pointsAsOf = pointsAsOf, expiresOn = expiresOn,
    active = active, note = note, isPrivate = isPrivate, createdAt = createdAt, updatedAt = updatedAt,
)

private fun <K, V : Any> Map<K, V>.required(key: K, type: String): V =
    get(key) ?: error("Missing $type reference for snapshot")

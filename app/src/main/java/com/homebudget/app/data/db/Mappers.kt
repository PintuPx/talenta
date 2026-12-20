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
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.investment.InvestmentValue
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.LegacyRule
import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Floating local time <-> stored epoch seconds. UTC is used only as a fixed reference, never converted. */
object FloatingTime {
    fun toStored(t: LocalDateTime): Long = t.toEpochSecond(ZoneOffset.UTC)
    fun fromStored(s: Long): LocalDateTime = LocalDateTime.ofEpochSecond(s, 0, ZoneOffset.UTC)
}

fun YearMonth.toStoredMonth(): Int = year * 100 + monthValue
fun Int.toYearMonth(): YearMonth = YearMonth.of(this / 100, this % 100)

/**
 * [defaultPaymentAccountId] is the id of [AccountEntity.defaultPaymentAccountUid]; the repository looks it up
 * (the column stores a uid, not an id). A credit card always has [CardDetails] (all fields null for cards that
 * existed before v7); every other type has none.
 */
fun AccountEntity.toDomain(defaultPaymentAccountId: Long? = null) = Account(
    id, name, type, openingBalance, includeInTotal, archived, sortOrder,
    card = if (type == AccountType.CREDIT_CARD) cardDetails(defaultPaymentAccountId) else null,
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

fun CategoryEntity.toDomain() = Category(id, name, kind, iconKey, colorArgb, sortOrder, active, parentId)

/** [lines] are the stored expense lines of this transaction (v6); empty for one group. */
fun TransactionEntity.toDomain(lines: List<ExpenseLineEntity> = emptyList()) = Transaction(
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
    lines = lines.sortedWith(compareBy({ it.position }, { it.id })).map { it.toDomain() },
    recurringCycle = recurringCycle,
)

fun TransactionWithLinesRow.toDomain() = transaction.toDomain(lines)

fun ExpenseLineEntity.toDomain() = ExpenseLine(
    id = id, uid = uid, item = item, categoryId = categoryId, amount = amount,
    quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded,
)

/** Stored row for line [position] of transaction [transactionId]. */
fun ExpenseLine.toEntity(transactionId: Long, position: Int) = ExpenseLineEntity(
    id = id, transactionId = transactionId, position = position, item = item, categoryId = categoryId,
    amount = amount, quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded, uid = uid,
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
)

fun BudgetEntity.toDomain() = BudgetLimit(id, month.toYearMonth(), categoryId, limitAmount)

fun BillEntity.toDomain() = Bill(
    id = id, merchant = merchant, billDate = FloatingTime.fromStored(billDate), total = total, accountId = accountId,
    imageFile = imageFile, ocrText = ocrText, status = status, createdAt = createdAt, updatedAt = updatedAt,
    scanned = scanned, receiptNumber = receiptNumber, keepUntil = keepUntil?.let(FloatingTime::fromStored),
)

fun Bill.toEntity() = BillEntity(
    id = id, merchant = merchant, billDate = FloatingTime.toStored(billDate), total = total, accountId = accountId,
    imageFile = imageFile, ocrText = ocrText, status = status, createdAt = createdAt, updatedAt = updatedAt,
    scanned = scanned, receiptNumber = receiptNumber, keepUntil = keepUntil?.let(FloatingTime::toStored),
)

fun BillItemEntity.toDomain() = BillItem(
    id, billId, position, description, amount, categoryId, included,
    quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded,
)

fun BillItem.toEntity() = BillItemEntity(
    id, billId, position, description, amount, categoryId, included,
    quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded,
)

fun BudgetLimit.toEntity() = BudgetEntity(id, month.toStoredMonth(), categoryId, limit)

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
)

data class LocalEntityReferences(
    val accountIdsByUid: Map<String, Long> = emptyMap(),
    val categoryIdsByUid: Map<String, Long> = emptyMap(),
    val billIdsByUid: Map<String, Long> = emptyMap(),
    val recurringRuleIdsByUid: Map<String, Long> = emptyMap(),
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
    lines = lines.sortedWith(compareBy({ it.position }, { it.id })).map {
        ExpenseLineSnapshot(
            id = it.id, uid = it.uid, position = it.position, item = it.item,
            categoryUid = references.categoryUidsById.required(it.categoryId, "line category"),
            amount = it.amount, quantityMilli = it.quantityMilli, unit = it.unit, systemAdded = it.systemAdded,
        )
    },
)

/** Line rows of this snapshot for transaction [transactionId]; ids come from [keepIdsByUid] (0 = new). */
fun TransactionSnapshot.lineEntities(
    references: LocalEntityReferences,
    transactionId: Long,
    keepIdsByUid: Map<String, Long> = emptyMap(),
) = lines.sortedBy { it.position }.mapIndexed { index, line ->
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

fun FamilyPersonEntity.toSnapshot() = FamilyPersonSnapshot(uid, name, active, createdAt, updatedAt)

fun FamilyPersonSnapshot.toEntity(id: Long = 0) = FamilyPersonEntity(id, name, active, createdAt, updatedAt, uid)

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

private fun <K, V : Any> Map<K, V>.required(key: K, type: String): V =
    get(key) ?: error("Missing $type reference for snapshot")

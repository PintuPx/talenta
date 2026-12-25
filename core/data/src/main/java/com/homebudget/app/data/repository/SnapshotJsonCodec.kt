package com.homebudget.app.data.repository

import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.BudgetEntity
import com.homebudget.app.data.db.CategoryEntity
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FamilyPersonEntity
import com.homebudget.app.data.db.FamilyTagEntity
import com.homebudget.app.data.db.FamilyTagMemberEntity
import com.homebudget.app.data.db.ItemRuleEntity
import com.homebudget.app.data.db.InvestmentValueEntity
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.PaymentMethodEntity
import com.homebudget.app.data.db.PaymentMethodWithAccounts
import com.homebudget.app.data.db.PurposeEntity
import com.homebudget.app.data.db.RewardProgramEntity
import com.homebudget.app.data.db.ShoppingItemEntity
import com.homebudget.app.data.db.MemberEntity
import com.homebudget.app.data.db.MonthLockEntity
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.RecurringPauseEntity
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleMemberEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.SnapshotReferences
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.db.TransactionMemberEntity
import com.homebudget.app.data.db.TransactionWithLines
import com.homebudget.app.data.db.VoucherEntity
import com.homebudget.app.data.db.toSnapshot
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SnapshotJsonCodec @Inject constructor(
    private val db: AppDatabase,
) {
    private val json = Json { encodeDefaults = true }

    suspend fun encode(entity: Any): String {
        // A stored transaction's snapshot always carries its stored lines (v6), so a delete, space
        // move or approval never records the expense without them.
        val lines = when (entity) {
            is TransactionEntity -> storedLines(entity.id)
            is TransactionWithLines -> entity.lines
            else -> emptyList()
        }
        val references = referencesFor(entity, lines)
        return when (entity) {
            is AccountEntity -> json.encodeToString(entity.toSnapshot())
            is CategoryEntity -> json.encodeToString(entity.toSnapshot(references))
            is TransactionEntity -> json.encodeToString(entity.toSnapshot(references, lines))
            is TransactionWithLines -> json.encodeToString(entity.transaction.toSnapshot(references, lines))
            is BillEntity -> json.encodeToString(entity.toSnapshot(references))
            is BillItemEntity -> json.encodeToString(entity.toSnapshot(references))
            is BudgetEntity -> json.encodeToString(entity.toSnapshot(references))
            // Repeating rule (v7): header, versions, cycle records, pauses and people are separate History entities.
            is RecurringRuleEntity -> json.encodeToString(entity.toSnapshot())
            is RecurringRuleVersionEntity -> json.encodeToString(entity.toSnapshot(references))
            is RecurringCycleEntity -> json.encodeToString(entity.toSnapshot(references))
            is RecurringPauseEntity -> json.encodeToString(entity.toSnapshot(references))
            is RecurringRuleMemberEntity -> json.encodeToString(entity.toSnapshot())
            is ItemRuleEntity -> json.encodeToString(entity.toSnapshot(references))
            is MonthLockEntity -> json.encodeToString(entity.toSnapshot())
            is MemberEntity -> json.encodeToString(entity.toSnapshot())
            is FamilyPersonEntity -> json.encodeToString(entity.toSnapshot())
            is FamilyTagEntity -> json.encodeToString(entity.toSnapshot())
            is FamilyTagMemberEntity -> json.encodeToString(entity.toSnapshot())
            is TransactionMemberEntity -> json.encodeToString(entity.toSnapshot())
            is InvestmentValueEntity -> json.encodeToString(entity.toSnapshot(references))
            is InventoryItemEntity -> json.encodeToString(entity.toSnapshot(references))
            is ShoppingItemEntity -> json.encodeToString(entity.toSnapshot(references))
            // As for transactions: a stored method carries its stored links, a changing one the links being written.
            is PaymentMethodEntity ->
                json.encodeToString(entity.toSnapshot(references, db.paymentMethodDao().getLinksForMethod(entity.id)))
            is PaymentMethodWithAccounts -> json.encodeToString(entity.method.toSnapshot(references, entity.links))
            is PurposeEntity -> json.encodeToString(entity.toSnapshot())
            is VoucherEntity -> json.encodeToString(entity.toSnapshot())
            is RewardProgramEntity -> json.encodeToString(entity.toSnapshot())
            else -> throw IllegalArgumentException("Unsupported versioned entity")
        }
    }

    /**
     * Returns the stored snapshot of the row identified by [entityType]/[uid], or null when the row is
     * not visible to these lookups. A missing row can be a legitimate state: for example a
     * transaction_member whose transaction is not stored yet (no transaction FK, so allocations can be
     * written before an approved or restored transaction). Callers decide how to handle null; this
     * function never throws for a missing row.
     */
    suspend fun current(entityType: String, uid: String): String? {
        val row: Any? = when (entityType) {
            "account" -> db.accountDao().getByUid(uid)
            "category" -> db.categoryDao().getByUid(uid)
            "transaction" -> db.transactionDao().getByUid(uid)
            "bill" -> db.billDao().getByUid(uid)
            "bill_item" -> db.billDao().getItemByUid(uid)
            "budget" -> db.budgetDao().getByUid(uid)
            RepeatingHistoryTypes.RULE -> db.recurringDao().getByUid(uid)
            RepeatingHistoryTypes.VERSION -> db.recurringDao().getVersionByUid(uid)
            RepeatingHistoryTypes.CYCLE -> db.recurringDao().getCycleByUid(uid)
            RepeatingHistoryTypes.PAUSE -> db.recurringDao().getPauseByUid(uid)
            RepeatingHistoryTypes.MEMBER -> db.recurringDao().getMemberByUid(uid)
            "item_rule" -> db.itemRuleDao().getByUid(uid)
            "month_lock" -> uid.toIntOrNull()?.let { db.monthLockDao().getByMonth(it) }
            "member" -> db.memberDao().getById(uid)
            "family_person" -> db.familyAllocationDao().getPerson(uid)
            "family_tag" -> db.familyAllocationDao().getTag(uid)
            "family_tag_member" -> db.familyAllocationDao().getTagMember(uid)
            "transaction_member" -> db.familyAllocationDao().getTransactionMember(uid)
            "investment_value" -> db.investmentValueDao().getByUid(uid)
            "stock_item" -> db.stockDao().getItemByUid(uid)
            "shopping_item" -> db.shoppingDao().getByUid(uid)
            "payment_method" -> db.paymentMethodDao().getByUid(uid)
            "purpose" -> db.purposeDao().getByUid(uid)
            "voucher" -> db.voucherDao().getByUid(uid)
            "reward_program" -> db.rewardProgramDao().getByUid(uid)
            else -> throw IllegalArgumentException("Unsupported versioned entity type")
        }
        // A stored row is encoded as a changing one is.
        return row?.let { encode(it) }
    }

    private suspend fun storedLines(transactionId: Long) =
        if (transactionId == 0L) emptyList() else db.expenseLineDao().getForTransaction(transactionId)

    /** The references of [entity], with the bills and stock items it (or one of its [lines]) points to. */
    private suspend fun referencesFor(entity: Any, lines: List<ExpenseLineEntity>): SnapshotReferences =
        when (entity) {
            is TransactionEntity -> references(entity.billId, lines.map { it.stockItemId })
            is TransactionWithLines -> references(entity.transaction.billId, lines.map { it.stockItemId })
            is BillItemEntity -> references(entity.billId, listOf(entity.stockItemId))
            is InventoryItemEntity -> references(stockItemIds = listOf(entity.mergedInto))
            is ShoppingItemEntity -> references(stockItemIds = listOf(entity.stockItemId))
            else -> references()
        }

    /**
     * Small lists are read whole. Bills and stock items grow without end, so only those asked for are read, by
     * id and in either space. A missing one is left out, and the mapper fails on it.
     */
    private suspend fun references(billId: Long? = null, stockItemIds: List<Long?> = emptyList()): SnapshotReferences {
        val accounts = db.accountDao().getAll()
        val categories = db.categoryDao().getAll()
        val bill = billId?.let { db.billDao().getById(it) }
        val recurring = db.recurringDao().getAll()
        val stockItems = stockItemIds.filterNotNull().distinct().mapNotNull { db.stockDao().getItemById(it) }
        return SnapshotReferences(
            accountUidsById = accounts.associate { it.id to it.uid },
            categoryUidsById = categories.associate { it.id to it.uid },
            billUidsById = listOfNotNull(bill).associate { it.id to it.uid },
            recurringRuleUidsById = recurring.associate { it.id to it.uid },
            stockItemUidsById = stockItems.associate { it.id to it.uid },
            paymentMethodUidsById = db.paymentMethodDao().getAll().associate { it.id to it.uid },
            purposeUidsById = db.purposeDao().getAll().associate { it.id to it.uid },
        )
    }
}

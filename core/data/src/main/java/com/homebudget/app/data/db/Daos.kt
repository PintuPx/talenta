package com.homebudget.app.data.db

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY archived ASC, sort_order ASC, id ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE is_private = :privateSpace ORDER BY archived ASC, sort_order ASC, id ASC")
    fun observeInSpace(privateSpace: Boolean): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY id")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: Long): AccountEntity?

    @Query("SELECT * FROM accounts WHERE id = :id AND is_private = :privateSpace")
    suspend fun getByIdInSpace(id: Long, privateSpace: Boolean): AccountEntity?

    @Insert
    suspend fun insert(entity: AccountEntity): Long

    @Insert
    suspend fun insertAll(entities: List<AccountEntity>)

    @Update
    suspend fun update(entity: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM accounts")
    suspend fun nextSortOrder(): Int

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM accounts WHERE is_private = :privateSpace")
    suspend fun nextSortOrderInSpace(privateSpace: Boolean): Int

    @Query("DELETE FROM accounts")
    suspend fun deleteAll()

    @Query("UPDATE accounts SET is_private = 1 WHERE is_private = 0")
    suspend fun makeSharedPrivate()
}

@Dao
interface InvestmentValueDao {
    @Query(
        """
        SELECT v.* FROM investment_values v
        JOIN accounts a ON a.id = v.account_id AND a.is_private = v.is_private
        WHERE v.is_private = :privateSpace
          AND NOT EXISTS (
              SELECT 1 FROM investment_values newer
              WHERE newer.account_id = v.account_id AND newer.is_private = v.is_private
                AND (newer.recorded_at > v.recorded_at OR (newer.recorded_at = v.recorded_at AND newer.id > v.id))
          )
        ORDER BY v.account_id
        """
    )
    fun observeLatestInSpace(privateSpace: Boolean): Flow<List<InvestmentValueEntity>>

    @Query(
        "SELECT * FROM investment_values WHERE account_id = :accountId AND is_private = :privateSpace " +
            "ORDER BY recorded_at DESC, id DESC LIMIT 1",
    )
    suspend fun getLatest(accountId: Long, privateSpace: Boolean): InvestmentValueEntity?

    @Query("SELECT * FROM investment_values")
    suspend fun getAll(): List<InvestmentValueEntity>

    @Query("SELECT * FROM investment_values WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): InvestmentValueEntity?

    @Query(
        "SELECT v.* FROM investment_values v JOIN accounts a ON a.id = v.account_id",
    )
    suspend fun getAllForBackup(): List<InvestmentValueEntity>

    @Insert
    suspend fun insert(value: InvestmentValueEntity): Long

    @Insert
    suspend fun insertAll(values: List<InvestmentValueEntity>)

    @Update
    suspend fun update(value: InvestmentValueEntity)

    @Query("DELETE FROM investment_values WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM investment_values")
    suspend fun deleteAll()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY kind ASC, active DESC, sort_order ASC, id ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY id")
    suspend fun getAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getById(id: Long): CategoryEntity?

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insert(entity: CategoryEntity): Long

    @Insert
    suspend fun insertAll(entities: List<CategoryEntity>)

    @Update
    suspend fun update(entity: CategoryEntity)

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM categories WHERE kind = :kind")
    suspend fun nextSortOrder(kind: String): Int

    @Query("SELECT COUNT(*) FROM categories WHERE parent_id = :id")
    suspend fun countChildren(id: Long): Int

    /** Active and inactive categories of one kind under one main group (null = the main groups). */
    @Query("SELECT * FROM categories WHERE kind = :kind AND parent_id IS :parentId ORDER BY sort_order ASC, id ASC")
    suspend fun getSiblings(kind: String, parentId: Long?): List<CategoryEntity>

    /** Groups first: deleting a main group that still has groups would violate the foreign key. */
    @Query("DELETE FROM categories WHERE parent_id IS NOT NULL")
    suspend fun deleteGroups()

    @Query("DELETE FROM categories")
    suspend fun deleteAll()

    /** v8: the rule of the 7 to 8 migration, for restoring a backup older than Track stock. */
    @Query(
        "UPDATE categories SET track_stock = 1 WHERE id = (SELECT id FROM categories " +
            "WHERE kind = 'EXPENSE' AND name = :groceriesName AND parent_id IS NULL ORDER BY id LIMIT 1)"
    )
    suspend fun markGroceriesTrackStock(groceriesName: String)
}

@Dao
interface TransactionDao {
    @Query(
        """SELECT occurred_at FROM transactions
           WHERE is_private = :privateSpace AND type = 'TRANSFER' AND account_id = :sourceId AND to_account_id = :cardId
             AND amount = :amount AND occurred_at >= :from AND occurred_at <= :to
           ORDER BY occurred_at DESC, id DESC LIMIT 1""",
    )
    suspend fun latestTransferBetween(
        sourceId: Long, cardId: Long, amount: Long, from: Long, to: Long, privateSpace: Boolean,
    ): Long?

    @Query("SELECT * FROM transactions")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE is_private = :privateSpace")
    fun observeInSpace(privateSpace: Boolean): Flow<List<TransactionEntity>>

    /** As [observeInSpace], with each transaction's expense lines read in the same transaction (v6). */
    @Transaction
    @Query("SELECT * FROM transactions WHERE is_private = :privateSpace")
    fun observeInSpaceWithLines(privateSpace: Boolean): Flow<List<TransactionWithLinesRow>>

    /** Group picker usage: an expense's own group and each of its item lines' groups (v6) count as a use. */
    @Query(
        """
        SELECT categoryId, MAX(usedAt) AS lastUsed, COUNT(*) AS uses FROM (
            SELECT category_id AS categoryId, occurred_at AS usedAt FROM transactions
            WHERE is_private = :isPrivate AND category_id IS NOT NULL
            UNION ALL
            SELECT l.category_id AS categoryId, t.occurred_at AS usedAt
            FROM expense_lines l JOIN transactions t ON t.id = l.transaction_id
            WHERE t.is_private = :isPrivate
        ) GROUP BY categoryId
        """
    )
    fun observeCategoryUsage(isPrivate: Boolean): Flow<List<CategoryUsageRow>>

    @Query(
        """
        SELECT (
            SELECT TRIM(t2.payee)
            FROM transactions t2
            WHERE LOWER(TRIM(t2.payee)) = LOWER(TRIM(t.payee))
            ORDER BY t2.occurred_at DESC, t2.id DESC
            LIMIT 1
        )
        FROM transactions t
        WHERE TRIM(t.payee) != ''
        GROUP BY LOWER(TRIM(t.payee))
        ORDER BY COUNT(*) DESC, MAX(t.occurred_at) DESC, MIN(t.id) ASC
        """
    )
    fun observePayees(): Flow<List<String>>

    @Query(
        """
        SELECT (
            SELECT TRIM(t2.payee)
            FROM transactions t2
            WHERE LOWER(TRIM(t2.payee)) = LOWER(TRIM(t.payee))
              AND t2.is_private = :privateSpace
            ORDER BY t2.occurred_at DESC, t2.id DESC
            LIMIT 1
        )
        FROM transactions t
        WHERE TRIM(t.payee) != '' AND t.is_private = :privateSpace
        GROUP BY LOWER(TRIM(t.payee))
        ORDER BY COUNT(*) DESC, MAX(t.occurred_at) DESC, MIN(t.id) ASC
        """
    )
    fun observePayeesInSpace(privateSpace: Boolean): Flow<List<String>>

    @Query("SELECT * FROM transactions ORDER BY id")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE occurred_at >= :start AND occurred_at < :end")
    fun observeBetween(start: Long, end: Long): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE is_private = :privateSpace AND occurred_at >= :start AND occurred_at < :end")
    fun observeBetweenInSpace(start: Long, end: Long, privateSpace: Boolean): Flow<List<TransactionEntity>>

    @Transaction
    @Query("SELECT * FROM transactions WHERE is_private = :privateSpace AND occurred_at >= :start AND occurred_at < :end")
    fun observeBetweenInSpaceWithLines(start: Long, end: Long, privateSpace: Boolean): Flow<List<TransactionWithLinesRow>>

    /** Which version of each transaction of the range is stored now; far cheaper than reading the entries. */
    @Query(
        "SELECT id, updated_at, amount FROM transactions " +
            "WHERE is_private = :privateSpace AND occurred_at >= :start AND occurred_at < :end"
    )
    suspend fun getStampsInSpace(start: Long, end: Long, privateSpace: Boolean): List<EntryStampRow>

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE is_private = :privateSpace AND occurred_at >= :start AND occurred_at < :end)")
    fun observeAnyBetweenInSpace(start: Long, end: Long, privateSpace: Boolean): Flow<Boolean>

    @Query("SELECT * FROM transactions ORDER BY occurred_at DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE is_private = :privateSpace ORDER BY occurred_at DESC, id DESC LIMIT :limit")
    fun observeRecentInSpace(limit: Int, privateSpace: Boolean): Flow<List<TransactionEntity>>

    @Transaction
    @Query("SELECT * FROM transactions WHERE is_private = :privateSpace ORDER BY occurred_at DESC, id DESC LIMIT :limit")
    fun observeRecentInSpaceWithLines(limit: Int, privateSpace: Boolean): Flow<List<TransactionWithLinesRow>>

    /**
     * Filtered list of one space. Null filter arguments mean "any". [query] matches note, payee, category or main
     * group name, or an expense line's item name, category name or main group name; it is part of a LIKE pattern
     * with `\` as the escape character. Sort keys: 0 = newest first, 1 = oldest first, 2 = largest amount,
     * 3 = smallest amount.
     */
    @Query(
        """
        SELECT t.* FROM transactions t
        LEFT JOIN categories c ON c.id = t.category_id
        WHERE t.is_private = :privateSpace
          AND (:start IS NULL OR t.occurred_at >= :start)
          AND (:end IS NULL OR t.occurred_at < :end)
          AND (:type IS NULL OR t.type = :type)
          AND (:accountId IS NULL OR t.account_id = :accountId OR t.to_account_id = :accountId)
          AND (:categoryId IS NULL OR t.category_id = :categoryId OR c.parent_id = :categoryId
               OR EXISTS (SELECT 1 FROM expense_lines l LEFT JOIN categories lc ON lc.id = l.category_id
                          WHERE l.transaction_id = t.id AND (l.category_id = :categoryId OR lc.parent_id = :categoryId)))
          AND (:query = '' OR t.note LIKE '%' || :query || '%' ESCAPE '\' OR t.payee LIKE '%' || :query || '%' ESCAPE '\'
               OR c.name LIKE '%' || :query || '%' ESCAPE '\'
               OR EXISTS (SELECT 1 FROM categories p WHERE p.id = c.parent_id AND p.name LIKE '%' || :query || '%' ESCAPE '\')
               OR EXISTS (SELECT 1 FROM expense_lines l LEFT JOIN categories lc ON lc.id = l.category_id
                          LEFT JOIN categories lp ON lp.id = lc.parent_id
                          WHERE l.transaction_id = t.id
                            AND (l.item LIKE '%' || :query || '%' ESCAPE '\' OR lc.name LIKE '%' || :query || '%' ESCAPE '\'
                                 OR lp.name LIKE '%' || :query || '%' ESCAPE '\')))
        ORDER BY
          CASE WHEN :sort = 0 THEN t.occurred_at END DESC,
          CASE WHEN :sort = 1 THEN t.occurred_at END ASC,
          CASE WHEN :sort = 2 THEN t.amount END DESC,
          CASE WHEN :sort = 3 THEN t.amount END ASC,
          t.id DESC
        """
    )
    @Transaction
    fun observeFilteredInSpace(
        start: Long?,
        end: Long?,
        type: String?,
        accountId: Long?,
        categoryId: Long?,
        query: String,
        sort: Int,
        privateSpace: Boolean,
    ): Flow<List<TransactionWithLinesRow>>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE id = :id AND is_private = :privateSpace")
    suspend fun getByIdInSpace(id: Long, privateSpace: Boolean): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): TransactionEntity?

    /** Both spaces. The caller keeps [uids] within SQLite's limit for one statement. */
    @Query("SELECT * FROM transactions WHERE uid IN (:uids) ORDER BY id")
    suspend fun getByUids(uids: List<String>): List<TransactionEntity>

    @Insert
    suspend fun insert(entity: TransactionEntity): Long

    @Insert
    suspend fun insertAll(entities: List<TransactionEntity>)

    @Update
    suspend fun update(entity: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE account_id = :accountId OR to_account_id = :accountId")
    suspend fun countForAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE is_private = :privateSpace AND (account_id = :accountId OR to_account_id = :accountId)")
    suspend fun countForAccountInSpace(accountId: Long, privateSpace: Boolean): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE account_id = :accountId AND is_private = :privateSpace AND type != 'TRANSFER'")
    suspend fun countNonTransferForAccountInSpace(accountId: Long, privateSpace: Boolean): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE category_id = :categoryId")
    suspend fun countForCategory(categoryId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE category_id = :categoryId AND is_private = :privateSpace")
    suspend fun countForCategoryInSpace(categoryId: Long, privateSpace: Boolean): Int

    @Query("SELECT * FROM transactions WHERE bill_id = :billId ORDER BY id")
    suspend fun getForBill(billId: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE bill_id = :billId AND is_private = :privateSpace ORDER BY id")
    suspend fun getForBillInSpace(billId: Long, privateSpace: Boolean): List<TransactionEntity>

    @Query("DELETE FROM transactions WHERE bill_id = :billId")
    suspend fun deleteForBill(billId: Long): Int

    @Query("DELETE FROM transactions WHERE bill_id = :billId AND is_private = :privateSpace")
    suspend fun deleteForBillInSpace(billId: Long, privateSpace: Boolean): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE recurring_id = :ruleId")
    suspend fun countForRecurring(ruleId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE recurring_id = :ruleId AND is_private = :privateSpace")
    suspend fun countForRecurringInSpace(ruleId: Long, privateSpace: Boolean): Int

    /** v7: the transaction saved for cycle [cycle] of rule [ruleId] (at most one: unique index), any space. */
    @Query("SELECT * FROM transactions WHERE recurring_id = :ruleId AND recurring_cycle = :cycle LIMIT 1")
    suspend fun getForRecurringCycle(ruleId: Long, cycle: Int): TransactionEntity?

    /** v7: every transaction linked to a rule of [privateSpace] (with or without a cycle), for the calendar's links. */
    @Query(
        "SELECT id, recurring_id, recurring_cycle, occurred_at, amount FROM transactions " +
            "WHERE recurring_id IS NOT NULL AND is_private = :privateSpace ORDER BY recurring_id, recurring_cycle, id"
    )
    fun observeRecurringLinksInSpace(privateSpace: Boolean): Flow<List<RecurringLinkRow>>

    @Query(
        "SELECT id, recurring_id, recurring_cycle, occurred_at, amount FROM transactions " +
            "WHERE recurring_id = :ruleId AND is_private = :privateSpace ORDER BY recurring_cycle, id"
    )
    suspend fun getRecurringLinksForRuleInSpace(ruleId: Long, privateSpace: Boolean): List<RecurringLinkRow>

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()

    @Query("UPDATE transactions SET is_private = 1 WHERE is_private = 0")
    suspend fun makeSharedPrivate()
}

/** v7: a transaction's link to a repeating rule; [recurringCycle] is null for entries added before v7. */
data class RecurringLinkRow(
    val id: Long,
    @ColumnInfo(name = "recurring_id") val recurringId: Long,
    @ColumnInfo(name = "recurring_cycle") val recurringCycle: Int?,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    val amount: Long,
)

/** Description of the line the bill review difference button added before 0.4.0. */
private const val OLD_DIFFERENCE_LINE_TEXT = "Tax / other charges"

@Dao
interface BillDao {
    @Query("SELECT * FROM bills ORDER BY bill_date DESC, id DESC")
    fun observeAll(): Flow<List<BillEntity>>

    @Query("SELECT * FROM bills WHERE is_private = :privateSpace ORDER BY bill_date DESC, id DESC")
    fun observeAllInSpace(privateSpace: Boolean): Flow<List<BillEntity>>

    @Query("SELECT * FROM bills ORDER BY id")
    suspend fun getAll(): List<BillEntity>

    @Query("SELECT * FROM bills WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): BillEntity?

    @Query("SELECT * FROM bills WHERE id = :id")
    suspend fun getById(id: Long): BillEntity?

    @Query("SELECT * FROM bills WHERE id = :id AND is_private = :privateSpace")
    suspend fun getByIdInSpace(id: Long, privateSpace: Boolean): BillEntity?

    @Query("SELECT * FROM bills WHERE id = :id")
    fun observeById(id: Long): Flow<BillEntity?>

    @Query("SELECT * FROM bills WHERE id = :id AND is_private = :privateSpace")
    fun observeByIdInSpace(id: Long, privateSpace: Boolean): Flow<BillEntity?>

    @Insert
    suspend fun insert(entity: BillEntity): Long

    @Insert
    suspend fun insertAll(entities: List<BillEntity>)

    @Update
    suspend fun update(entity: BillEntity)

    @Query("DELETE FROM bills WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM bills")
    suspend fun deleteAll()

    @Query("UPDATE bills SET is_private = 1 WHERE is_private = 0")
    suspend fun makeSharedPrivate()

    @Query("SELECT * FROM bill_items WHERE bill_id = :billId ORDER BY position, id")
    suspend fun getItems(billId: Long): List<BillItemEntity>

    @Query(
        "SELECT i.* FROM bill_items i INNER JOIN bills b ON b.id = i.bill_id " +
            "WHERE i.bill_id = :billId AND b.is_private = :privateSpace ORDER BY i.position, i.id"
    )
    suspend fun getItemsInSpace(billId: Long, privateSpace: Boolean): List<BillItemEntity>

    /** Lines of every bill in both spaces, posted or not, left-out lines included. */
    @Query("SELECT COUNT(*) FROM bill_items WHERE category_id = :categoryId")
    suspend fun countItemsForCategory(categoryId: Long): Int

    @Query("SELECT * FROM bill_items ORDER BY bill_id, position, id")
    suspend fun getAllItems(): List<BillItemEntity>

    @Query("SELECT * FROM bill_items WHERE uid = :uid LIMIT 1")
    suspend fun getItemByUid(uid: String): BillItemEntity?

    /** The caller keeps [ids] within SQLite's limit for one statement. */
    @Query("SELECT * FROM bills WHERE id IN (:ids) ORDER BY id")
    suspend fun getByIds(ids: List<Long>): List<BillEntity>

    /** As [getAllItems] for some bills. The caller keeps [billIds] within SQLite's limit for one statement. */
    @Query("SELECT * FROM bill_items WHERE bill_id IN (:billIds) ORDER BY bill_id, position, id")
    suspend fun getItemsForBills(billIds: List<Long>): List<BillItemEntity>

    /**
     * Lines that may match Change past entries; the caller decides by the line's key. [pattern] is a LIKE
     * pattern of the key's words with `\` as the escape character. LIKE folds ASCII capitals only, and stops at
     * a zero character. So every line with U+0130 (304) or U+212A (8490), which Kotlin lowercases to the ASCII
     * letters i and k, or with a zero character is returned too.
     */
    @Query(
        """
        SELECT i.* FROM bill_items i INNER JOIN bills b ON b.id = i.bill_id
        WHERE b.is_private = :privateSpace AND b.status = 'POSTED'
          AND (:excludeBillId IS NULL OR b.id != :excludeBillId)
          AND i.included = 1 AND i.system_added = 0 AND i.category_id IS NOT :categoryId
          AND (i.description LIKE :pattern ESCAPE '\' OR instr(i.description, char(304)) > 0
               OR instr(i.description, char(8490)) > 0 OR instr(CAST(i.description AS BLOB), x'00') > 0)
        ORDER BY i.bill_id, i.position, i.id
        """
    )
    suspend fun getPastCategoryCandidates(
        privateSpace: Boolean,
        categoryId: Long,
        excludeBillId: Long?,
        pattern: String,
    ): List<BillItemEntity>

    @Insert
    suspend fun insertItems(items: List<BillItemEntity>)

    @Insert
    suspend fun insertItem(item: BillItemEntity): Long

    @Update
    suspend fun updateItem(item: BillItemEntity)

    @Query("DELETE FROM bill_items WHERE bill_id = :billId")
    suspend fun deleteItems(billId: Long)

    @Query("DELETE FROM bill_items WHERE id = :itemId")
    suspend fun deleteItem(itemId: Long)

    @Query(
        "DELETE FROM bill_items WHERE bill_id = :billId AND bill_id IN " +
            "(SELECT id FROM bills WHERE is_private = :privateSpace)"
    )
    suspend fun deleteItemsInSpace(billId: Long, privateSpace: Boolean)

    @Query("DELETE FROM bill_items")
    suspend fun deleteAllItems()

    @Query("SELECT COUNT(*) FROM bills WHERE account_id = :accountId")
    suspend fun countForAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM bills WHERE account_id = :accountId AND is_private = :privateSpace")
    suspend fun countForAccountInSpace(accountId: Long, privateSpace: Boolean): Int

    /**
     * Included lines of approved bills and item lines of expenses (v6), for item price trends.
     * Missed item lines (system_added) are not items, so they are left out. So are the difference lines
     * bill review added before 0.4.0, which have no flag: they are known by the app's own text
     * ([OLD_DIFFERENCE_LINE_TEXT]) with no quantity and no unit, which that button never set. A line the
     * user gave a quantity or unit stays. Bill lines only: expense item lines came after the button.
     * The lines themselves and every total are unchanged.
     */
    @Query(
        """
        SELECT i.description AS description, i.amount AS amount, b.bill_date AS bill_date, b.merchant AS merchant,
               i.quantity_milli AS quantity_milli, i.unit AS unit, b.id AS bill_id, NULL AS transaction_id
        FROM bill_items i JOIN bills b ON b.id = i.bill_id
        WHERE b.status = 'POSTED' AND i.included = 1 AND i.amount > 0 AND i.system_added = 0 AND b.is_private = :privateSpace
          AND NOT (i.description = '$OLD_DIFFERENCE_LINE_TEXT' AND i.quantity_milli IS NULL AND i.unit IS NULL)
        UNION ALL
        SELECT l.item AS description, l.amount AS amount, t.occurred_at AS bill_date, t.payee AS merchant,
               l.quantity_milli AS quantity_milli, l.unit AS unit, NULL AS bill_id, t.id AS transaction_id
        FROM expense_lines l JOIN transactions t ON t.id = l.transaction_id
        WHERE t.type = 'EXPENSE' AND t.is_refund = 0 AND l.amount > 0 AND l.system_added = 0
          AND t.is_private = :privateSpace
        """
    )
    fun observePurchasedLinesInSpace(privateSpace: Boolean): Flow<List<PurchasedLineRow>>
}

data class CategoryUsageRow(val categoryId: Long, val lastUsed: Long, val uses: Int)

data class EntryStampRow(val id: Long, @ColumnInfo(name = "updated_at") val updatedAt: Long, val amount: Long)

/** A transaction read together with its expense lines (v6); see [TransactionDao.observeInSpaceWithLines]. */
data class TransactionWithLinesRow(
    @Embedded val transaction: TransactionEntity,
    @Relation(parentColumn = "id", entityColumn = "transaction_id")
    val lines: List<ExpenseLineEntity>,
)

data class PurchasedLineRow(
    val description: String,
    val amount: Long,
    @androidx.room.ColumnInfo(name = "bill_date") val billDate: Long,
    val merchant: String,
    @androidx.room.ColumnInfo(name = "quantity_milli") val quantityMilli: Long? = null,
    val unit: String? = null,
    /** Set for a bill line; null for an expense line. */
    @androidx.room.ColumnInfo(name = "bill_id") val billId: Long? = null,
    /** Set for an expense line; null for a bill line. */
    @androidx.room.ColumnInfo(name = "transaction_id") val transactionId: Long? = null,
)

@Dao
interface ItemRuleDao {
    @Query("SELECT * FROM item_rules")
    suspend fun getAll(): List<ItemRuleEntity>

    @Query("SELECT * FROM item_rules WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): ItemRuleEntity?

    @Query("SELECT * FROM item_rules WHERE `key` = :key")
    suspend fun get(key: String): ItemRuleEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ItemRuleEntity)

    @Query("DELETE FROM item_rules WHERE `key` = :key")
    suspend fun delete(key: String)

    @Insert
    suspend fun insertAll(entities: List<ItemRuleEntity>)

    @Query("DELETE FROM item_rules")
    suspend fun deleteAll()
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE month = :month")
    fun observeForMonth(month: Int): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets WHERE month = :month AND is_private = :privateSpace")
    fun observeForMonthInSpace(month: Int, privateSpace: Boolean): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets WHERE month = :month")
    suspend fun getForMonth(month: Int): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE month = :month AND is_private = :privateSpace")
    suspend fun getForMonthInSpace(month: Int, privateSpace: Boolean): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE id = :id")
    suspend fun getById(id: Long): BudgetEntity?

    @Query("SELECT * FROM budgets WHERE id = :id AND is_private = :privateSpace")
    suspend fun getByIdInSpace(id: Long, privateSpace: Boolean): BudgetEntity?

    /** The latest month before [month] that has any budget, or null. */
    @Query("SELECT MAX(month) FROM budgets WHERE month < :month")
    fun observeLatestMonthBefore(month: Int): Flow<Int?>

    @Query("SELECT MAX(month) FROM budgets WHERE month < :month AND is_private = :privateSpace")
    fun observeLatestMonthBeforeInSpace(month: Int, privateSpace: Boolean): Flow<Int?>

    @Insert
    suspend fun insert(entity: BudgetEntity): Long

    @Update
    suspend fun update(entity: BudgetEntity)

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM budgets ORDER BY id")
    suspend fun getAll(): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): BudgetEntity?

    @Insert
    suspend fun insertAll(entities: List<BudgetEntity>)

    @Query("DELETE FROM budgets")
    suspend fun deleteAll()

    @Query("UPDATE budgets SET is_private = 1 WHERE is_private = 0")
    suspend fun makeSharedPrivate()

    /** Budgets of every month in BOTH spaces that point at the category (the kind-switch check, row 219). */
    @Query("SELECT COUNT(*) FROM budgets WHERE category_id = :categoryId")
    suspend fun countForCategory(categoryId: Long): Int
}

/**
 * v7 storage of repeating transactions: the rule header, its versions, cycle records, pauses and people.
 * Deleting a rule row cascades to its versions, cycles, pauses and members (foreign keys). Space: a version, cycle
 * or pause follows its rule's `is_private` (joins below); members carry their own copy of the flag.
 */
@Dao
interface RecurringDao {
    // ---- rules (header) ----
    @Query("SELECT * FROM recurring_rules ORDER BY id")
    fun observeAll(): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_rules WHERE is_private = :privateSpace ORDER BY id")
    fun observeAllInSpace(privateSpace: Boolean): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_rules WHERE id = :id AND is_private = :privateSpace")
    fun observeByIdInSpace(id: Long, privateSpace: Boolean): Flow<RecurringRuleEntity?>

    @Query("SELECT * FROM recurring_rules ORDER BY id")
    suspend fun getAll(): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_rules WHERE is_private = :privateSpace ORDER BY id")
    suspend fun getAllInSpace(privateSpace: Boolean): List<RecurringRuleEntity>

    /** Rules that are not deleted (deleted_at null), in one space. */
    @Query("SELECT * FROM recurring_rules WHERE deleted_at IS NULL AND is_private = :privateSpace ORDER BY id")
    suspend fun getLiveInSpace(privateSpace: Boolean): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_rules WHERE id = :id")
    suspend fun getById(id: Long): RecurringRuleEntity?

    @Query("SELECT * FROM recurring_rules WHERE id = :id AND is_private = :privateSpace")
    suspend fun getByIdInSpace(id: Long, privateSpace: Boolean): RecurringRuleEntity?

    @Query("SELECT * FROM recurring_rules WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): RecurringRuleEntity?

    /** Live rules in either space (the one-time upgrade notice, M050-22). */
    @Query("SELECT COUNT(*) FROM recurring_rules WHERE deleted_at IS NULL")
    suspend fun countLive(): Int

    @Insert
    suspend fun insert(entity: RecurringRuleEntity): Long

    @Insert
    suspend fun insertAll(entities: List<RecurringRuleEntity>)

    @Update
    suspend fun update(entity: RecurringRuleEntity)

    @Query("DELETE FROM recurring_rules WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM recurring_rules")
    suspend fun deleteAll()

    @Query("UPDATE recurring_rules SET is_private = 1 WHERE is_private = 0")
    suspend fun makeSharedPrivate()

    // ---- versions ----
    @Query(
        "SELECT v.* FROM recurring_rule_versions v JOIN recurring_rules r ON r.id = v.rule_id " +
            "WHERE r.is_private = :privateSpace ORDER BY v.rule_id, v.effective_from_cycle"
    )
    fun observeVersionsInSpace(privateSpace: Boolean): Flow<List<RecurringRuleVersionEntity>>

    @Query("SELECT * FROM recurring_rule_versions ORDER BY rule_id, effective_from_cycle")
    suspend fun getAllVersions(): List<RecurringRuleVersionEntity>

    @Query("SELECT * FROM recurring_rule_versions WHERE rule_id = :ruleId ORDER BY effective_from_cycle")
    suspend fun getVersions(ruleId: Long): List<RecurringRuleVersionEntity>

    @Query("SELECT * FROM recurring_rule_versions WHERE uid = :uid LIMIT 1")
    suspend fun getVersionByUid(uid: String): RecurringRuleVersionEntity?

    /** Every version, of every rule of [privateSpace], that uses [accountId] as account or destination (Investment type change, Q-A1). */
    @Query(
        "SELECT v.* FROM recurring_rule_versions v JOIN recurring_rules r ON r.id = v.rule_id " +
            "WHERE r.is_private = :privateSpace AND (v.account_id = :accountId OR v.to_account_id = :accountId) " +
            "ORDER BY v.rule_id, v.effective_from_cycle"
    )
    suspend fun getVersionsForAccountInSpace(accountId: Long, privateSpace: Boolean): List<RecurringRuleVersionEntity>

    @Insert
    suspend fun insertVersion(entity: RecurringRuleVersionEntity): Long

    @Insert
    suspend fun insertVersions(entities: List<RecurringRuleVersionEntity>)

    @Update
    suspend fun updateVersion(entity: RecurringRuleVersionEntity)

    @Query("DELETE FROM recurring_rule_versions WHERE id = :id")
    suspend fun deleteVersion(id: Long)

    /**
     * Rules (deleted ones too) of [privateSpace] with at least one version that uses [accountId]; the account count
     * over ALL versions (an old version still refers to the account, and the foreign key is RESTRICT).
     */
    @Query(
        "SELECT COUNT(DISTINCT v.rule_id) FROM recurring_rule_versions v JOIN recurring_rules r ON r.id = v.rule_id " +
            "WHERE r.is_private = :privateSpace AND (v.account_id = :accountId OR v.to_account_id = :accountId)"
    )
    suspend fun countForAccountInSpace(accountId: Long, privateSpace: Boolean): Int

    @Query(
        "SELECT COUNT(DISTINCT rule_id) FROM recurring_rule_versions WHERE account_id = :accountId OR to_account_id = :accountId"
    )
    suspend fun countForAccount(accountId: Long): Int

    /** Same count over ALL versions for a category. */
    @Query(
        "SELECT COUNT(DISTINCT v.rule_id) FROM recurring_rule_versions v JOIN recurring_rules r ON r.id = v.rule_id " +
            "WHERE r.is_private = :privateSpace AND v.category_id = :categoryId"
    )
    suspend fun countForCategoryInSpace(categoryId: Long, privateSpace: Boolean): Int

    @Query("SELECT COUNT(DISTINCT rule_id) FROM recurring_rule_versions WHERE category_id = :categoryId")
    suspend fun countForCategory(categoryId: Long): Int

    // ---- cycle records (SKIPPED, RECORDED, KEPT) ----
    @Query(
        "SELECT c.* FROM recurring_cycles c JOIN recurring_rules r ON r.id = c.rule_id " +
            "WHERE r.is_private = :privateSpace ORDER BY c.rule_id, c.cycle"
    )
    fun observeCyclesInSpace(privateSpace: Boolean): Flow<List<RecurringCycleEntity>>

    @Query("SELECT * FROM recurring_cycles ORDER BY rule_id, cycle")
    suspend fun getAllCycles(): List<RecurringCycleEntity>

    @Query("SELECT * FROM recurring_cycles WHERE rule_id = :ruleId ORDER BY cycle")
    suspend fun getCycles(ruleId: Long): List<RecurringCycleEntity>

    @Query("SELECT * FROM recurring_cycles WHERE rule_id = :ruleId AND cycle = :cycle LIMIT 1")
    suspend fun getCycle(ruleId: Long, cycle: Int): RecurringCycleEntity?

    @Query("SELECT * FROM recurring_cycles WHERE uid = :uid LIMIT 1")
    suspend fun getCycleByUid(uid: String): RecurringCycleEntity?

    /** Aborts on a second record for the same (rule, cycle): the unique index is the last guard. */
    @Insert
    suspend fun insertCycle(entity: RecurringCycleEntity): Long

    @Insert
    suspend fun insertCycles(entities: List<RecurringCycleEntity>)

    @Update
    suspend fun updateCycle(entity: RecurringCycleEntity)

    @Query("DELETE FROM recurring_cycles WHERE id = :id")
    suspend fun deleteCycle(id: Long)

    // ---- pauses ----
    @Query(
        "SELECT p.* FROM recurring_pauses p JOIN recurring_rules r ON r.id = p.rule_id " +
            "WHERE r.is_private = :privateSpace ORDER BY p.rule_id, p.from_cycle, p.id"
    )
    fun observePausesInSpace(privateSpace: Boolean): Flow<List<RecurringPauseEntity>>

    @Query("SELECT * FROM recurring_pauses ORDER BY rule_id, from_cycle, id")
    suspend fun getAllPauses(): List<RecurringPauseEntity>

    @Query("SELECT * FROM recurring_pauses WHERE rule_id = :ruleId ORDER BY from_cycle, id")
    suspend fun getPauses(ruleId: Long): List<RecurringPauseEntity>

    /** The open pause (to_cycle null) of a rule; at most one exists. */
    @Query("SELECT * FROM recurring_pauses WHERE rule_id = :ruleId AND to_cycle IS NULL ORDER BY id DESC LIMIT 1")
    suspend fun getOpenPause(ruleId: Long): RecurringPauseEntity?

    @Query("SELECT * FROM recurring_pauses WHERE uid = :uid LIMIT 1")
    suspend fun getPauseByUid(uid: String): RecurringPauseEntity?

    @Insert
    suspend fun insertPause(entity: RecurringPauseEntity): Long

    @Insert
    suspend fun insertPauses(entities: List<RecurringPauseEntity>)

    @Update
    suspend fun updatePause(entity: RecurringPauseEntity)

    @Query("DELETE FROM recurring_pauses WHERE id = :id")
    suspend fun deletePause(id: Long)

    // ---- people (per rule) ----
    @Query("SELECT * FROM recurring_rule_members WHERE is_private = :privateSpace ORDER BY rule_uid, person_uid")
    fun observeMembersInSpace(privateSpace: Boolean): Flow<List<RecurringRuleMemberEntity>>

    @Query("SELECT * FROM recurring_rule_members ORDER BY rule_uid, person_uid")
    suspend fun getAllMembers(): List<RecurringRuleMemberEntity>

    @Query("SELECT * FROM recurring_rule_members WHERE rule_uid = :ruleUid ORDER BY person_uid")
    suspend fun getMembers(ruleUid: String): List<RecurringRuleMemberEntity>

    /** Every rule membership of a person (Make inactive removes them all, History records each). */
    @Query("SELECT * FROM recurring_rule_members WHERE person_uid = :personUid ORDER BY rule_uid")
    suspend fun getMembersForPerson(personUid: String): List<RecurringRuleMemberEntity>

    @Query("SELECT * FROM recurring_rule_members WHERE uid = :uid LIMIT 1")
    suspend fun getMemberByUid(uid: String): RecurringRuleMemberEntity?

    /** Live rules of [privateSpace] that have [personUid] among their people (row 223: the Make inactive dialog sentence). */
    @Query(
        "SELECT COUNT(DISTINCT r.id) FROM recurring_rules r JOIN recurring_rule_members m ON m.rule_uid = r.uid " +
            "WHERE r.deleted_at IS NULL AND r.is_private = :privateSpace AND m.person_uid = :personUid"
    )
    suspend fun countLiveRulesForPersonInSpace(personUid: String, privateSpace: Boolean): Int

    @Insert
    suspend fun insertMember(entity: RecurringRuleMemberEntity): Long

    @Insert
    suspend fun insertMembers(entities: List<RecurringRuleMemberEntity>)

    @Query("DELETE FROM recurring_rule_members WHERE id = :id")
    suspend fun deleteMember(id: Long)

    @Query("DELETE FROM recurring_rule_members")
    suspend fun deleteAllMembers()

    @Query("UPDATE recurring_rule_members SET is_private = 1 WHERE is_private = 0")
    suspend fun makeMembersSharedPrivate()
}

/** Stored time as epoch millis; the same rule as normalizeEpochMillis (old rows hold seconds). */
internal const val HISTORY_TIME =
    "(CASE WHEN created_at >= 1 AND created_at < 100000000000 THEN created_at * 1000 ELSE created_at END)"

/** A stored version without its snapshot. */
data class HistoryVersionKey(
    val id: Long,
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "entity_uid") val entityUid: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

data class HistoryAuthor(
    @ColumnInfo(name = "author_id") val authorId: String,
    @ColumnInfo(name = "author_name") val authorName: String,
)

@Dao
interface EntityVersionDao {
    @Query("SELECT * FROM entity_versions ORDER BY id")
    suspend fun getAll(): List<EntityVersionEntity>

    @Query("SELECT * FROM entity_versions WHERE status = 'PENDING' AND is_private = 0 ORDER BY created_at ASC, id ASC")
    fun observePendingShared(): Flow<List<EntityVersionEntity>>

    @Query(
        "SELECT * FROM entity_versions WHERE entity_type = :entityType AND entity_uid = :entityUid " +
            "AND status = 'PENDING' AND is_private = 0 ORDER BY created_at ASC, id ASC"
    )
    suspend fun getPendingForEntity(entityType: String, entityUid: String): List<EntityVersionEntity>

    @Query(
        "SELECT * FROM entity_versions WHERE entity_type = :entityType AND entity_uid = :entityUid " +
            "AND kind != 'MERGED_REQUEST' AND is_private = :privateSpace " +
            "ORDER BY version DESC, id DESC"
    )
    fun observeForEntityInSpace(entityType: String, entityUid: String, privateSpace: Boolean): Flow<List<EntityVersionEntity>>

    @Query("SELECT * FROM entity_versions WHERE kind != 'MERGED_REQUEST' ORDER BY created_at DESC, id DESC")
    fun observeAll(): Flow<List<EntityVersionEntity>>

    /** One page of History, newest first by corrected time; [beforeAt] and [beforeId] are the last row already read. */
    @Query(
        "SELECT * FROM entity_versions WHERE is_private = :privateSpace AND kind != 'MERGED_REQUEST' " +
            "AND (:allTypes OR entity_type IN (:types)) AND (:authorId IS NULL OR author_id = :authorId) " +
            "AND (:startAt IS NULL OR " + HISTORY_TIME + " >= :startAt) " +
            "AND (:endAt IS NULL OR " + HISTORY_TIME + " < :endAt) " +
            "AND (:beforeAt IS NULL OR " + HISTORY_TIME + " < :beforeAt " +
            "OR (" + HISTORY_TIME + " = :beforeAt AND id < :beforeId)) " +
            "ORDER BY " + HISTORY_TIME + " DESC, id DESC LIMIT :limit"
    )
    suspend fun historyPage(
        privateSpace: Boolean,
        allTypes: Boolean,
        types: List<String>,
        authorId: String?,
        startAt: Long?,
        endAt: Long?,
        beforeAt: Long?,
        beforeId: Long?,
        limit: Int,
    ): List<EntityVersionEntity>

    @Query(
        "SELECT id, entity_type, entity_uid, created_at FROM entity_versions WHERE is_private = :privateSpace " +
            "AND kind != 'MERGED_REQUEST' AND entity_type IN (:types) AND entity_uid IN (:uids)"
    )
    suspend fun historyKeys(privateSpace: Boolean, types: List<String>, uids: List<String>): List<HistoryVersionKey>

    @Query("SELECT * FROM entity_versions WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<EntityVersionEntity>

    /** Authors with a version in the space, each with the name of their newest one. */
    @Query(
        "SELECT author_id, author_name FROM entity_versions WHERE id IN (" +
            "SELECT MAX(id) FROM entity_versions WHERE is_private = :privateSpace AND kind != 'MERGED_REQUEST' " +
            "GROUP BY author_id) ORDER BY author_name COLLATE NOCASE, author_id"
    )
    fun observeHistoryAuthors(privateSpace: Boolean): Flow<List<HistoryAuthor>>

    /** Only a signal that something was written: it emits again after every write, even with the same count. */
    @Query("SELECT COUNT(*) FROM entity_versions")
    fun observeHistoryWrites(): Flow<Int>

    @Query(
        "SELECT * FROM entity_versions WHERE entity_type = :entityType AND entity_uid = :entityUid " +
            "AND status = 'APPROVED' AND is_private = 0 AND kind != 'MERGED_REQUEST' " +
            "ORDER BY version DESC, id DESC LIMIT 1"
    )
    suspend fun latestApproved(entityType: String, entityUid: String): EntityVersionEntity?

    @Query(
        "SELECT * FROM entity_versions WHERE entity_type = :entityType AND entity_uid = :entityUid " +
            "AND status = 'APPROVED' AND is_private = :isPrivate AND kind != 'MERGED_REQUEST' " +
            "ORDER BY version DESC, id DESC LIMIT 1"
    )
    suspend fun latestApprovedForSpace(entityType: String, entityUid: String, isPrivate: Boolean): EntityVersionEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM entity_versions WHERE event_uid = :eventUid)")
    suspend fun hasEventUid(eventUid: String): Boolean

    /** True when any version of one of [types], of any status and space, holds [fragment] in its snapshot. */
    @Query("SELECT EXISTS(SELECT 1 FROM entity_versions WHERE entity_type IN (:types) AND instr(snapshot, :fragment) > 0)")
    suspend fun isNamedInSnapshots(types: List<String>, fragment: String): Boolean

    @Query("DELETE FROM entity_versions WHERE bulk_id = :bulkId AND status = 'PENDING'")
    suspend fun deletePendingBulk(bulkId: String): Int

    @Query("SELECT * FROM entity_versions WHERE bulk_id = :bulkId ORDER BY id")
    suspend fun getForBulk(bulkId: String): List<EntityVersionEntity>

    @Query(
        "SELECT * FROM entity_versions WHERE entity_type = :entityType AND entity_uid = :entityUid " +
            "AND version = :version AND status = 'APPROVED' AND is_private = 0 " +
            "AND kind != 'MERGED_REQUEST' ORDER BY id DESC LIMIT 1"
    )
    suspend fun approvedVersion(entityType: String, entityUid: String, version: Int): EntityVersionEntity?

    @Query(
        "SELECT COALESCE(MAX(version), 0) FROM entity_versions WHERE entity_type = :entityType " +
            "AND entity_uid = :entityUid AND status = 'APPROVED' AND is_private = 0 " +
            "AND kind != 'MERGED_REQUEST'"
    )
    suspend fun maxApprovedVersion(entityType: String, entityUid: String): Int

    @Insert
    suspend fun insert(entity: EntityVersionEntity): Long

    @Insert
    suspend fun insertAll(entities: List<EntityVersionEntity>)

    @Update
    suspend fun update(entity: EntityVersionEntity)

    @Query("DELETE FROM entity_versions")
    suspend fun deleteAll()
}

@Dao
interface MonthLockDao {
    @Query("SELECT * FROM month_locks ORDER BY month DESC")
    fun observeAll(): Flow<List<MonthLockEntity>>

    @Query("SELECT * FROM month_locks ORDER BY month DESC")
    suspend fun getAll(): List<MonthLockEntity>

    @Query("SELECT * FROM month_locks WHERE month = :month")
    suspend fun getByMonth(month: Int): MonthLockEntity?

    @Insert
    suspend fun insert(entity: MonthLockEntity)

    @Insert
    suspend fun insertAll(entities: List<MonthLockEntity>)

    @Update
    suspend fun update(entity: MonthLockEntity)

    @Query("DELETE FROM month_locks WHERE month = :month")
    suspend fun delete(month: Int)

    @Query("DELETE FROM month_locks")
    suspend fun deleteAll()
}

@Dao
interface MemberDao {
    @Query("SELECT * FROM members ORDER BY name COLLATE NOCASE, member_id")
    fun observeAll(): Flow<List<MemberEntity>>

    @Query("SELECT * FROM members ORDER BY name COLLATE NOCASE, member_id")
    suspend fun getAll(): List<MemberEntity>

    @Query("SELECT * FROM members WHERE member_id = :memberId")
    suspend fun getById(memberId: String): MemberEntity?

    @Insert
    suspend fun insert(entity: MemberEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MemberEntity)

    @Insert
    suspend fun insertAll(entities: List<MemberEntity>)

    @Update
    suspend fun update(entity: MemberEntity)

    @Query("DELETE FROM members WHERE member_id = :memberId")
    suspend fun delete(memberId: String)

    @Query("DELETE FROM members")
    suspend fun deleteAll()
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state ORDER BY `key`")
    fun observeAll(): Flow<List<SyncStateEntity>>

    @Query("SELECT * FROM sync_state WHERE `key` = :key")
    suspend fun get(key: String): SyncStateEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SyncStateEntity)

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<SyncStateEntity>)

    @Query("DELETE FROM sync_state WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM sync_state")
    suspend fun deleteAll()
}

data class FamilyReportAllocationRow(
    @ColumnInfo(name = "transaction_id") val transactionId: Long,
    @ColumnInfo(name = "share_amount") val shareAmount: Long,
)

/** v8: numbers the people 0, 1, 2 ... by name without case, then uid; used by the migration and by restore. */
internal const val NUMBER_PEOPLE_BY_NAME_SQL =
    "UPDATE family_people SET sort_order = (SELECT COUNT(*) FROM family_people AS p " +
        "WHERE p.name < family_people.name COLLATE NOCASE " +
        "OR (p.name = family_people.name COLLATE NOCASE AND p.uid < family_people.uid))"

@Dao
interface FamilyAllocationDao {
    @Query(NUMBER_PEOPLE_BY_NAME_SQL)
    suspend fun numberPeopleByName()

    /** v8: the order number of a new member (last). */
    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM family_people")
    suspend fun nextPersonSortOrder(): Int

    @Query("SELECT * FROM family_people WHERE active = 1 ORDER BY sort_order, name COLLATE NOCASE, uid")
    fun observeActivePeople(): Flow<List<FamilyPersonEntity>>

    @Query("SELECT * FROM family_people ORDER BY sort_order, name COLLATE NOCASE, uid")
    fun observeAllPeople(): Flow<List<FamilyPersonEntity>>

    @Query("SELECT * FROM family_people ORDER BY sort_order, name COLLATE NOCASE, uid")
    suspend fun getPeople(): List<FamilyPersonEntity>

    @Query("SELECT * FROM family_people WHERE uid = :uid")
    suspend fun getPerson(uid: String): FamilyPersonEntity?

    @Insert
    suspend fun insertPerson(person: FamilyPersonEntity): Long

    @Insert
    suspend fun insertPeople(people: List<FamilyPersonEntity>)

    @Update
    suspend fun updatePerson(person: FamilyPersonEntity)

    @Query("SELECT * FROM family_tags WHERE active = 1 ORDER BY name COLLATE NOCASE, uid")
    fun observeActiveTags(): Flow<List<FamilyTagEntity>>

    @Query("SELECT * FROM family_tags ORDER BY name COLLATE NOCASE, uid")
    fun observeAllTags(): Flow<List<FamilyTagEntity>>

    @Query("SELECT * FROM family_tags ORDER BY name COLLATE NOCASE, uid")
    suspend fun getTags(): List<FamilyTagEntity>

    @Query("SELECT * FROM family_tags WHERE uid = :uid")
    suspend fun getTag(uid: String): FamilyTagEntity?

    @Insert
    suspend fun insertTag(tag: FamilyTagEntity): Long

    @Insert
    suspend fun insertTags(tags: List<FamilyTagEntity>)

    @Update
    suspend fun updateTag(tag: FamilyTagEntity)

    @Query("SELECT * FROM family_tag_members ORDER BY tag_uid, person_uid")
    suspend fun getTagMembers(): List<FamilyTagMemberEntity>

    @Query("SELECT * FROM family_tag_members ORDER BY tag_uid, person_uid")
    fun observeTagMembers(): Flow<List<FamilyTagMemberEntity>>

    @Query("SELECT * FROM family_tag_members WHERE tag_uid = :tagUid AND person_uid = :personUid LIMIT 1")
    suspend fun getTagMember(tagUid: String, personUid: String): FamilyTagMemberEntity?

    @Insert
    suspend fun insertTagMember(link: FamilyTagMemberEntity): Long

    @Insert
    suspend fun insertTagMembers(links: List<FamilyTagMemberEntity>)

    @Update
    suspend fun updateTagMember(link: FamilyTagMemberEntity)

    @Query("DELETE FROM family_tag_members WHERE id = :id")
    suspend fun deleteTagMember(id: Long)

    @Query("SELECT * FROM transaction_members WHERE transaction_uid = :transactionUid ORDER BY person_uid")
    suspend fun getTransactionMembers(transactionUid: String): List<TransactionMemberEntity>

    @Query(
        "SELECT tm.* FROM transaction_members tm " +
            "JOIN transactions t ON t.uid = tm.transaction_uid " +
            "WHERE tm.transaction_uid = :transactionUid AND tm.is_private = :privateSpace " +
            "AND t.is_private = :privateSpace ORDER BY tm.person_uid"
    )
    suspend fun getTransactionMembersInSpace(
        transactionUid: String,
        privateSpace: Boolean,
    ): List<TransactionMemberEntity>

    @Query("SELECT * FROM transaction_members WHERE transaction_uid = :transactionUid AND person_uid = :personUid LIMIT 1")
    suspend fun getTransactionMember(transactionUid: String, personUid: String): TransactionMemberEntity?

    @Insert
    suspend fun insertTransactionMember(share: TransactionMemberEntity): Long

    @Insert
    suspend fun insertTransactionMembers(shares: List<TransactionMemberEntity>)

    @Update
    suspend fun updateTransactionMember(share: TransactionMemberEntity)

    @Query("DELETE FROM transaction_members WHERE id = :id")
    suspend fun deleteTransactionMember(id: Long)

    @Query("SELECT * FROM family_people")
    suspend fun getAllPeopleForBackup(): List<FamilyPersonEntity>

    @Query("SELECT * FROM family_tags")
    suspend fun getAllTagsForBackup(): List<FamilyTagEntity>

    @Query("SELECT * FROM family_tag_members")
    suspend fun getAllTagMembersForBackup(): List<FamilyTagMemberEntity>

    @Query("SELECT tm.* FROM transaction_members tm JOIN transactions t ON t.uid = tm.transaction_uid")
    suspend fun getAllTransactionMembersForBackup(): List<TransactionMemberEntity>

    /** Direct lookup (no join): a share can exist briefly without its transaction row, e.g. during Undo. */
    @Query("SELECT * FROM transaction_members WHERE uid = :uid LIMIT 1")
    suspend fun getTransactionMember(uid: String): TransactionMemberEntity?

    @Query("SELECT * FROM family_tag_members WHERE uid = :uid LIMIT 1")
    suspend fun getTagMember(uid: String): FamilyTagMemberEntity?

    @Query(
        """
        SELECT t.id AS transaction_id, SUM(tm.share_amount) AS share_amount
        FROM transaction_members tm
        JOIN transactions t ON t.uid = tm.transaction_uid AND t.is_private = tm.is_private
        JOIN family_people p ON p.uid = tm.person_uid
        WHERE tm.is_private = :privateSpace AND p.uid = :personUid
          AND t.occurred_at >= :from AND t.occurred_at < :to
        GROUP BY t.id
        """
    )
    fun observePersonReportAllocations(
        personUid: String,
        privateSpace: Boolean,
        from: Long,
        to: Long,
    ): Flow<List<FamilyReportAllocationRow>>

    @Query(
        """
        SELECT t.id AS transaction_id, SUM(tm.share_amount) AS share_amount
        FROM transaction_members tm
        JOIN transactions t ON t.uid = tm.transaction_uid AND t.is_private = tm.is_private
        JOIN family_tag_members link ON link.person_uid = tm.person_uid
        JOIN family_tags tag ON tag.uid = link.tag_uid AND tag.active = 1
        WHERE tm.is_private = :privateSpace AND tag.uid = :tagUid
          AND t.occurred_at >= :from AND t.occurred_at < :to
        GROUP BY t.id
        """
    )
    fun observeTagReportAllocations(
        tagUid: String,
        privateSpace: Boolean,
        from: Long,
        to: Long,
    ): Flow<List<FamilyReportAllocationRow>>

    @Query(
        """
        SELECT t.id AS transaction_id, t.amount AS share_amount
        FROM transactions t
        WHERE t.is_private = :privateSpace
          AND t.type != 'TRANSFER'
          AND t.occurred_at >= :from AND t.occurred_at < :to
          AND NOT EXISTS (SELECT 1 FROM transaction_members tm WHERE tm.transaction_uid = t.uid)
        """
    )
    fun observeUnassignedReportAllocations(
        privateSpace: Boolean,
        from: Long,
        to: Long,
    ): Flow<List<FamilyReportAllocationRow>>

    @Query("DELETE FROM family_tag_members")
    suspend fun deleteAllTagMembers()

    @Query("DELETE FROM transaction_members")
    suspend fun deleteAllTransactionMembers()

    @Query("DELETE FROM family_tags")
    suspend fun deleteAllTags()

    @Query("DELETE FROM family_people")
    suspend fun deleteAllPeople()
}

/** v6. Item lines of expenses entered with Add items; they follow their expense's space and month. */
@Dao
interface ExpenseLineDao {
    @Query("SELECT * FROM expense_lines WHERE transaction_id = :transactionId ORDER BY position, id")
    suspend fun getForTransaction(transactionId: Long): List<ExpenseLineEntity>

    @Query("SELECT * FROM expense_lines WHERE transaction_id IN (:transactionIds) ORDER BY transaction_id, position, id")
    suspend fun getForTransactions(transactionIds: List<Long>): List<ExpenseLineEntity>

    @Query("SELECT * FROM expense_lines ORDER BY transaction_id, position, id")
    suspend fun getAll(): List<ExpenseLineEntity>

    @Query(
        "SELECT l.* FROM expense_lines l JOIN transactions t ON t.id = l.transaction_id " +
            "WHERE t.is_private = :privateSpace ORDER BY l.transaction_id, l.position, l.id",
    )
    fun observeInSpace(privateSpace: Boolean): Flow<List<ExpenseLineEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(lines: List<ExpenseLineEntity>)

    @Update
    suspend fun updateAll(lines: List<ExpenseLineEntity>)

    @Query("DELETE FROM expense_lines WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM expense_lines")
    suspend fun deleteAll()

    @Query("DELETE FROM expense_lines WHERE transaction_id = :transactionId")
    suspend fun deleteForTransaction(transactionId: Long)

    @Query("SELECT COUNT(*) FROM expense_lines WHERE category_id = :categoryId")
    suspend fun countForCategory(categoryId: Long): Int

    @Query(
        "SELECT COUNT(*) FROM expense_lines l JOIN transactions t ON t.id = l.transaction_id " +
            "WHERE l.category_id = :categoryId AND t.is_private = :privateSpace",
    )
    suspend fun countForCategoryInSpace(categoryId: Long, privateSpace: Boolean): Int
}

package com.homebudget.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import androidx.room.ColumnInfo
import com.homebudget.app.domain.inventory.StockUnit

/** A purchase that counts as stock: an expense line, or a line of an approved bill. [at] is floating local seconds. */
data class StockPurchaseRow(
    @ColumnInfo(name = "item_id") val itemId: Long,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long?,
    val unit: String?,
    @ColumnInfo(name = "pack_milli") val packMilli: Long?,
    @ColumnInfo(name = "pack_unit") val packUnit: StockUnit?,
    val at: Long,
    @ColumnInfo(name = "transaction_id") val transactionId: Long?,
    @ColumnInfo(name = "bill_id") val billId: Long?,
)

/** The one definition of purchases that count (B15.md section 3). A bill line takes its expense's date. */
private const val STOCK_PURCHASES_SQL = """
    SELECT * FROM (
        SELECT l.stock_item_id AS item_id, l.quantity_milli AS quantity_milli, l.unit AS unit,
               l.pack_milli AS pack_milli, l.pack_unit AS pack_unit, t.occurred_at AS at,
               t.id AS transaction_id, NULL AS bill_id
        FROM expense_lines l JOIN transactions t ON t.id = l.transaction_id
        WHERE l.stock_item_id IS NOT NULL AND l.system_added = 0 AND t.type = 'EXPENSE' AND t.is_refund = 0
          AND t.is_private = :privateSpace
        UNION ALL
        SELECT i.stock_item_id AS item_id, i.quantity_milli AS quantity_milli, i.unit AS unit,
               i.pack_milli AS pack_milli, i.pack_unit AS pack_unit,
               (SELECT MIN(t.occurred_at) FROM transactions t
                WHERE t.bill_id = b.id AND t.category_id = i.category_id AND t.type = 'EXPENSE'
                  AND t.is_refund = 0 AND t.is_private = b.is_private) AS at,
               NULL AS transaction_id, b.id AS bill_id
        FROM bill_items i JOIN bills b ON b.id = i.bill_id
        WHERE i.stock_item_id IS NOT NULL AND i.system_added = 0 AND i.included = 1 AND b.status = 'POSTED'
          AND b.is_private = :privateSpace
    )
    WHERE at IS NOT NULL
"""

/** v8: household stock: items, use, aliases, not-stock names and events. Later batches add queries. */
@Dao
interface StockDao {
    // ---- items ----
    @Query("SELECT * FROM inventory_items WHERE is_private = :privateSpace ORDER BY name COLLATE NOCASE, uid")
    fun observeItemsInSpace(privateSpace: Boolean): Flow<List<InventoryItemEntity>>

    @Query("SELECT * FROM inventory_items ORDER BY id")
    suspend fun getAllItems(): List<InventoryItemEntity>

    @Query("SELECT * FROM inventory_items WHERE id = :id")
    suspend fun getItemById(id: Long): InventoryItemEntity?

    @Query("SELECT * FROM inventory_items WHERE uid = :uid LIMIT 1")
    suspend fun getItemByUid(uid: String): InventoryItemEntity?

    @Insert
    suspend fun insertItem(entity: InventoryItemEntity): Long

    @Insert
    suspend fun insertItems(entities: List<InventoryItemEntity>)

    @Update
    suspend fun updateItem(entity: InventoryItemEntity)

    @Query("DELETE FROM inventory_items WHERE id = :id")
    suspend fun deleteItem(id: Long)

    @Query("DELETE FROM inventory_items")
    suspend fun deleteAllItems()

    /** Both spaces: a category's type is the same in both. */
    @Query("SELECT COUNT(*) FROM inventory_items WHERE category_id = :categoryId")
    suspend fun countItemsForCategory(categoryId: Long): Int

    /** Items with the same name key in both spaces must be merged first (unique per space). */
    @Query("UPDATE inventory_items SET is_private = 1 WHERE is_private = 0")
    suspend fun makeItemsSharedPrivate()

    // ---- use ----
    @Query("SELECT * FROM stock_use WHERE is_private = :privateSpace ORDER BY item_id, from_date")
    fun observeUseInSpace(privateSpace: Boolean): Flow<List<StockUseEntity>>

    @Query("SELECT * FROM stock_use ORDER BY id")
    suspend fun getAllUse(): List<StockUseEntity>

    @Insert
    suspend fun insertUse(entities: List<StockUseEntity>)

    @Update
    suspend fun updateUse(entity: StockUseEntity)

    @Query("DELETE FROM stock_use WHERE id = :id")
    suspend fun deleteUse(id: Long)

    @Query("DELETE FROM stock_use")
    suspend fun deleteAllUse()

    @Query("UPDATE stock_use SET is_private = 1 WHERE is_private = 0")
    suspend fun makeUseSharedPrivate()

    // ---- aliases ----
    @Query("SELECT * FROM item_aliases WHERE is_private = :privateSpace ORDER BY `key`")
    fun observeAliasesInSpace(privateSpace: Boolean): Flow<List<ItemAliasEntity>>

    @Query("SELECT * FROM item_aliases ORDER BY id")
    suspend fun getAllAliases(): List<ItemAliasEntity>

    @Insert
    suspend fun insertAliases(entities: List<ItemAliasEntity>)

    @Update
    suspend fun updateAlias(entity: ItemAliasEntity)

    @Query("DELETE FROM item_aliases WHERE id = :id")
    suspend fun deleteAlias(id: Long)

    @Query("DELETE FROM item_aliases")
    suspend fun deleteAllAliases()

    /** A key present in both spaces must be removed from the shared one first. */
    @Query("UPDATE item_aliases SET is_private = 1 WHERE is_private = 0")
    suspend fun makeAliasesSharedPrivate()

    // ---- not-stock names ----
    @Query("SELECT * FROM not_stock_names WHERE is_private = :privateSpace ORDER BY `key`")
    fun observeNotStockNamesInSpace(privateSpace: Boolean): Flow<List<NotStockNameEntity>>

    @Query("SELECT * FROM not_stock_names ORDER BY is_private, `key`")
    suspend fun getAllNotStockNames(): List<NotStockNameEntity>

    @Insert
    suspend fun insertNotStockNames(entities: List<NotStockNameEntity>)

    @Query("DELETE FROM not_stock_names WHERE is_private = :privateSpace AND `key` = :key")
    suspend fun deleteNotStockName(key: String, privateSpace: Boolean)

    @Query("DELETE FROM not_stock_names")
    suspend fun deleteAllNotStockNames()

    /** A key present in both spaces must be removed from the shared one first. */
    @Query("UPDATE not_stock_names SET is_private = 1 WHERE is_private = 0")
    suspend fun makeNotStockNamesSharedPrivate()

    // ---- events ----
    @Query("SELECT * FROM stock_events WHERE is_private = :privateSpace ORDER BY item_id, at, id")
    fun observeEventsInSpace(privateSpace: Boolean): Flow<List<StockEventEntity>>

    @Query("SELECT * FROM stock_events ORDER BY id")
    suspend fun getAllEvents(): List<StockEventEntity>

    @Insert
    suspend fun insertEvents(entities: List<StockEventEntity>)

    @Update
    suspend fun updateEvent(entity: StockEventEntity)

    @Query("DELETE FROM stock_events")
    suspend fun deleteAllEvents()

    @Query("UPDATE stock_events SET is_private = 1 WHERE is_private = 0")
    suspend fun makeEventsSharedPrivate()

    // ---- purchases ----
    @Query(STOCK_PURCHASES_SQL)
    fun observePurchases(privateSpace: Boolean): Flow<List<StockPurchaseRow>>

    @Query(STOCK_PURCHASES_SQL)
    suspend fun getPurchases(privateSpace: Boolean): List<StockPurchaseRow>

    /** Expense and bill lines naming the item, draft bills and excluded lines included. */
    @Query(
        "SELECT (SELECT COUNT(*) FROM expense_lines WHERE stock_item_id = :itemId) + " +
            "(SELECT COUNT(*) FROM bill_items WHERE stock_item_id = :itemId)",
    )
    suspend fun countLinesForItem(itemId: Long): Int

    @Query("DELETE FROM stock_events WHERE id = :id")
    suspend fun deleteEvent(id: Long)
}

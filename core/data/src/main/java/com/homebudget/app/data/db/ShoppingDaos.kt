package com.homebudget.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** v8: the shopping list. Later batches add queries. */
@Dao
interface ShoppingDao {
    @Query("SELECT * FROM shopping_items WHERE is_private = :privateSpace ORDER BY id")
    fun observeInSpace(privateSpace: Boolean): Flow<List<ShoppingItemEntity>>

    @Query("SELECT * FROM shopping_items ORDER BY id")
    suspend fun getAll(): List<ShoppingItemEntity>

    @Query("SELECT * FROM shopping_items WHERE id = :id")
    suspend fun getById(id: Long): ShoppingItemEntity?

    @Query("SELECT * FROM shopping_items WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): ShoppingItemEntity?

    @Insert
    suspend fun insert(entity: ShoppingItemEntity): Long

    @Insert
    suspend fun insertAll(entities: List<ShoppingItemEntity>)

    @Update
    suspend fun update(entity: ShoppingItemEntity)

    @Query("DELETE FROM shopping_items WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM shopping_items")
    suspend fun deleteAll()

    @Query("UPDATE shopping_items SET is_private = 1 WHERE is_private = 0")
    suspend fun makeSharedPrivate()
}

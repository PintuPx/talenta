package com.homebudget.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** v8: expense purposes. Later batches add queries. */
@Dao
interface PurposeDao {
    @Query("SELECT * FROM purposes WHERE is_private = :privateSpace ORDER BY name COLLATE NOCASE, id")
    fun observeInSpace(privateSpace: Boolean): Flow<List<PurposeEntity>>

    @Query("SELECT * FROM purposes ORDER BY id")
    suspend fun getAll(): List<PurposeEntity>

    @Query("SELECT * FROM purposes WHERE id = :id")
    suspend fun getById(id: Long): PurposeEntity?

    @Query("SELECT * FROM purposes WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): PurposeEntity?

    @Insert
    suspend fun insert(entity: PurposeEntity): Long

    @Insert
    suspend fun insertAll(entities: List<PurposeEntity>)

    @Update
    suspend fun update(entity: PurposeEntity)

    @Query("DELETE FROM purposes WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM purposes")
    suspend fun deleteAll()

    @Query("UPDATE purposes SET is_private = 1 WHERE is_private = 0")
    suspend fun makeSharedPrivate()

    /** A stored expense or bill, of either space, has this purpose. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM transactions WHERE purpose_id = :id) " +
            "OR EXISTS(SELECT 1 FROM bills WHERE purpose_id = :id)"
    )
    suspend fun isUsedNow(id: Long): Boolean
}

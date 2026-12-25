package com.homebudget.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** v8: vouchers. */
@Dao
interface VoucherDao {
    @Query("SELECT * FROM vouchers WHERE is_private = :privateSpace ORDER BY name COLLATE NOCASE, id")
    fun observeInSpace(privateSpace: Boolean): Flow<List<VoucherEntity>>

    @Query("SELECT * FROM vouchers ORDER BY id")
    suspend fun getAll(): List<VoucherEntity>

    @Query("SELECT * FROM vouchers WHERE id = :id")
    suspend fun getById(id: Long): VoucherEntity?

    @Query("SELECT * FROM vouchers WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): VoucherEntity?

    @Insert
    suspend fun insert(entity: VoucherEntity): Long

    @Insert
    suspend fun insertAll(entities: List<VoucherEntity>)

    @Update
    suspend fun update(entity: VoucherEntity)

    @Query("DELETE FROM vouchers WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM vouchers")
    suspend fun deleteAll()
}

/** v8: reward points programs. */
@Dao
interface RewardProgramDao {
    @Query("SELECT * FROM reward_programs WHERE is_private = :privateSpace ORDER BY name COLLATE NOCASE, id")
    fun observeInSpace(privateSpace: Boolean): Flow<List<RewardProgramEntity>>

    @Query("SELECT * FROM reward_programs ORDER BY id")
    suspend fun getAll(): List<RewardProgramEntity>

    @Query("SELECT * FROM reward_programs WHERE id = :id")
    suspend fun getById(id: Long): RewardProgramEntity?

    @Query("SELECT * FROM reward_programs WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): RewardProgramEntity?

    @Insert
    suspend fun insert(entity: RewardProgramEntity): Long

    @Insert
    suspend fun insertAll(entities: List<RewardProgramEntity>)

    @Update
    suspend fun update(entity: RewardProgramEntity)

    @Query("DELETE FROM reward_programs WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM reward_programs")
    suspend fun deleteAll()
}

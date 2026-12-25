package com.homebudget.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** v8: payment methods and their account links. Later batches add queries. */
@Dao
interface PaymentMethodDao {
    // ---- methods ----
    @Query("SELECT * FROM payment_methods WHERE is_private = :privateSpace ORDER BY sort_order, name COLLATE NOCASE, id")
    fun observeInSpace(privateSpace: Boolean): Flow<List<PaymentMethodEntity>>

    @Query("SELECT * FROM payment_methods ORDER BY id")
    suspend fun getAll(): List<PaymentMethodEntity>

    @Query("SELECT * FROM payment_methods WHERE id = :id")
    suspend fun getById(id: Long): PaymentMethodEntity?

    @Query("SELECT * FROM payment_methods WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): PaymentMethodEntity?

    @Insert
    suspend fun insert(entity: PaymentMethodEntity): Long

    @Insert
    suspend fun insertAll(entities: List<PaymentMethodEntity>)

    @Update
    suspend fun update(entity: PaymentMethodEntity)

    @Query("DELETE FROM payment_methods WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM payment_methods")
    suspend fun deleteAll()

    @Query("UPDATE payment_methods SET is_private = 1 WHERE is_private = 0")
    suspend fun makeSharedPrivate()

    /** A stored expense or bill, of either space, has this method. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM transactions WHERE payment_method_id = :id) " +
            "OR EXISTS(SELECT 1 FROM bills WHERE payment_method_id = :id)"
    )
    suspend fun isUsedNow(id: Long): Boolean

    // ---- account links (they follow their method's space) ----
    @Query(
        "SELECT l.* FROM payment_method_accounts l JOIN payment_methods m ON m.id = l.method_id " +
            "WHERE m.is_private = :privateSpace ORDER BY l.method_id, l.account_id"
    )
    fun observeLinksInSpace(privateSpace: Boolean): Flow<List<PaymentMethodAccountEntity>>

    @Query("SELECT * FROM payment_method_accounts ORDER BY id")
    suspend fun getAllLinks(): List<PaymentMethodAccountEntity>

    @Query("SELECT * FROM payment_method_accounts WHERE method_id = :methodId ORDER BY account_id")
    suspend fun getLinksForMethod(methodId: Long): List<PaymentMethodAccountEntity>

    @Query("SELECT * FROM payment_method_accounts WHERE account_id = :accountId ORDER BY method_id")
    suspend fun getLinksForAccount(accountId: Long): List<PaymentMethodAccountEntity>

    @Insert
    suspend fun insertLinks(links: List<PaymentMethodAccountEntity>)

    @Update
    suspend fun updateLinks(links: List<PaymentMethodAccountEntity>)

    @Query("DELETE FROM payment_method_accounts WHERE id IN (:ids)")
    suspend fun deleteLinksByIds(ids: List<Long>)

    @Query("DELETE FROM payment_method_accounts WHERE method_id = :methodId")
    suspend fun deleteLinksForMethod(methodId: Long)

    @Query("DELETE FROM payment_method_accounts WHERE account_id = :accountId")
    suspend fun deleteLinksForAccount(accountId: Long)

    /** No method stays the default of this account. */
    @Query("UPDATE payment_method_accounts SET is_default = 0 WHERE account_id = :accountId")
    suspend fun clearDefaultsForAccount(accountId: Long)

    @Query("DELETE FROM payment_method_accounts")
    suspend fun deleteAllLinks()
}

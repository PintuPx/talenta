package com.homebudget.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** v8: reminder records; the space follows the rule. Later batches add queries. */
@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminder_occurrences ORDER BY id")
    suspend fun getAll(): List<ReminderOccurrenceEntity>

    @Insert
    suspend fun insertAll(entities: List<ReminderOccurrenceEntity>)

    @Query("DELETE FROM reminder_occurrences")
    suspend fun deleteAll()

    /** The records a screen of one space may see; the space is the rule's. */
    @Query(
        "SELECT o.* FROM reminder_occurrences o JOIN recurring_rules r ON r.id = o.rule_id " +
            "WHERE r.is_private = :privateSpace ORDER BY o.id"
    )
    fun observeInSpace(privateSpace: Boolean): Flow<List<ReminderOccurrenceEntity>>

    @Query(
        "SELECT o.* FROM reminder_occurrences o JOIN recurring_rules r ON r.id = o.rule_id " +
            "WHERE o.rule_id = :ruleId AND o.cycle = :cycle AND r.is_private = :privateSpace ORDER BY o.id"
    )
    suspend fun getForCycleInSpace(ruleId: Long, cycle: Int, privateSpace: Boolean): List<ReminderOccurrenceEntity>

    /** For delivery, which covers both spaces; never for a screen. */
    @Query("SELECT * FROM reminder_occurrences WHERE rule_id = :ruleId AND cycle = :cycle ORDER BY id")
    suspend fun getForCycle(ruleId: Long, cycle: Int): List<ReminderOccurrenceEntity>

    @Insert
    suspend fun insert(entity: ReminderOccurrenceEntity): Long

    @Update
    suspend fun update(entity: ReminderOccurrenceEntity)

    /** The waiting snoozes of the cycles from [fromCycle] on. */
    @Query("SELECT * FROM reminder_occurrences WHERE rule_id = :ruleId AND cycle >= :fromCycle AND state = 'SNOOZED' ORDER BY id")
    suspend fun getSnoozedFrom(ruleId: Long, fromCycle: Int): List<ReminderOccurrenceEntity>

    /** Waiting snoozes of the cycles from [fromCycle] on (pause, delete). Nothing is deleted. */
    @Query(
        "UPDATE reminder_occurrences SET state = 'CANCELLED', updated_at = :now " +
            "WHERE rule_id = :ruleId AND cycle >= :fromCycle AND state = 'SNOOZED'"
    )
    suspend fun cancelSnoozedFrom(ruleId: Long, fromCycle: Int, now: Long)
}

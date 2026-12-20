package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.toStoredMonth
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpaceTransitionRepository @Inject constructor(
    private val db: AppDatabase,
    private val writer: VersionedWriter,
) {
    // REVIEW: each shared row needs a tombstone before it can leave the shared space.
    suspend fun makeExistingSharedRowsPrivate() {
        db.withTransaction {
            val changes = buildList {
                db.accountDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change("account", row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.accountDao().update(privateRow)
                        },
                    )
                }
                db.transactionDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(
                            "transaction",
                            row.uid,
                            false,
                            "MAKE_PRIVATE",
                            privateRow,
                            month = YearMonth.from(FloatingTime.fromStored(row.occurredAt)).toStoredMonth(),
                        ) { db.transactionDao().update(privateRow) },
                    )
                }
                val transactionMonths = db.transactionDao().getAll().associate { row ->
                    row.uid to YearMonth.from(FloatingTime.fromStored(row.occurredAt)).toStoredMonth()
                }
                db.familyAllocationDao().getAllTransactionMembersForBackup().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(
                            "transaction_member",
                            row.uid,
                            false,
                            "MAKE_PRIVATE",
                            privateRow,
                            month = transactionMonths[row.transactionUid],
                        ) { db.familyAllocationDao().updateTransactionMember(privateRow) },
                    )
                }
                db.investmentValueDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(
                            "investment_value",
                            row.uid,
                            false,
                            "MAKE_PRIVATE",
                            privateRow,
                        ) { db.investmentValueDao().update(privateRow) },
                    )
                }
                db.billDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    val month = YearMonth.from(FloatingTime.fromStored(row.billDate)).toStoredMonth()
                    add(
                        writer.change("bill", row.uid, false, "MAKE_PRIVATE", privateRow, month = month) {
                            db.billDao().update(privateRow)
                        },
                    )
                }
                db.budgetDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(
                            "budget",
                            row.uid,
                            false,
                            "MAKE_PRIVATE",
                            privateRow,
                            month = row.month,
                        ) { db.budgetDao().update(privateRow) },
                    )
                }
                val movingRules = db.recurringDao().getAll().filterNot { it.isPrivate }
                movingRules.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(RepeatingHistoryTypes.RULE, row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.recurringDao().update(privateRow)
                        },
                    )
                }
                // Versions, cycle records and pauses have no space column: they follow their rule, but their
                // History is per space, so each gets its own move (shared tombstone, private copy).
                val movingRuleIds = movingRules.mapTo(HashSet()) { it.id }
                db.recurringDao().getAllVersions().filter { it.ruleId in movingRuleIds }.forEach { row ->
                    add(writer.change(RepeatingHistoryTypes.VERSION, row.uid, false, "MAKE_PRIVATE", row) {})
                }
                db.recurringDao().getAllCycles().filter { it.ruleId in movingRuleIds }.forEach { row ->
                    add(writer.change(RepeatingHistoryTypes.CYCLE, row.uid, false, "MAKE_PRIVATE", row) {})
                }
                db.recurringDao().getAllPauses().filter { it.ruleId in movingRuleIds }.forEach { row ->
                    add(writer.change(RepeatingHistoryTypes.PAUSE, row.uid, false, "MAKE_PRIVATE", row) {})
                }
                // A rule's people (recurring_rule_members) carry their own space flag and move with the rule.
                db.recurringDao().getAllMembers().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(RepeatingHistoryTypes.MEMBER, row.uid, false, "MAKE_PRIVATE", privateRow) {
                            // The DAO has no update: replace the row (same uid, rule and person; a new id).
                            db.recurringDao().deleteMember(row.id)
                            db.recurringDao().insertMember(privateRow.copy(id = 0))
                        },
                    )
                }
            }
            writer.applyBulk(changes)
        }
    }
}

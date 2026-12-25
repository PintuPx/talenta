package com.homebudget.app.data.repository

import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.TransactionMemberEntity

/**
 * The "For" share rows of one entry (`transaction_members`, no foreign key to the entry). Every path
 * that deletes an entry removes its shares here, through the writer, in the same database
 * transaction, so History records them and no rows are left behind; Undo puts the same rows back.
 */
internal object TransactionShares {

    /** Deletes the share rows of [transactionUid] and returns them, for Undo. */
    suspend fun deleteFor(
        db: AppDatabase,
        writer: VersionedWriter,
        transactionUid: String,
        month: Int,
    ): List<TransactionMemberEntity> {
        val dao = db.familyAllocationDao()
        val rows = dao.getTransactionMembers(transactionUid)
        rows.forEach { row ->
            writer.apply(
                writer.change("transaction_member", row.uid, row.isPrivate, "DELETE", row, deleted = true, month = month) {
                    dao.deleteTransactionMember(row.id)
                },
            ).requireAccepted()
        }
        return rows
    }

    /** Puts back share rows removed by [deleteFor] with the same ids and uids (Undo). */
    suspend fun restore(
        db: AppDatabase,
        writer: VersionedWriter,
        rows: List<TransactionMemberEntity>,
        month: Int,
    ) {
        val dao = db.familyAllocationDao()
        rows.forEach { row ->
            if (dao.getTransactionMember(row.uid) != null) return@forEach
            writer.apply(
                writer.change("transaction_member", row.uid, row.isPrivate, "RESTORE", row, month = month) {
                    dao.insertTransactionMember(row)
                },
            ).requireAccepted()
        }
    }
}

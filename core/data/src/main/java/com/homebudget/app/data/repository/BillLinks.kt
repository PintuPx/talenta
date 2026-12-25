package com.homebudget.app.data.repository

import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.TransactionEntity

/**
 * Rules for an expense linked to a bill, checked on every path that writes transactions outside
 * `BillRepository` (which writes a bill's expenses itself: approve, re-approve, change past entries,
 * bill delete). A **scanned** bill is the one source of truth for its expenses: their type, amount,
 * group, account, date and payee change only through Edit bill, and one of them is never deleted on
 * its own; For and note stay editable. A bill **kept for warranty** (scanned or not) never loses an
 * expense to a direct delete. If the bill no longer exists, nothing is locked.
 */
internal object BillLinks {
    const val CHANGE_IN_EDIT_BILL = "This expense comes from a scanned bill. Change it in Edit bill."

    /** [new] null means a delete. Throws [IntegrityException] when the write is not allowed. */
    suspend fun check(db: AppDatabase, old: TransactionEntity?, new: TransactionEntity?) {
        val row = old ?: new ?: return
        val billIds = listOfNotNull(old?.billId, new?.billId).distinct()
        for (billId in billIds) {
            val bill = db.billDao().getByIdInSpace(billId, row.isPrivate) ?: continue
            if (new == null) {
                if (bill.keepUntil != null) throw IntegrityException(BillRepository.KEPT_FOR_WARRANTY)
                if (bill.scanned) throw IntegrityException(BillRepository.PART_OF_A_BILL)
            } else if (bill.scanned && (old == null || lockedFieldsChanged(old, new))) {
                throw IntegrityException(CHANGE_IN_EDIT_BILL)
            }
        }
    }

    private fun lockedFieldsChanged(old: TransactionEntity, new: TransactionEntity): Boolean =
        old.type != new.type || old.amount != new.amount || old.categoryId != new.categoryId ||
            old.accountId != new.accountId || old.toAccountId != new.toAccountId || old.isRefund != new.isRefund ||
            old.occurredAt != new.occurredAt || old.payee.trim() != new.payee.trim() || old.billId != new.billId ||
            old.paymentMethodId != new.paymentMethodId || old.purposeId != new.purposeId
}

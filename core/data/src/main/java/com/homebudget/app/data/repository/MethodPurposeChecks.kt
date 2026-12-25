package com.homebudget.app.data.repository

import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.domain.payment.StoredPair

private const val METHOD_GONE = "Payment method no longer exists"
private const val PURPOSE_GONE = "Purpose no longer exists"

/**
 * The method and purpose an expense or bill of the given space is about to be saved with. [stored] and
 * [storedPurposeId] are what the saved row has now (null for a new one): an unchanged value is always accepted,
 * also an inactive, no longer linked or (on an entry moved to private) shared one. A new or changed one must be
 * active and in the same space; a method must also be linked to [accountId] (null: a draft bill without one).
 * [approvingDraft]: a draft bill being approved needs values that can be chosen today, so its own ones must be
 * active and linked too; only their space may still differ (a shared bill moved to private keeps shared ones).
 * Throws [IntegrityException] with a text for the person.
 */
internal suspend fun AppDatabase.requireMethodAndPurpose(
    methodId: Long?,
    purposeId: Long?,
    accountId: Long?,
    privateSpace: Boolean,
    stored: StoredPair?,
    storedPurposeId: Long?,
    approvingDraft: Boolean = false,
) {
    val unchangedPair = !approvingDraft && stored != null && stored.methodId == methodId && stored.accountId == accountId
    if (methodId != null && !unchangedPair) {
        val entity = paymentMethodDao().getById(methodId) ?: throw IntegrityException(METHOD_GONE)
        if (stored?.methodId != methodId && entity.isPrivate != privateSpace) throw IntegrityException(METHOD_GONE)
        val method = entity.toDomain(paymentMethodDao().getLinksForMethod(methodId))
        when (PaymentMethodRules.pairProblem(method, accountId, stored.takeUnless { approvingDraft })) {
            PaymentMethodRules.PairProblem.INACTIVE ->
                throw IntegrityException("This payment method is inactive. Choose another one.")
            PaymentMethodRules.PairProblem.NOT_LINKED -> {
                // Only for its name: the caller has checked the account. An entry moved to private may keep a shared one.
                val account = accountId?.let { accountDao().getById(it) }
                    ?: throw IntegrityException("Account not found")
                throw IntegrityException("This payment method isn't linked to ${account.name}. Choose another one.")
            }
            null -> Unit
        }
    }
    if (purposeId != null && (approvingDraft || purposeId != storedPurposeId)) {
        val purpose = purposeDao().getById(purposeId)?.takeIf { it.isPrivate == privateSpace || it.id == storedPurposeId }
            ?: throw IntegrityException(PURPOSE_GONE)
        if (!purpose.active) throw IntegrityException("This purpose is inactive. Choose another one or clear it.")
    }
}

/**
 * Undo of a delete checks only that both still exist for the space. A private entry may carry a shared one (it was
 * moved to private); a shared entry never carries a private one.
 */
internal suspend fun AppDatabase.requireMethodAndPurposeExist(methodId: Long?, purposeId: Long?, privateSpace: Boolean) {
    if (methodId != null) {
        val method = paymentMethodDao().getById(methodId)
        if (method == null || (method.isPrivate && !privateSpace)) throw IntegrityException(METHOD_GONE)
    }
    if (purposeId != null) {
        val purpose = purposeDao().getById(purposeId)
        if (purpose == null || (purpose.isPrivate && !privateSpace)) throw IntegrityException(PURPOSE_GONE)
    }
}

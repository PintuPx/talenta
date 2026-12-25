package com.homebudget.app.ui.common

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.domain.payment.StoredPair

// Payment method and purpose rules shared by the Expense screen and the bill review.

internal const val SENT_FOR_APPROVAL = "Sent to the Family Admin for approval."

/** What the field says about a method that can't be chosen for a new expense; null when it can. */
internal fun methodMark(method: PaymentMethod?, accountId: Long?): String? = when {
    method == null -> null
    !method.active -> "Inactive"
    accountId !in method.accountIds -> "Not linked"
    else -> null
}

/** The extra first row of the Account list: the stored method when the list itself no longer offers it. */
internal fun storedChoiceOf(stored: StoredPair?, accounts: List<Account>, methods: List<PaymentMethod>): StoredChoice? {
    val method = methods.firstOrNull { it.id == stored?.methodId } ?: return null
    val account = accounts.firstOrNull { it.id == stored?.accountId } ?: return null
    val mark = methodMark(method, account.id) ?: return null
    return StoredChoice(account, method, mark)
}

/** Why [method] can't be saved with [account]; the repository checks the same again. */
internal fun methodProblem(method: PaymentMethod?, account: Account?, stored: StoredPair?): String? =
    when (PaymentMethodRules.pairProblem(method, account?.id, stored)) {
        PaymentMethodRules.PairProblem.INACTIVE -> "This payment method is inactive. Choose another one."
        PaymentMethodRules.PairProblem.NOT_LINKED ->
            "This payment method isn't linked to ${account?.name.orEmpty()}. Choose another one."
        null -> null
    }

/** Why the picked purpose can't be saved; one the entry already has stays allowed. */
internal fun purposeProblem(purposes: List<Purpose>, purposeId: Long?, storedPurposeId: Long?): String? {
    val picked = purposes.firstOrNull { it.id == purposeId } ?: return null
    return if (picked.active || picked.id == storedPurposeId) null
    else "This purpose is inactive. Choose another one or clear it."
}

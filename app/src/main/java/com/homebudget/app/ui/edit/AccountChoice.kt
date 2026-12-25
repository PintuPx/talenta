package com.homebudget.app.ui.edit

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.domain.payment.Prefill
import com.homebudget.app.domain.validation.TxField
import com.homebudget.app.ui.common.methodProblem
import com.homebudget.app.ui.common.purposeProblem

// Account, payment method and purpose of the expense form; what it shares with the bill review is in ui/common.

internal const val CHOOSE_METHOD = "Choose a payment method."
internal const val METHOD_NOT_COPIED = "Payment method wasn't copied because it isn't available for this account."
internal const val PURPOSE_NOT_COPIED = "Purpose wasn't copied because it isn't available here."
internal const val SET_ON_EACH_EXPENSE = "You can set these on each added expense."

/**
 * The method a new expense starts with on [account]: its default, else its only active one. With several and no
 * default nothing is filled in: a form that opens stays without an account, and one whose account must stay
 * ([keepAccount]) asks for a method on Save. A refund needs only the account.
 */
internal fun EditFormState.withStartChoice(account: Account?, methods: List<PaymentMethod>, keepAccount: Boolean): EditFormState {
    val start = if (account == null || isRefund) null else PaymentMethodRules.prefill(account, methods)
    return copy(
        accountId = if (start == Prefill.Choose && !keepAccount) null else accountId,
        paymentMethodId = (start as? Prefill.Method)?.methodId,
        accountPicked = false,
        methodRequired = start == Prefill.Choose && keepAccount,
        methodNotCopied = false,
    )
}

/** An expense without an account gets the default one when it changes type or repeats, if it can be used at all. */
internal fun EditFormState.withDefaultAccount(defaultId: Long?): EditFormState {
    if (accountId != null || typeLocked) return this
    val default = allAccounts.firstOrNull { it.id == defaultId && !it.archived && it.type != AccountType.INVESTMENT } ?: return this
    return copy(accountId = default.id, errors = errors - TxField.ACCOUNT)
}

/** After the type changed from [from]: only an expense has a method and a purpose. The account stays. */
internal fun EditFormState.afterTypeChange(from: TransactionType, defaultId: Long?): EditFormState = when {
    type == from || isRule -> this
    type == TransactionType.EXPENSE -> withStartChoice(account, paymentMethods, keepAccount = true)
    else -> copy(
        paymentMethodId = null, purposeId = null, accountPicked = false, methodRequired = false,
        methodNotCopied = false, purposeNotCopied = false,
    ).withDefaultAccount(defaultId)
}

/** After Refund was switched: a refund keeps only a method the user picked; an expense without one starts again. */
internal fun EditFormState.afterRefundChange(): EditFormState = when {
    isRule -> this
    isRefund -> copy(paymentMethodId = paymentMethodId?.takeIf { accountPicked }, methodRequired = false)
    paymentMethodId != null -> this
    else -> withStartChoice(account, paymentMethods, keepAccount = true)
}

/** Problems of the account and method together, and of the purpose, by field. */
internal fun EditFormState.choiceErrors(): Map<TxField, String> {
    if (!offersMethods) return emptyMap()
    val method = if (needsMethod) CHOOSE_METHOD else methodProblem(selectedMethod, account, storedPair)
    val purpose = purposeProblem(purposes, purposeId, storedPurposeId)
    return listOfNotNull(method?.let { TxField.ACCOUNT to it }, purpose?.let { TxField.PURPOSE to it }).toMap()
}

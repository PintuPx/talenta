package com.homebudget.app.ui.common

import com.homebudget.app.domain.finance.StatementUnavailable

/** Why a card has no statement figures, as the Accounts row and the payment form say it. */
fun StatementUnavailable.label(): String = when (this) {
    StatementUnavailable.NO_BILLING_CYCLE -> "Set the statement day on this card"
    StatementUnavailable.BEFORE_BALANCE_DATE -> "Statement is before the card's balance date"
}

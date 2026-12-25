package com.homebudget.app.ui.common

import com.homebudget.app.domain.model.PaymentMethodType

fun PaymentMethodType.label(): String = when (this) {
    PaymentMethodType.UPI -> "UPI"
    PaymentMethodType.CARD -> "Card"
    PaymentMethodType.WALLET_APP -> "Wallet app"
    PaymentMethodType.NET_BANKING -> "Net banking"
    PaymentMethodType.CASH -> "Cash"
    PaymentMethodType.OTHER -> "Other"
}

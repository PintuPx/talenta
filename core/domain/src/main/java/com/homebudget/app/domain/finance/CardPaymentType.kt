package com.homebudget.app.domain.finance

/**
 * What a repeating card payment with a changing amount pays (v8, `recurring_rule_versions.card_payment_type`).
 * Stored by name; null reads as [STATEMENT_DUE].
 */
enum class CardPaymentType { STATEMENT_DUE, FULL_OUTSTANDING }

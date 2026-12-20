package com.homebudget.app.ui.accounts

import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Back-stack result key: the card setup screen sets it (JSON of [AccountEditorHandoff]) on the previous
 * back-stack entry when another type is picked in its Type field (D2.10); the Accounts screen reads it once
 * and opens the account dialog with these values.
 */
const val ACCOUNT_HANDOFF = "accountHandoff"

/**
 * Typed values carried between the account dialog and the card setup screen when the type changes
 * card <-> other (design § 3.2, § 3.3). [id] 0 = a new account. [type] is the type picked, so the
 * receiver opens with it. [openingText] is already in the RECEIVER's sign: the sender re-signs it with
 * [resignOpeningText] (the stored net position never changes, D2.1).
 */
@Serializable
data class AccountEditorHandoff(
    val id: Long = 0,
    val name: String = "",
    val type: String = AccountType.CREDIT_CARD.name,
    val openingText: String = "",
    val includeInTotal: Boolean = true,
    val archived: Boolean = false,
) {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Null for blank or unreadable text (a blank handoff opens a new, empty card). */
        fun decode(text: String?): AccountEditorHandoff? =
            text?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/**
 * The opening text shown after a card <-> other type change: a plain or summed amount is evaluated and
 * negated (0 and empty give empty). Evaluated with [Money.MAX_FRACTION_DIGITS] whatever the currency, so a
 * fraction a 0-decimal currency can't hold is carried unchanged and refused by the receiving field.
 * Null when the text is not a valid amount (unfinished sum, error): the sender then keeps the person where
 * they are and shows the field's error instead of changing the type.
 */
fun resignOpeningText(text: String): String? =
    when (val r = AmountExpression.evaluate(text, allowNegative = true, maxFractionDigits = Money.MAX_FRACTION_DIGITS)) {
        is ExpressionResult.Empty -> ""
        is ExpressionResult.Valid -> if (r.minor == 0L) "" else Money.toEditableSignedText(-r.minor)
        else -> null
    }

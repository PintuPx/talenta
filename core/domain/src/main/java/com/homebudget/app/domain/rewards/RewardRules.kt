package com.homebudget.app.domain.rewards

import com.homebudget.app.domain.money.Money
import java.time.LocalDate

/**
 * v8: the limits and field rules of vouchers and reward programs, one copy for the repositories, approval and the
 * backup validator. Messages never contain a name, note, value or point count. The rules not here, a used date or a
 * points date after today, need the clock: the repository and approval check them, a restore doesn't.
 */
object RewardRules {
    const val MAX_NAME = 100
    const val MAX_MERCHANT = 100
    const val MAX_NOTE = 500
    const val MAX_POINTS = 1_000_000_000L

    /** null = valid. [name] and [merchant] as they are stored. */
    fun voucherProblem(
        name: String,
        merchant: String,
        note: String,
        valueMinor: Long?,
        validFrom: LocalDate?,
        expiresOn: LocalDate?,
        used: Boolean,
        usedOn: LocalDate?,
    ): String? = when {
        name.isBlank() -> "Voucher name is required"
        name.length > MAX_NAME -> "Voucher name is too long"
        merchant.length > MAX_MERCHANT -> "Shop name is too long"
        note.length > MAX_NOTE -> "Note is too long"
        valueMinor != null && valueMinor <= 0 -> "The value must be more than zero, or left empty."
        valueMinor != null && valueMinor > Money.MAX_AMOUNT -> "The value is too large"
        validFrom != null && expiresOn != null && validFrom.isAfter(expiresOn) ->
            "The expiry date can't be before the valid-from date."
        used && usedOn == null -> "Enter the date the voucher was used."
        !used && usedOn != null -> "Only a used voucher has a used date."
        else -> null
    }

    /** null = valid. [name] as it is stored. */
    fun programProblem(name: String, note: String, points: Long?, pointsAsOf: LocalDate?): String? = when {
        name.isBlank() -> "Program name is required"
        name.length > MAX_NAME -> "Program name is too long"
        note.length > MAX_NOTE -> "Note is too long"
        points != null && points !in 0..MAX_POINTS -> "Enter points from 0 to 1,000,000,000."
        points != null && pointsAsOf == null -> "Enter the date of the points."
        points == null && pointsAsOf != null -> "A points date needs the points."
        else -> null
    }
}

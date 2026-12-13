package com.homebudget.app.ui.bills

import com.homebudget.app.ui.common.DateFormats
import java.time.LocalDate

/** The lock label of a bill kept for warranty. Always text (never an icon alone); "Warranty ended" once the date has passed. */
internal fun keepLabel(keepUntil: LocalDate, today: LocalDate = LocalDate.now()): String {
    val date = keepUntil.format(DateFormats.date)
    return if (today.isAfter(keepUntil)) "Warranty ended $date" else "Kept until $date"
}

/** "Bill No. 1042" for a bill with a receipt number; null when there is none. */
internal fun billNumberLabel(receiptNumber: String?): String? =
    receiptNumber?.trim()?.takeIf { it.isNotEmpty() }?.let { "Bill No. $it" }

package com.homebudget.app.ui.edit

import com.homebudget.app.domain.shopping.ExpensePrefill
import com.homebudget.app.domain.shopping.PrefillLine

/** Create expense: one line per ticked list item, price empty. A group no longer used stays empty and Save asks for it. */
internal fun PrefillLine.toEditLine(uid: String) = EditLineState(
    uid = uid,
    item = name,
    categoryId = categoryId,
    groupPicked = categoryId != null,
    quantityMilli = quantityMilli,
    unit = unit?.name.takeIf { quantityMilli != null },
    link = link,
    listUid = listUid,
)

/** Said when ticked items were gone before the form opened; null when all are there. */
internal fun ExpensePrefill.missingText(): String? = when (missing) {
    0 -> null
    1 -> "1 item is no longer on the shopping list."
    else -> "$missing items are no longer on the shopping list."
}

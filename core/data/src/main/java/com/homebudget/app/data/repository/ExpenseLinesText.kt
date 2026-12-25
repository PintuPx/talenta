package com.homebudget.app.data.repository

import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.money.MoneyFormatter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Readable text for the `lines` array of a transaction snapshot (see `ExpenseLineSnapshot` in
 * data/db/Mappers.kt), shared by History and Admin review. Display only: stored snapshots are unchanged.
 * One line per item: "<item or 'Item N'> · <quantity and unit, if any> · <amount> · <group>", plus
 * " (added by the app)".
 */
internal object ExpenseLinesText {
    const val FIELD = "lines"
    const val LABEL = "Items"
    private const val NONE = "—"

    /** [groupLabel] turns a category uid into the label the screen already uses for `categoryUid`. */
    fun format(lines: JsonArray, money: MoneyFormatter, groupLabel: (String) -> String): String {
        val rows = lines.mapIndexedNotNull { index, element ->
            val line = element as? JsonObject ?: return@mapIndexedNotNull null
            val item = line.text("item").orEmpty().ifBlank { "Item ${index + 1}" }
            val unit = line.text("unit")?.trim()?.ifEmpty { null }
            val quantity = (line["quantityMilli"] as? JsonPrimitive)?.longOrNull
                ?.let { LineQuantity.label(it, unit) + " · " }
                .orEmpty()
            val amount = (line["amount"] as? JsonPrimitive)?.longOrNull?.let(money::format) ?: NONE
            val group = line.text("categoryUid")?.let(groupLabel) ?: NONE
            val flag = if ((line["systemAdded"] as? JsonPrimitive)?.booleanOrNull == true) " (added by the app)" else ""
            "$item · $quantity$amount · $group$flag"
        }
        return if (rows.isEmpty()) NONE else rows.joinToString("\n")
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

package com.homebudget.app.data.repository

import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.domain.history.HistoryChange
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.LegacyRule
import com.homebudget.app.domain.recurring.LegacyRuleMapping
import com.homebudget.app.domain.recurring.Recurrence
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.InventoryRules

/**
 * Turns stored snapshot fields (see the *Snapshot classes in data/db/Mappers.kt) into the text shown in
 * history diffs. Display only: stored snapshots are never changed.
 *
 * - Money (Long minor units) goes through [MoneyFormatter] in the selected currency.
 * - Floating local times (epoch seconds, see [FloatingTime]) and real instants (epoch millis) become
 *   readable dates and times, using the same localized styles as `ui.common.DateFormats`.
 * - Internal fields (ids, colours, icons, sort order, counters, format versions) are hidden.
 */
class HistoryFieldFormatter(
    private val money: MoneyFormatter,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** Category uid to name, for the group shown on each item line of an expense. */
    private val categoryLabels: Map<String, String> = emptyMap(),
    /** Account and person uid to name (default payment account, a rule's people). */
    private val uidLabels: Map<String, String> = emptyMap(),
    /** Due date of cycle `cycle` of rule `ruleUid`, for "Skipped 1 Jan 2027" and "Amount from ..."; null when unknown. */
    private val cycleDueDate: (ruleUid: String, cycle: Int) -> LocalDate? = { _, _ -> null },
) {
    fun withCategoryLabels(labels: Map<String, String>) =
        HistoryFieldFormatter(money, zone, labels, uidLabels, cycleDueDate)

    fun withUidLabels(labels: Map<String, String>) =
        HistoryFieldFormatter(money, zone, categoryLabels, labels, cycleDueDate)

    fun withCycleDueDates(lookup: (ruleUid: String, cycle: Int) -> LocalDate?) =
        HistoryFieldFormatter(money, zone, categoryLabels, uidLabels, lookup)

    fun isHidden(key: String): Boolean =
        key !in SHOWN_UID_FIELDS && (key in HIDDEN_FIELDS || key.endsWith("Uid") || key.endsWith("_uid") || key.endsWith("_id") || key.endsWith("Id"))

    /** "occurredAt" / "occurred_at" -> "Occurred at" (sentence case, like the rest of the UI). */
    fun label(key: String): String = FIELD_LABELS[key] ?: key
        .replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .replace('_', ' ')
        .lowercase()
        .replaceFirstChar { it.uppercase() }

    /** Display text for [key] in [snapshot] (a snapshot of an [entityType] row); "—" when absent. */
    fun value(entityType: String, key: String, snapshot: JsonObject): String {
        // v8: absent (an older version) reads as null does, so neither shows as a change.
        if (key == "reminderDays") return reminderLabel((snapshot[key] as? JsonPrimitive)?.intOrNull)
        val element = snapshot[key] ?: return NONE
        if (element == JsonNull) return NONE
        // A bill line's group stays as it was: only its quantities, units and stock item read like a stock item's.
        if (entityType in STOCK_ENTITIES || (entityType == BILL_ITEM && key != "categoryUid")) {
            stockValue(key, element, snapshot)?.let { return it }
        }
        if (key in SHOWN_UID_FIELDS) {
            val uid = (element as? JsonPrimitive)?.contentOrNull ?: return NONE
            return uidLabels[uid] ?: "Linked entry ${uid.take(8)}"
        }
        if (element is JsonArray && key in UID_LIST_FIELDS) {
            return element.joinToString { item ->
                val uid = (item as? JsonPrimitive)?.contentOrNull.orEmpty()
                uidLabels[uid] ?: "Linked entry ${uid.take(8)}"
            }.ifEmpty { NONE }
        }
        if (element is JsonArray && key == ExpenseLinesText.FIELD) {
            return ExpenseLinesText.format(element, money) { uid -> categoryLabels[uid] ?: "Linked entry ${uid.take(8)}" }
        }
        val primitive = element as? JsonPrimitive ?: return if (element is JsonObject) "[details]" else element.toString()
        val text = primitive.content
        if (!primitive.isString) {
            primitive.booleanOrNull?.let { return if (it) "Yes" else "No" }
            val number = primitive.longOrNull
            if (number != null) {
                when (key) {
                    in MONEY_FIELDS -> return money.format(number)
                    in FLOATING_TIME_FIELDS -> return dateTime(FloatingTime.fromStored(number))
                    in FLOATING_DATE_FIELDS -> return FloatingTime.fromStored(number).toLocalDate().format(DATE)
                    in INSTANT_FIELDS -> return dateTime(Instant.ofEpochMilli(number).atZone(zone).toLocalDateTime())
                    in MONTH_FIELDS -> month(number)?.let { return it }
                }
            }
        }
        return enumLabel(entityType, key, text, snapshot) ?: text
    }

    /** Quantities, units and linked names of a stock item, list item or bill line; null for any other field. */
    private fun stockValue(key: String, element: JsonElement, snapshot: JsonObject): String? {
        val primitive = element as? JsonPrimitive ?: return null
        fun quantity(unitKey: String): String? {
            val milli = primitive.longOrNull ?: return null
            val unit = LineQuantity.unitOf((snapshot[unitKey] as? JsonPrimitive)?.contentOrNull)
            return if (unit == null) LineQuantity.formatQuantity(milli) else InventoryRules.formatQuantity(milli, unit)
        }
        val uid = primitive.content
        return when (key) {
            "categoryUid" -> categoryLabels[uid] ?: "Linked entry ${uid.take(8)}"
            "mergedIntoUid", "stockItemUid" -> uidLabels[uid] ?: "Linked entry ${uid.take(8)}"
            "quantityMilli", "lowStockMilli" -> quantity("unit")
            "packMilli" -> quantity("packUnit")
            "unit", "packUnit" -> LineQuantity.unitOf(uid)?.label
            else -> null
        }
    }

    private fun enumLabel(entityType: String, key: String, value: String, snapshot: JsonObject): String? {
        if (key !in ENUM_FIELDS || !ENUM_VALUE.matches(value)) return null
        return when {
            key == "type" && entityType == "account" ->
                runCatching { AccountType.valueOf(value) }.getOrNull()?.let(::accountTypeLabel)
            key == "type" && entityType == "payment_method" ->
                runCatching { PaymentMethodType.valueOf(value) }.getOrNull()?.let(::paymentMethodTypeLabel)
            key == "status" && entityType == "bill" -> when (value) {
                "DRAFT" -> "Draft"
                "POSTED" -> "Added to expenses"
                else -> null
            }
            key == "executionMode" -> runCatching { ExecutionMode.valueOf(value) }.getOrNull()?.let {
                when (it) {
                    ExecutionMode.ASK -> "Ask me first"
                    ExecutionMode.AUTO -> "Automatically add"
                }
            }
            key == "amountMode" -> when (value) {
                "FIXED" -> "Same every time"
                "VARIABLE" -> "Changes each time"
                else -> null
            }
            key == "frequency" -> runCatching { Frequency.valueOf(value) }.getOrNull()?.let { frequency ->
                val interval = (snapshot["interval"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: 1
                RepeatOption.label(frequency, interval)
            }
            else -> null
        } ?: sentenceCase(value)
    }

    /** "occurredAt" etc. as shown for [entityType]: "Amount from <date>" on a rule version, else [label]. */
    fun label(entityType: String, key: String, snapshot: JsonObject): String {
        if (entityType == RepeatingHistoryTypes.VERSION && key == "amount") {
            return versionStartDate(snapshot)?.let { "Amount from ${it.format(DATE)}" } ?: label(key)
        }
        if (entityType == "voucher" && key == "merchant") return "Shop"
        return label(key)
    }

    /**
     * The changes between two snapshots of one entity as display text, sorted by label. Repeating cycles, pauses
     * and people have their own wording ("Skipped ...", "Paused", "Resumed", "Deleted, outstanding kept").
     * [commonKeysOnly] limits a comparison to the keys both snapshots have (a format 1 rule shown next to a format 2 one).
     */
    fun diff(
        entityType: String,
        newer: JsonObject,
        older: JsonObject,
        commonKeysOnly: Boolean = false,
    ): List<HistoryChange> {
        val changes = when (entityType) {
            RepeatingHistoryTypes.CYCLE -> cycleChanges(newer, older)
            RepeatingHistoryTypes.PAUSE -> pauseChanges(newer, older)
            RepeatingHistoryTypes.MEMBER -> memberChanges(newer, older)
            else -> (newer.keys + older.keys)
                .asSequence()
                .filter { !commonKeysOnly || (it in newer && it in older) }
                // "state" is a repeating record's internal one, but a voucher's status.
                .filterNot {
                    isHidden(it) && !(entityType == "voucher" && it == "state") &&
                        !(entityType in STOCK_ENTITIES && it in STOCK_UID_FIELDS) &&
                        // Otherwise a change of only a bill line's link would not show.
                        !(entityType == BILL_ITEM && it == "stockItemUid")
                }
                // A category version written before Track stock can't say what the value was.
                .filterNot { entityType == "category" && it == "trackStock" && older.isNotEmpty() && it !in older }
                .mapNotNull { key ->
                    val before = value(entityType, key, older)
                    val after = value(entityType, key, newer)
                    if (before == after) null else HistoryChange(label(entityType, key, newer), before, after)
                }
                .toList() + if (entityType == "family_person") positionChanges(newer, older) else emptyList()
        }
        return changes.sortedBy { it.field } // alphabetical by the label the user reads
    }

    /**
     * A format 1 repeating-rule snapshot (the v6 flat rule) as the v7 fields it maps to (D3.3, through
     * [LegacyRuleMapping]), so old and new rule versions read alike. Missing fields take neutral values; a snapshot
     * that cannot be read as a rule is returned as it is.
     */
    fun legacyRuleView(snapshot: JsonObject): JsonObject {
        fun text(key: String) = (snapshot[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun number(key: String) = (snapshot[key] as? JsonPrimitive)?.longOrNull
        val frequency = text("frequency")?.let { runCatching { Frequency.valueOf(it) }.getOrNull() } ?: return snapshot
        val startAt = number("startAt") ?: return snapshot
        val type = text("type")?.let { runCatching { TransactionType.valueOf(it) }.getOrNull() } ?: TransactionType.EXPENSE
        val legacy = LegacyRule(
            type = type,
            amount = number("amount") ?: 0L,
            accountId = 0L, // ids are not shown
            toAccountId = null,
            categoryId = null,
            isRefund = (snapshot["isRefund"] as? JsonPrimitive)?.booleanOrNull ?: false,
            note = text("note").orEmpty(),
            payee = text("payee").orEmpty(),
            frequency = frequency,
            interval = number("interval")?.toInt()?.takeIf { it > 0 } ?: 1,
            startAt = FloatingTime.fromStored(startAt),
            postedCount = number("postedCount")?.toInt() ?: 0,
            active = (snapshot["active"] as? JsonPrimitive)?.booleanOrNull ?: true,
            amountChanges = (snapshot["amountChanges"] as? JsonPrimitive)?.booleanOrNull ?: false,
            updatedAt = number("updatedAt") ?: 0L,
        )
        val mapped = LegacyRuleMapping.map(legacy)
        val v = mapped.version
        val view = linkedMapOf<String, JsonElement>(
            "executionMode" to JsonPrimitive(mapped.mode.name),
            "trackedFromCycle" to JsonPrimitive(mapped.trackedFrom),
            "type" to JsonPrimitive(v.type.name),
            "amountMode" to JsonPrimitive(v.amountMode.name),
            "amount" to (v.amount?.let { JsonPrimitive(it) } ?: JsonNull),
            "isRefund" to JsonPrimitive(v.isRefund),
            "note" to JsonPrimitive(v.note),
            "payee" to JsonPrimitive(v.payee),
            "frequency" to JsonPrimitive(v.frequency.name),
            "interval" to JsonPrimitive(v.interval),
            "startAt" to JsonPrimitive(FloatingTime.toStored(v.startAt)),
            "paused" to JsonPrimitive(mapped.pause != null),
        )
        listOf("uid", "accountUid", "toAccountUid", "categoryUid").forEach { key -> snapshot[key]?.let { view[key] = it } }
        return JsonObject(view)
    }

    /** Due date of a version's first cycle ("Amount from <date>"); null when its snapshot lacks the schedule. */
    private fun versionStartDate(snapshot: JsonObject): LocalDate? {
        val startAt = (snapshot["startAt"] as? JsonPrimitive)?.longOrNull ?: return null
        val frequency = (snapshot["frequency"] as? JsonPrimitive)?.contentOrNull
            ?.let { runCatching { Frequency.valueOf(it) }.getOrNull() } ?: return null
        val interval = (snapshot["interval"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: return null
        val from = (snapshot["effectiveFromCycle"] as? JsonPrimitive)?.intOrNull ?: return null
        val anchor = (snapshot["anchorCycle"] as? JsonPrimitive)?.intOrNull ?: return null
        if (from < anchor) return null
        return runCatching {
            Recurrence.occurrence(FloatingTime.fromStored(startAt), frequency, interval, from - anchor).toLocalDate()
        }.getOrNull()
    }

    private fun cycleChanges(newer: JsonObject, older: JsonObject): List<HistoryChange> {
        val state = (newer["state"] as? JsonPrimitive)?.contentOrNull ?: return emptyList()
        val oldState = (older["state"] as? JsonPrimitive)?.contentOrNull
        if (state == oldState) return emptyList()
        val ruleUid = (newer["ruleUid"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val cycle = (newer["cycle"] as? JsonPrimitive)?.intOrNull
        val date = cycle?.let { cycleDueDate(ruleUid, it) }?.format(DATE) ?: cycle?.let { "cycle ${it + 1}" } ?: "cycle"
        val before = if (oldState == null) NONE else "No"
        return when (state) {
            "SKIPPED" -> listOf(HistoryChange("Skipped $date", before, "Yes"))
            "RECORDED" -> listOf(HistoryChange("Added $date", before, "Yes"))
            "KEPT" -> listOf(HistoryChange("Deleted, outstanding kept", before, date))
            else -> emptyList()
        }
    }

    private fun pauseChanges(newer: JsonObject, older: JsonObject): List<HistoryChange> {
        fun instant(source: JsonObject, key: String): Long? = (source[key] as? JsonPrimitive)?.longOrNull
        fun date(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().format(DATE)
        val changes = mutableListOf<HistoryChange>()
        val pausedAt = instant(newer, "pausedAt")
        if (pausedAt != null && instant(older, "pausedAt") == null) {
            changes += HistoryChange("Paused", NONE, date(pausedAt))
        }
        val resumedAt = instant(newer, "resumedAt")
        if (resumedAt != null && instant(older, "resumedAt") == null) {
            changes += HistoryChange("Resumed", NONE, date(resumedAt))
        }
        return changes
    }

    private fun memberChanges(newer: JsonObject, older: JsonObject): List<HistoryChange> {
        fun person(source: JsonObject): String =
            (source["personUid"] as? JsonPrimitive)?.contentOrNull?.let { uidLabels[it] ?: "Linked entry ${it.take(8)}" } ?: NONE
        val before = person(older)
        val after = person(newer)
        return if (before == after) emptyList() else listOf(HistoryChange("For person", before, after))
    }

    /** A member's place in the list, counted from 1; nothing when one version has no order number. */
    private fun positionChanges(newer: JsonObject, older: JsonObject): List<HistoryChange> {
        fun position(source: JsonObject): Long? = (source["sortOrder"] as? JsonPrimitive)?.longOrNull?.plus(1)
        val before = position(older) ?: return emptyList()
        val after = position(newer) ?: return emptyList()
        return if (before == after) emptyList() else listOf(HistoryChange("Position", before.toString(), after.toString()))
    }

    private fun dateTime(t: LocalDateTime): String = "${t.format(DATE)} · ${t.format(TIME)}"

    private fun month(stored: Long): String? {
        val year = (stored / 100).toInt()
        val monthValue = (stored % 100).toInt()
        if (year !in 1..9999 || monthValue !in 1..12) return null
        return YearMonth.of(year, monthValue).format(MONTH)
    }

    companion object {
        private const val NONE = "—"

        /** Same styles as `ui.common.DateFormats.date` / `.time` / `.month`. */
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        private val MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy")

        private val ENUM_VALUE = Regex("^[A-Z][A-Z0-9_]*$")

        val MONEY_FIELDS = setOf("amount", "openingBalance", "limitAmount", "valueMinor", "shareAmount", "total", "creditLimit")

        /** Floating local date-times stored as epoch seconds (TransactionEntity, BillEntity, RecurringRuleEntity). */
        val FLOATING_TIME_FIELDS = setOf("occurredAt", "startAt", "billDate")

        /** Floating dates shown without a time (a card's balance date, an expiry date). */
        val FLOATING_DATE_FIELDS = setOf("balanceDate", "expiresOn", "validFrom", "usedOn", "pointsAsOf", "buyBy")

        private val STOCK_ENTITIES = setOf("stock_item", "shopping_item")

        private const val BILL_ITEM = "bill_item"

        /** uid fields of a stock or list item that are shown by name. */
        private val STOCK_UID_FIELDS = setOf("categoryUid", "mergedIntoUid", "stockItemUid")

        /** uid fields that mean something to the reader and are shown by name. */
        val SHOWN_UID_FIELDS = setOf("defaultPaymentAccountUid", "paymentMethodUid", "purposeUid")

        /** A payment method's linked and default accounts, shown by name. */
        val UID_LIST_FIELDS = setOf("accountUids", "defaultAccountUids")

        /** Real instants stored as epoch millis (Clock.millis()). */
        val INSTANT_FIELDS = setOf("createdAt", "updatedAt", "closedAt", "recordedAt", "lastSeenAt", "deletedAt")

        /** yyyyMM ints (BudgetEntity, MonthLockEntity). */
        val MONTH_FIELDS = setOf("month")

        val ENUM_FIELDS = setOf("type", "kind", "status", "role", "frequency", "executionMode", "amountMode", "cardPaymentType", "state", "priority")

        val HIDDEN_FIELDS = setOf(
            "id", "uid", "createdAt", "created_at", "updatedAt", "updated_at", "isPrivate", "is_private",
            "imageFile", "image_file", "ocrText", "ocr_text", "sortOrder", "sort_order",
            "colorArgb", "color_argb", "iconKey", "icon_key", "position", "tombstone",
            // Shown as part of "Repeats" (frequency).
            "interval",
            // Repeating rule internals: cycle numbers and the delete boundary (shown as dates where it matters).
            "trackedFromCycle", "effectiveFromCycle", "anchorCycle", "endCycle", "cycle", "fromCycle", "toCycle",
            "state", "pausedAt", "resumedAt",
            // Internal counters and app/sync format versions.
            "postedCount", "useCount", "syncFormat", "appVersionCode", "snapshotFormat", "snapshot_format",
            // v8: whether a bill line's stock link was chosen; older versions don't have it.
            "stockPicked",
            // Derived from the name.
            "nameKey",
        )

        private val FIELD_LABELS = mapOf(
            "isRefund" to "Refund",
            "includeInTotal" to "Include in total balance",
            "limitAmount" to "Limit",
            "valueMinor" to "Value",
            "shareAmount" to "Share",
            "frequency" to "Repeats",
            ExpenseLinesText.FIELD to ExpenseLinesText.LABEL,
            "appVersionName" to "App version",
            "creditLimit" to "Credit limit",
            "balanceDate" to "Balance date",
            "statementDay" to "Statement day",
            "paymentDueDays" to "Payment due after",
            "defaultPaymentAccountUid" to "Default payment account",
            "executionMode" to "When due",
            "amountMode" to "Amount type",
            "billOffsetDays" to "Bill date, days before due",
            "deletedAt" to "Deleted",
            "cardPaymentType" to "Payment type",
            "reminderDays" to "Reminder settings updated",
            "paused" to "Paused",
            // v8 stock and list items.
            "quantityMilli" to "Quantity",
            "lowStockMilli" to "Low stock level",
            "packMilli" to "Pack size",
            "packUnit" to "Pack unit",
            "keepDays" to "Keeps for (days)",
            "buyBy" to "Buy by",
            "categoryUid" to "Category",
            "mergedIntoUid" to "Merged into",
            "stockItemUid" to "Stock item",
            "paymentMethodUid" to "Payment method",
            "purposeUid" to "Purpose",
            "accountUids" to "Accounts",
            "defaultAccountUids" to "Default for",
            "expiresOn" to "Expiry date",
            "state" to "Status",
        )

        /** The choices of "Remind me"; null = off. */
        private fun reminderLabel(days: Int?): String = when (days) {
            null -> "Off"
            0 -> "On the day"
            1 -> "1 day before"
            else -> "$days days before"
        }

        /** Same labels as `ui.common.label()` for [AccountType] (kept in step by a unit test). */
        fun accountTypeLabel(type: AccountType): String = when (type) {
            AccountType.CASH -> "Cash"
            AccountType.SAVINGS -> "Savings account"
            AccountType.CURRENT -> "Current account"
            AccountType.CREDIT_CARD -> "Credit card"
            AccountType.INVESTMENT -> "Investment"
            AccountType.OTHER -> "Other"
            AccountType.GIFT_CARD -> "Gift card"
            AccountType.RELOADABLE_CARD -> "Reloadable card"
        }

        /** Same labels as `ui.common.label()` for [PaymentMethodType] (kept in step by a unit test). */
        fun paymentMethodTypeLabel(type: PaymentMethodType): String = when (type) {
            PaymentMethodType.UPI -> "UPI"
            PaymentMethodType.CARD -> "Card"
            PaymentMethodType.WALLET_APP -> "Wallet app"
            PaymentMethodType.NET_BANKING -> "Net banking"
            PaymentMethodType.CASH -> "Cash"
            PaymentMethodType.OTHER -> "Other"
        }

        /** "CREDIT_CARD" -> "Credit card". */
        fun sentenceCase(value: String): String =
            value.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
    }
}

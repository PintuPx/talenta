package com.homebudget.app.ui.common

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import java.math.BigInteger

/** What Done in the item sheet gives back to the line: the plain amount text, quantity and unit (a [StockUnit] name). */
data class ItemSheetResult(val amountText: String, val quantityMilli: Long?, val unit: String?)

/** The units the sheet offers, in the order of the chips. */
internal val ItemSheetUnits = listOf(StockUnit.PCS, StockUnit.PACK, StockUnit.KG, StockUnit.G, StockUnit.L, StockUnit.ML)

internal const val QUANTITY_PROBLEM = "Use a quantity above 0, up to 3 decimals"
private val quantityPattern = Regex("^([0-9]+(?:\\.[0-9]{0,3})?|\\.[0-9]{1,3})$")

/**
 * What the item sheet edits, as plain text, so the arithmetic and checks are unit-tested without Compose.
 * Quantity, rate and amount are kept in step: a new quantity or rate works out the amount; a new amount
 * works out the rate; a typed `q × r` in the amount fills quantity and rate. The rate is never stored.
 * Other fields can be added next to these without changing the reducers.
 */
data class ItemSheetState(
    val quantityText: String = "",
    val rateText: String = "",
    val unit: String? = null,
    val amountText: String = "",
    val fractionDigits: Int = 2,
) {
    /** The typed quantity in thousandths, or null when empty or not a number; 0 and too large values are kept for the error. */
    private val quantityValue: Long?
        get() {
            val t = quantityText.trim()
            if (t.isEmpty() || !quantityPattern.matches(t)) return null
            val whole = t.substringBefore('.').ifEmpty { "0" }
            if (whole.length > 10) return null
            return whole.toLong() * 1000 + t.substringAfter('.', "").padEnd(3, '0').toLong()
        }

    /** A usable quantity (above 0, within the limit); null otherwise. */
    val quantityMilli: Long?
        get() = quantityValue?.takeIf { it in 1..LineQuantity.MAX_QUANTITY_MILLI }

    /** Message for the Quantity field; null when empty without a unit, or fine. */
    val quantityError: String?
        get() {
            if (quantityText.isBlank()) return LineQuantity.problem(null, unit)
            val v = quantityValue
            if (v == null || v <= 0) return QUANTITY_PROBLEM
            return LineQuantity.problem(v, unit)
        }

    private fun evaluate(text: String): ExpressionResult =
        AmountExpression.evaluate(text, allowNegative = false, maxFractionDigits = fractionDigits)

    /** The amount may be a `quantity × rate`, whose quantity has its own decimals; the rate is money. */
    private fun evaluateAmount(): ExpressionResult = LineQuantity.evaluate(amountText, fractionDigits)

    val rateMinor: Long? get() = (evaluate(rateText) as? ExpressionResult.Valid)?.minor
    val amountMinor: Long? get() = (evaluateAmount() as? ExpressionResult.Valid)?.minor

    val rateError: String?
        get() = if (rateText.isBlank()) null else evaluate(rateText).let { r ->
            if (r is ExpressionResult.Unfinished) null else amountWarning(r, fractionDigits)
        }

    val amountError: String?
        get() = if (amountText.isBlank()) null else evaluateAmount().let { r ->
            if (r is ExpressionResult.Unfinished) null else amountWarning(r, fractionDigits)
        }

    /** True when Done may apply: the quantity is fine and the amount is a valid amount above 0. */
    val canApply: Boolean get() = quantityError == null && rateError == null && amountMinor != null

    /** The quantity, rate and amount are all usable, so the equation can be shown. */
    private val hasEquation: Boolean get() = quantityMilli != null && rateMinor != null && amountMinor != null

    /** True when quantity × rate is not exactly whole minor units, or the amount is not that product. */
    val rounded: Boolean
        get() {
            val q = quantityMilli ?: return false
            val r = rateMinor ?: return false
            val step = BigInteger.TEN.pow(Money.MAX_FRACTION_DIGITS - fractionDigits)
            val exact = BigInteger.valueOf(q).multiply(BigInteger.valueOf(r))
                .mod(BigInteger.valueOf(1000).multiply(step)).signum() == 0
            return !exact || FinanceRules.lineAmount(q, r, fractionDigits) != amountMinor
        }

    /** "2.5 × ₹33.00 = ₹82.50", plus " · rounded" when rounding was needed; null until quantity, rate and amount are valid. */
    fun equation(format: (Long) -> String): String? {
        if (!hasEquation) return null
        return "${LineQuantity.formatQuantity(quantityMilli!!)} × ${format(rateMinor!!)} = ${format(amountMinor!!)}" +
            if (rounded) " · rounded" else ""
    }

    fun withQuantity(text: String): ItemSheetState {
        val s = copy(quantityText = text.take(14))
        val q = s.quantityMilli ?: return s
        val rate = s.rateMinor
        if (rate != null) {
            val amount = FinanceRules.lineAmount(q, rate, fractionDigits) ?: return s
            return s.copy(amountText = Money.toEditableText(amount))
        }
        return s.withRateFromAmount(q)
    }

    fun withRate(text: String): ItemSheetState {
        val s = copy(rateText = text.take(AmountExpression.MAX_LENGTH))
        val q = s.quantityMilli ?: return s
        val rate = s.rateMinor ?: return s
        val amount = FinanceRules.lineAmount(q, rate, fractionDigits) ?: return s
        return s.copy(amountText = Money.toEditableText(amount))
    }

    fun withAmount(text: String): ItemSheetState {
        val s = copy(amountText = text.take(AmountExpression.MAX_LENGTH))
        val typed = LineQuantity.parse(s.amountText, fractionDigits)
        if (typed != null) {
            return s.copy(
                quantityText = LineQuantity.formatQuantity(typed.quantityMilli),
                rateText = Money.toEditableText(typed.rateMinor),
            )
        }
        val q = s.quantityMilli ?: return s
        return s.withRateFromAmount(q)
    }

    private fun withRateFromAmount(q: Long): ItemSheetState {
        val amount = amountMinor ?: return this
        val rate = LineQuantity.rate(amount, q, fractionDigits)
        return if (rate > 0) copy(rateText = Money.toEditableText(rate)) else this
    }

    /** The amount field was left: a typed sum becomes its result. */
    fun commitAmount(): ItemSheetState {
        val r = evaluateAmount()
        return if (r is ExpressionResult.Valid && r.wasExpression) copy(amountText = Money.toEditableText(r.minor)) else this
    }

    /** One unit at a time; tapping the selected one again means no unit. */
    fun withUnit(name: String): ItemSheetState = copy(unit = if (unit == name) null else name)

    /** Clear quantity: quantity, rate and unit go; the amount is kept. */
    fun cleared(): ItemSheetState = commitAmount().copy(quantityText = "", rateText = "", unit = null)

    /** What Done applies to the line; null while [canApply] is false. */
    fun result(): ItemSheetResult? {
        if (!canApply) return null
        val q = quantityMilli
        return ItemSheetResult(Money.toEditableText(amountMinor!!), q, unit.takeIf { q != null })
    }

    companion object {
        /** The sheet for a line: its quantity and unit, its amount, and the rate worked out from them. */
        fun forLine(amountText: String, quantityMilli: Long?, unit: String?, fractionDigits: Int): ItemSheetState {
            val amount = (LineQuantity.evaluate(amountText, fractionDigits) as? ExpressionResult.Valid)?.minor
            val plain = amount?.let(Money::toEditableText) ?: amountText
            val base = ItemSheetState(
                quantityText = quantityMilli?.let(LineQuantity::formatQuantity).orEmpty(),
                unit = unit, amountText = plain, fractionDigits = fractionDigits,
            )
            return if (quantityMilli != null && amount != null) base.withRateFromAmount(quantityMilli) else base
        }

        val Saver = listSaver<ItemSheetState, String>(
            save = { listOf(it.quantityText, it.rateText, it.unit.orEmpty(), it.amountText, it.fractionDigits.toString()) },
            restore = { ItemSheetState(it[0], it[1], it[2].ifEmpty { null }, it[3], it[4].toInt()) },
        )
    }
}

/** Title of the sheet: "Rice · line 2", or "Item · line 2" when the line has no item text. */
fun itemSheetTitle(item: String, lineNumber: Int): String = "${item.trim().ifEmpty { "Item" }} · line $lineNumber"

/** The suffix shown next to a line's amount: "· 5 pcs"; null without a quantity. */
fun quantitySuffix(quantityMilli: Long?, unit: String?): String? =
    quantityMilli?.let { "· " + LineQuantity.label(it, unit) }

/**
 * The item sheet (a bottom sheet) for one line. Done hands the plain amount, quantity and unit back; dismissing
 * the sheet changes nothing. With [readOnly] the values are shown and only Close is offered. [stock] is the line's
 * Stock part; its actions apply to the line at once, not with Done.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemSheet(
    title: String,
    initial: ItemSheetState,
    currencySymbol: String,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onDone: (ItemSheetResult) -> Unit,
    stock: (@Composable () -> Unit)? = null,
) {
    var state by rememberSaveable(stateSaver = ItemSheetState.Saver) { mutableStateOf(initial) }
    val controller = rememberAmountInputController()
    val formatter = LocalMoneyFormatter.current
    val unitLabel = LineQuantity.unitOf(state.unit)?.label
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 16.dp).testTag("itemSheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("itemSheetTitle"))
            OutlinedTextField(
                value = state.quantityText,
                onValueChange = { state = state.withQuantity(it) },
                label = { Text("Quantity") },
                isError = state.quantityError != null,
                supportingText = state.quantityError?.let { { Text(it) } },
                readOnly = readOnly,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().testTag("itemSheetQuantity"),
            )
            AmountField(
                value = state.rateText,
                onValueChange = { state = state.withRate(it) },
                onCommit = {},
                label = if (unitLabel != null) "Rate (per $unitLabel)" else "Rate",
                prefix = currencySymbol,
                error = state.rateError,
                preview = null,
                decimalKeyboard = state.fractionDigits > 0,
                controller = controller,
                modifier = Modifier.fillMaxWidth(),
                testTag = "itemSheetRate",
                readOnly = readOnly,
            )
            AmountOperatorRowUnderField(controller, "itemSheetRate")
            Text("Unit", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ItemSheetUnits.forEach { u ->
                    FilterChip(
                        selected = state.unit == u.name,
                        onClick = { if (!readOnly) state = state.withUnit(u.name) },
                        label = { Text(u.label) },
                        modifier = Modifier.testTag("itemSheetUnit_${u.name}"),
                    )
                }
            }
            AmountField(
                value = state.amountText,
                onValueChange = { state = state.withAmount(it) },
                onCommit = { state = state.commitAmount() },
                label = "Amount (what you paid)",
                prefix = currencySymbol,
                error = state.amountError,
                preview = null,
                decimalKeyboard = state.fractionDigits > 0,
                controller = controller,
                modifier = Modifier.fillMaxWidth(),
                testTag = "itemSheetAmount",
                readOnly = readOnly,
            )
            AmountOperatorRowUnderField(controller, "itemSheetAmount")
            state.equation { formatter.format(it) }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("itemSheetEquation"))
            }
            stock?.invoke()
            if (readOnly) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("itemSheetClose")) { Text("Close") }
                }
            } else {
                FilledTonalButton(
                    onClick = { state = state.cleared() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("itemSheetClear"),
                ) { Text("Clear quantity") }
                Button(
                    onClick = { state.result()?.let(onDone) },
                    enabled = state.canApply,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("itemSheetDone"),
                ) { Text("Done") }
            }
            AmountOperatorRow(controller)
        }
    }
}

/** TalkBack text of the item icon on a line. */
fun itemIconDescription(lineNumber: Int): String = "Item details for line $lineNumber"

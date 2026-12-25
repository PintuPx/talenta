package com.homebudget.app.ui.edit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.common.label
import com.homebudget.app.ui.theme.LocalFinanceColors
import java.time.format.DateTimeFormatter

private val dueFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")

/** The statement figures above the payment fields (layouts B9-2 and B9-4). */
@Composable
internal fun CardPaymentPanel(state: EditFormState) {
    val figures = state.cardStatement ?: return
    val fmt = LocalMoneyFormatter.current

    Column(Modifier.fillMaxWidth().testTag("paymentStatement")) {
        when (figures) {
            is CardStatementFigures.Unavailable -> Note(figures.reason.label())
            is CardStatementFigures.Available -> {
                val wasDue = state.cardWasDue
                if (wasDue != null) {
                    Text(
                        "Was due ${dueFormat.format(wasDue)}",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleSmall,
                    )
                } else if (figures.leftToPay > 0L && !figures.covered) {
                    Text("Statement due · ${dueFormat.format(figures.dueDate)}")
                }
                state.cardDue?.takeIf { it != figures.dueDate && !figures.covered }?.let { Text("Next due · ${dueFormat.format(it)}") }
                Figure("Statement balance", fmt.format(figures.statementAmount), HelpIds.CARD_STATEMENT_AMOUNT)
                Figure("Paid so far", fmt.format(figures.paymentsAfter), HelpIds.CARD_PAID_SO_FAR)
                Figure("Left to pay", fmt.format(if (figures.covered) 0L else figures.leftToPay), HelpIds.CARD_LEFT_TO_PAY, LocalFinanceColors.current.expense)
                if (figures.nothingDue || figures.covered) Note("No balance due")
                if (figures.paid) Note(if (figures.outstanding > 0L) "Statement paid. New purchases may remain" else "Statement paid")
            }
        }
        Figure("Owed now", fmt.format(figures.outstanding))
        (figures as? CardStatementFigures.Available)?.spending?.let {
            Column(Modifier.testTag("paymentCycleSpending")) {
                Figure("Cycle spending", fmt.format(it.totals.netExpense), HelpIds.CARD_CYCLE_SPENDING)
                Note("Purchases in the last statement's cycle; not the amount left to pay.")
            }
        }
    }
}

/**
 * Statement due or Full outstanding (layouts B9-4 and B9-5); hidden when [EditFormState.paymentType] is null.
 * [onRepeatForm]: the line below explains the choice; on Record payment it gives the suggested amount or why there is none.
 */
@Composable
internal fun CardPaymentTypeField(
    state: EditFormState,
    actions: EditFormActions,
    locked: Boolean,
    onRepeatForm: Boolean = false,
) {
    val selected = state.paymentType ?: return

    Column(Modifier.fillMaxWidth().testTag("paymentType")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Payment type", style = MaterialTheme.typography.titleSmall)
            HelpIcon(HelpIds.PAYMENT_PAYMENT_TYPE)
        }
        Column(Modifier.selectableGroup()) {
            CardPaymentType.entries.forEach { type ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("paymentType_${type.name}")
                        .selectable(
                            selected = type == selected,
                            enabled = !locked,
                            role = Role.RadioButton,
                            onClick = { actions.onPaymentType(type) },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(selected = type == selected, onClick = null, enabled = !locked)
                    Text(if (type == CardPaymentType.STATEMENT_DUE) "Statement due" else "Full outstanding")
                }
            }
        }
        if (onRepeatForm) {
            Note(
                if (selected == CardPaymentType.STATEMENT_DUE) {
                    "Uses the unpaid amount from the closed statement."
                } else {
                    "Uses the total owed, including new purchases."
                },
            )
        } else {
            state.cardStatement?.let { figures ->
                val suggestion = FinanceRules.cardPaymentSuggestion(selected, figures)
                if (suggestion != null) {
                    Note("Suggested amount · ${LocalMoneyFormatter.current.format(suggestion)}")
                } else {
                    Text(
                        noSuggestionReason(figures),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("paymentTypeReason"),
                    )
                }
            }
        }
    }
}

/** Opens the ordinary new repeating transfer for this card. */
@Composable
internal fun RepeatPaymentRow(actions: EditFormActions, locked: Boolean) {
    OutlinedCard(
        Modifier
            .fillMaxWidth()
            .testTag("repeatThisPayment")
            .clickable(enabled = !locked, role = Role.Button) { actions.onRepeatPayment() },
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("Repeat this payment", style = MaterialTheme.typography.titleSmall)
            Text("Set up a recurring payment rule.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun noSuggestionReason(figures: CardStatementFigures): String = when {
    figures.outstanding <= 0L -> "Nothing is owed on this card."
    figures is CardStatementFigures.Unavailable -> figures.reason.label()
    else -> "Nothing is left to pay on the statement."
}

@Composable
private fun Figure(name: String, value: String, helpId: String? = null, color: Color = Color.Unspecified) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f, fill = false))
            helpId?.let { HelpIcon(it) }
        }
        Text(value, color = color)
    }
    HorizontalDivider()
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

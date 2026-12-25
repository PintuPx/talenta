package com.homebudget.app.ui.reports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.finance.MethodSpend
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.ui.common.LocalMoneyFormatter

/**
 * One line of the payment method report. [methodId] set: a method. Only [accountId] set: a card (credit, gift or
 * reloadable) or cash account used without a method. Both null: Not set.
 */
data class MethodLine(
    val methodId: Long?,
    val name: String,
    val active: Boolean,
    val count: Int,
    val gross: Long,
    val refunds: Long,
    val net: Long,
    val accountId: Long? = null,
) {
    val isNotSet: Boolean get() = methodId == null && accountId == null
}

internal const val NOT_SET_LABEL = "Not set"

/** Accounts whose expenses without a method get a line of their own, under the account's name. */
internal fun directAccountIds(accounts: List<Account>): Set<Long> =
    accounts.filter { it.type == AccountType.CREDIT_CARD || it.type == AccountType.CASH || it.type.isStoredValueCard }
        .mapTo(HashSet()) { it.id }

/**
 * The report lines in the order of [spends], with "Not set" last and always present. A line without any spending
 * or refund is left out.
 */
internal fun toMethodLines(spends: List<MethodSpend>, methods: List<PaymentMethod>, accounts: List<Account>): List<MethodLine> {
    val methodsById = methods.associateBy { it.id }
    val accountsById = accounts.associateBy { it.id }
    val lines = spends.map { s ->
        val method = s.methodId?.let(methodsById::get)
        val name = when {
            s.methodId != null -> method?.name ?: "Unknown payment method"
            s.accountId != null -> accountsById[s.accountId]?.name ?: "Unknown account"
            else -> NOT_SET_LABEL
        }
        MethodLine(s.methodId, name, method?.active ?: true, s.count, s.gross, s.refunds, s.net, s.accountId)
    }
    val notSet = lines.firstOrNull { it.isNotSet } ?: MethodLine(null, NOT_SET_LABEL, true, 0, 0, 0, 0)
    return lines.filter { !it.isNotSet && (it.gross != 0L || it.refunds != 0L) } + notSet
}

internal fun transactionCountLabel(count: Int): String = if (count == 1) "1 transaction" else "$count transactions"

/** The body of the "Spending by payment method" card. */
@Composable
internal fun MethodReportSection(lines: List<MethodLine>, onOpen: (MethodLine) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag("methodReport")) {
        lines.forEachIndexed { i, line ->
            if (i > 0) HorizontalDivider()
            val tag = when {
                line.methodId != null -> "methodLine_${line.methodId}"
                line.accountId != null -> "methodLine_account_${line.accountId}"
                else -> "methodLine_none"
            }
            // Clickable merges the texts, so TalkBack reads the line as one.
            MethodLineContent(
                line,
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = "Show expenses") { onOpen(line) }
                    .heightIn(min = 48.dp)
                    .padding(vertical = 8.dp)
                    .testTag(tag),
            )
        }
    }
}

/** Name, net in large text, then spent, refunds and the number of transactions. */
@Composable
internal fun MethodLineContent(line: MethodLine, modifier: Modifier = Modifier) {
    val fmt = LocalMoneyFormatter.current
    Column(modifier) {
        Text(if (line.active) line.name else "${line.name} · Inactive", style = MaterialTheme.typography.bodyLarge)
        Text(fmt.format(line.net), style = MaterialTheme.typography.headlineSmall)
        Text(
            "Spent ${fmt.format(line.gross)} · Refunds ${fmt.format(line.refunds)} · ${transactionCountLabel(line.count)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

package com.homebudget.app.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.theme.LocalFinanceColors

/**
 * The one line under an expense or bill line. It only informs; [readOnly] is for a closed month. The underline shows
 * that it opens the item details; the help icon beside Check quantity is a separate button.
 */
@Composable
fun StockMarkLine(mark: StockMark, onClick: () -> Unit, modifier: Modifier = Modifier, readOnly: Boolean = false) {
    val name = if (mark.itemUid == null) "New item" else mark.itemName.orEmpty()
    val warning = LocalFinanceColors.current.warning
    val text = buildAnnotatedString {
        withStyle(SpanStyle(textDecoration = if (readOnly) null else TextDecoration.Underline)) { append("Stock: $name") }
        if (mark.checkQuantity) {
            append(", ")
            withStyle(SpanStyle(color = warning)) { append("Check quantity") }
        }
    }
    val spoken = if (readOnly) text.text else "${text.text}. Opens item details"
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f, fill = false)
                .then(if (readOnly) Modifier else Modifier.clickable(onClick = onClick))
                .semantics(mergeDescendants = true) { contentDescription = spoken }
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Outlined.Inventory2, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
        if (mark.checkQuantity) HelpIcon(HelpIds.STOCK_CHECK_QUANTITY)
    }
}

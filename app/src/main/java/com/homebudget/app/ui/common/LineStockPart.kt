package com.homebudget.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.theme.LocalFinanceColors

/**
 * The Stock part of the item sheet (layout 10). [readOnly] is for a closed month: the status line only.
 * [busy]: Add to stock is running, so a second tap does nothing.
 */
@Composable
fun LineStockPart(
    state: LineStock,
    onAddToStock: () -> Unit,
    onChooseOther: () -> Unit,
    onNotStock: () -> Unit,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    busy: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        Text(
            "Stock",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.fillMaxWidth().background(scheme.secondaryContainer)
                .padding(horizontal = 12.dp, vertical = 8.dp).semantics { heading() },
            color = scheme.onSecondaryContainer,
        )
        val checkQuantity = when (state) {
            is LineStock.Linked -> {
                val green = LocalFinanceColors.current.income
                // In a closed month nothing is saved any more, so it only names the item.
                val text = if (readOnly) "Stock: ${state.name}" else "Added to ${state.name} when you save"
                Status(Icons.Filled.CheckCircle, green, text, HelpIds.STOCK_RECORDED_AND_ESTIMATED, textColor = green)
                state.checkQuantity
            }
            is LineStock.NewItem -> {
                val text = if (readOnly) "Stock: New item" else "New stock item when you save"
                Status(Icons.Filled.AddCircle, scheme.primary, text)
                state.checkQuantity
            }
            LineStock.NotStock -> {
                Status(Icons.Outlined.Block, scheme.onSurfaceVariant, "Not a stock item")
                false
            }
            LineStock.NotInStock -> {
                Status(Icons.Outlined.Block, scheme.onSurfaceVariant, "Not in stock", HelpIds.STOCK_NOT_IN_STOCK)
                false
            }
        }
        if (readOnly) return@Column
        if (checkQuantity) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Check quantity", color = LocalFinanceColors.current.warning, modifier = Modifier.weight(1f))
                HelpIcon(HelpIds.STOCK_CHECK_QUANTITY)
            }
        }
        val outOfStock = state == LineStock.NotStock || state == LineStock.NotInStock
        if (outOfStock) {
            Button(onClick = onAddToStock, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Filled.AddCircle, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text("Add to stock")
            }
        }
        if (!outOfStock) HorizontalDivider()
        Action(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Choose another item", !busy, onChooseOther)
        if (!outOfStock) {
            HorizontalDivider()
            Action(Icons.Outlined.Block, "Not a stock item", !busy, onNotStock)
        }
    }
}

@Composable
private fun Status(icon: ImageVector, tint: Color, text: String, helpId: String? = null, textColor: Color = Color.Unspecified) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(text, color = textColor, modifier = Modifier.weight(1f))
        if (helpId != null) HelpIcon(helpId)
    }
}

@Composable
private fun Action(icon: ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null)
        Text(text)
    }
}

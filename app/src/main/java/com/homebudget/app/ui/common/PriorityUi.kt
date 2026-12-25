package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import com.homebudget.app.R
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.ui.theme.LocalFinanceColors

// The one mapping from a priority to its words, icon and colour: field, rows, filters and the Stock list.

internal val ShoppingPriority.label: String
    get() = when (this) {
        ShoppingPriority.MUST_BUY -> "Must buy"
        ShoppingPriority.NEEDED -> "Needed"
        ShoppingPriority.NICE_TO_HAVE -> "Nice to have"
    }

internal val ShoppingPriority.hint: String
    get() = when (this) {
        ShoppingPriority.MUST_BUY -> "High priority, essential"
        ShoppingPriority.NEEDED -> "Normal priority, default"
        ShoppingPriority.NICE_TO_HAVE -> "Low priority, can wait"
    }

@Composable
internal fun priorityIcon(priority: ShoppingPriority): ImageVector = ImageVector.vectorResource(
    when (priority) {
        ShoppingPriority.MUST_BUY -> R.drawable.ic_alert_octagon
        ShoppingPriority.NEEDED -> R.drawable.ic_alert_circle
        ShoppingPriority.NICE_TO_HAVE -> R.drawable.ic_bookmark
    },
)

@Composable
internal fun priorityColor(priority: ShoppingPriority): Color = when (priority) {
    ShoppingPriority.MUST_BUY -> LocalFinanceColors.current.expense
    ShoppingPriority.NEEDED -> LocalFinanceColors.current.warning
    ShoppingPriority.NICE_TO_HAVE -> LocalFinanceColors.current.transfer
}

/** Icon and words, never colour alone. */
@Composable
internal fun PriorityTag(priority: ShoppingPriority, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(priorityIcon(priority), contentDescription = null, tint = priorityColor(priority), modifier = Modifier.size(16.dp))
        Text(priority.label, style = MaterialTheme.typography.bodySmall, color = priorityColor(priority))
    }
}

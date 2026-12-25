package com.homebudget.app.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.ui.theme.LocalStatusColors
import com.homebudget.app.ui.theme.StatusColor
import com.homebudget.app.ui.theme.StatusColors

/** The word of a status, on pills, rows and in the status help. */
fun statusWord(status: CycleStatus): String = when (status) {
    CycleStatus.FORECAST -> "Forecast"
    CycleStatus.OPEN -> "Open"
    CycleStatus.OVERDUE -> "Overdue"
    CycleStatus.NOT_RECEIVED -> "Not received"
    CycleStatus.LATE -> "Late"
    CycleStatus.PAID -> "Paid"
    CycleStatus.RECEIVED -> "Received"
    CycleStatus.SKIPPED -> "Skipped"
    CycleStatus.PAUSED -> "Paused"
}

/** The word of the Snoozed pill. */
const val SNOOZED_WORD = "Snoozed"

/** The colour of a status; the income words share the colour of their expense rank. */
fun StatusColors.of(status: CycleStatus): StatusColor = when (status) {
    CycleStatus.OVERDUE, CycleStatus.LATE -> overdue
    CycleStatus.OPEN, CycleStatus.NOT_RECEIVED -> open
    CycleStatus.FORECAST -> forecast
    CycleStatus.PAID, CycleStatus.RECEIVED -> paid
    CycleStatus.SKIPPED -> skipped
    CycleStatus.PAUSED -> paused
}

/** The icon of a status pill; the pause icon is for Paused only. */
fun statusIcon(status: CycleStatus): ImageVector = when (status) {
    CycleStatus.OVERDUE, CycleStatus.LATE -> Icons.Filled.PriorityHigh
    CycleStatus.OPEN, CycleStatus.NOT_RECEIVED -> Icons.Outlined.Circle
    CycleStatus.FORECAST -> Icons.Filled.CalendarToday
    CycleStatus.PAID, CycleStatus.RECEIVED -> Icons.Filled.Check
    CycleStatus.SKIPPED -> Icons.Filled.SkipNext
    CycleStatus.PAUSED -> Icons.Filled.Pause
}

/** The status as an icon and a word (D3.2); colour never carries the meaning alone. */
@Composable
fun StatusChip(status: CycleStatus, modifier: Modifier = Modifier) {
    val color = LocalStatusColors.current.of(status)
    Surface(
        color = color.fill,
        contentColor = color.onFill,
        border = BorderStroke(1.dp, color.outline),
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        PillContent(statusIcon(status), statusWord(status))
    }
}

/** Shown beside the status while a snoozed reminder waits. It is not a status and has no status colour. */
@Composable
fun SnoozedChip(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surface,
        contentColor = scheme.onSurface,
        border = BorderStroke(1.dp, scheme.outline),
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        PillContent(Icons.Filled.Notifications, SNOOZED_WORD)
    }
}

@Composable
private fun PillContent(icon: ImageVector, word: String) {
    Row(
        Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
        Text(word, style = MaterialTheme.typography.labelMedium)
    }
}

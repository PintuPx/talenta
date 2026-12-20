package com.homebudget.app.ui.recurring

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.recurring.DotKind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle

/**
 * Month header (arrows, 48 dp), weekday row, day cells and legend of the repeating calendar (M050-15). Today is
 * outlined, the selected date is filled, a dot sits under dates with items (hollow when all are paid, skipped or
 * paused). Cells are at least 48 dp and grow with the font. Tapping a date only changes the selection.
 */
@Composable
fun CalendarGrid(
    month: YearMonth,
    firstDayOfWeek: DayOfWeek,
    selected: LocalDate,
    today: LocalDate,
    dots: Map<LocalDate, DotKind>,
    itemCounts: Map<LocalDate, Int>,
    onSelect: (LocalDate) -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val cells = dayCells(month, firstDayOfWeek, selected, today, dots, itemCounts)
    Column(modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPreviousMonth, modifier = Modifier.size(48.dp).testTag("calendarPreviousMonth")) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
            }
            Text(
                CalendarText.monthTitle(month),
                modifier = Modifier.weight(1f).semantics { heading() }.testTag("calendarMonthTitle"),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            IconButton(onClick = onNextMonth, modifier = Modifier.size(48.dp).testTag("calendarNextMonth")) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month")
            }
        }
        Row(Modifier.fillMaxWidth()) {
            for (i in 0 until 7) {
                val day = firstDayOfWeek.plus(i.toLong())
                Text(
                    day.getDisplayName(TextStyle.NARROW, locale),
                    modifier = Modifier.weight(1f).clearAndSetSemantics { },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { cell ->
                    if (cell == null) {
                        Spacer(Modifier.weight(1f).defaultMinSize(minHeight = 48.dp))
                    } else {
                        DayCellView(cell, onSelect, Modifier.weight(1f))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(DotKind.ITEMS, MaterialTheme.colorScheme.primary)
            Text(
                "  Dates with repeating items",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(DotKind.MUTED, MaterialTheme.colorScheme.primary)
            Text(
                "  Only paid, skipped or paused",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DayCellView(cell: DayCell, onSelect: (LocalDate) -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val description = CalendarText.dayDescription(cell)
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("day_${cell.date}")
            .semantics(mergeDescendants = true) {
                contentDescription = description
                selected = cell.isSelected
            }
            .clickable(role = Role.Button) { onSelect(cell.date) },
        contentAlignment = Alignment.Center,
    ) {
        val shape = CircleShape
        val fill = if (cell.isSelected) Modifier.background(scheme.primary, shape) else Modifier
        val outline = if (cell.isToday) Modifier.border(BorderStroke(2.dp, scheme.primary), shape) else Modifier
        Column(
            modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp).then(fill).then(outline).padding(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                cell.date.dayOfMonth.toString(),
                modifier = Modifier.clearAndSetSemantics { },
                style = MaterialTheme.typography.bodyMedium,
                color = if (cell.isSelected) scheme.onPrimary else scheme.onSurface,
            )
            if (cell.dot != null) {
                Dot(cell.dot, if (cell.isSelected) scheme.onPrimary else scheme.primary)
            } else {
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun Dot(kind: DotKind, color: androidx.compose.ui.graphics.Color) {
    val base = Modifier.size(6.dp)
    Box(
        if (kind == DotKind.ITEMS) base.background(color, CircleShape)
        else base.border(BorderStroke(1.dp, color), CircleShape),
    )
}

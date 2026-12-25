package com.homebudget.app.ui.recurring

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.DayMark
import com.homebudget.app.ui.common.of
import com.homebudget.app.ui.theme.LocalStatusColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle

/** What a day's badge shows, as "STATUS:number". For tests; TalkBack reads the date's description instead. */
val DayBadgeKey = SemanticsPropertyKey<String>("CalendarDayBadge")

/**
 * Month header (arrows, 48 dp), weekday row, day cells and the key of the repeating calendar. A date with items has one
 * badge with their number in the colour of the most urgent status. The selected date is a tinted square and today is
 * outlined, each on its own. Cells are at least 48 dp high and grow with the font; other months' cells are blank.
 * Tapping a date only changes the selection.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalendarGrid(
    month: YearMonth,
    firstDayOfWeek: DayOfWeek,
    selected: LocalDate,
    today: LocalDate,
    marks: Map<LocalDate, DayMark>,
    onSelect: (LocalDate) -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val cells = dayCells(month, firstDayOfWeek, selected, today, marks)
    Column(modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        // Top aligned, so the icons stay in place when a long month name wraps.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            IconButton(onClick = onPreviousMonth, modifier = Modifier.size(48.dp).testTag("calendarPreviousMonth")) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
            }
            // Decorative: no action and no description.
            Box(Modifier.width(24.dp).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.testTag("calendarMonthIcon"))
            }
            Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                Text(
                    CalendarText.monthTitle(month),
                    modifier = Modifier.fillMaxWidth().semantics { heading() }.testTag("calendarMonthTitle"),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.width(24.dp))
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
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).testTag("calendarKey"),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CalendarText.KEY_STATUSES.forEach { KeyEntry(it) }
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
                cell.mark?.let { this[DayBadgeKey] = "${it.top}:${CalendarText.badgeText(it.count)}" }
            }
            .clickable(role = Role.Button) { onSelect(cell.date) },
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(8.dp)
        val fill = if (cell.isSelected) Modifier.background(scheme.primaryContainer, shape) else Modifier
        val outline = if (cell.isToday) Modifier.border(BorderStroke(2.dp, scheme.primary), shape) else Modifier
        Column(
            modifier = Modifier.fillMaxWidth().padding(1.dp).defaultMinSize(minHeight = 46.dp)
                .then(fill).then(outline).padding(vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                cell.date.dayOfMonth.toString(),
                modifier = Modifier.clearAndSetSemantics { },
                style = MaterialTheme.typography.bodyMedium,
                color = if (cell.isSelected) scheme.onPrimaryContainer else scheme.onSurface,
            )
            Badge(cell.mark)
        }
    }
}

/** Without a [mark] it only keeps its place, so the numbers of a week stay in line at any font size. */
@Composable
private fun Badge(mark: DayMark?) {
    val color = LocalStatusColors.current.of(mark?.top ?: CycleStatus.PAUSED)
    val shape = CircleShape
    Box(
        Modifier.alpha(if (mark == null) 0f else 1f)
            .defaultMinSize(minWidth = 20.dp, minHeight = 18.dp)
            .background(color.fill, shape)
            .border(BorderStroke(1.dp, color.outline), shape)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            CalendarText.badgeText(mark?.count ?: 0),
            modifier = Modifier.clearAndSetSemantics { },
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = color.onFill,
        )
    }
}

/** One status of the key: its colour and its word. */
@Composable
private fun KeyEntry(status: CycleStatus) {
    val color = LocalStatusColors.current.of(status)
    Row(
        Modifier.testTag("key_$status").semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            Modifier.size(8.dp).background(color.fill, CircleShape).border(BorderStroke(1.dp, color.outline), CircleShape),
        )
        Text(
            CalendarText.statusWord(status),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

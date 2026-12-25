package com.homebudget.app.ui.common.help

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.core.ui.R
import com.homebudget.app.domain.help.HelpEntry
import com.homebudget.app.domain.help.HelpMenu
import com.homebudget.app.domain.help.HelpSearch
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.ui.common.SNOOZED_WORD
import com.homebudget.app.ui.common.SnoozedChip
import com.homebudget.app.ui.common.StatusChip
import com.homebudget.app.ui.common.statusWord

/**
 * The one explanation sheet: a heading, the text (scrolls when long) and a Close button. It only shows text;
 * it never saves, posts or changes anything, and the screen under it keeps every typed value.
 * [fullyOpen]: a long text opens at its full height instead of half, so the buttons are in view at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpSheet(
    title: String,
    body: String,
    onDismiss: () -> Unit,
    extraAction: (@Composable () -> Unit)? = null,
    statusRows: Boolean = false,
    fullyOpen: Boolean = false,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = fullyOpen)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }.testTag("helpSheetTitle"),
            )
            Column(Modifier.weight(1f, fill = false).padding(vertical = 12.dp).verticalScroll(rememberScrollState())) {
                if (statusRows) {
                    StatusHelpRows(body, Modifier.testTag("helpSheetBody"))
                } else {
                    Text(body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("helpSheetBody"))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                extraAction?.invoke()
                Button(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).testTag("helpSheetClose")) { Text("Close") }
            }
        }
    }
}

/** The sheet for one topic. */
@Composable
internal fun HelpTopicSheet(
    topic: HelpTopic,
    onDismiss: () -> Unit,
    extraAction: (@Composable () -> Unit)? = null,
    fullyOpen: Boolean = false,
) {
    HelpSheet(
        stringResource(topic.title),
        stringResource(topic.text),
        onDismiss,
        extraAction,
        statusRows = topic.id == HelpIds.CALENDAR_STATUS,
        fullyOpen = fullyOpen,
    )
}

/**
 * The status labels as rows: each "Word: line" of [body] shows the status pill and then its line, one TalkBack item.
 * The line goes under the pill when it doesn't fit beside it. A line without a status word stays plain text.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusHelpRows(body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        body.lines().filter { it.isNotBlank() }.forEach { line ->
            val word = line.substringBefore(": ", "")
            val status = CycleStatus.entries.firstOrNull { statusWord(it) == word }
            if (status == null && word != SNOOZED_WORD) {
                Text(line, style = MaterialTheme.typography.bodyMedium)
            } else {
                FlowRow(
                    Modifier.fillMaxWidth().testTag("helpStatusRow_$word").semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val centred = Modifier.align(Alignment.CenterVertically)
                    if (status != null) StatusChip(status, centred) else SnoozedChip(centred)
                    Text(line.substringAfter(": "), style = MaterialTheme.typography.bodyMedium, modifier = centred)
                }
            }
        }
    }
}

/**
 * Settings → Help: the topics as a hierarchy that follows the main menu ([HelpMenu]; groups without topics are
 * not shown). Tapping a group opens that level (its title, Back one level, Close); tapping a topic shows its
 * sheet, whose Back returns to the level it came from. Every topic is listed whatever the category switches say.
 * The path, the open topic and the search text are kept across rotation (plain strings, "/"-joined node ids).
 *
 * The search field covers every topic, whatever level is open. While it has text, the matches replace the level;
 * clearing it brings the level back. The text is only held here: it is never logged or stored.
 *
 * While searching in a short window (a phone on its side) everything scrolls together: with the keyboard open, the
 * title, the field and Close would otherwise leave no room for the matches. The list keeps Back and Close in view.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpListSheet(onDismiss: () -> Unit) {
    var pathText by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val saved = if (pathText.isEmpty()) emptyList() else pathText.split(PATH_SEPARATOR)
    // A saved path that no longer matches the menu falls back to the top level.
    val path = if (HelpMenu.resolve(saved) != null) saved else emptyList()
    val node = HelpMenu.resolve(path) ?: HelpMenu.root
    val atTop = path.isEmpty()
    val topic = selectedId?.let(HelpTopics::find)
    // Above the return below, so Back from a topic finds the matches where they were. New text starts at the top.
    val resultScroll = rememberSaveable(query, saver = ScrollState.Saver) { ScrollState(0) }
    if (topic != null) {
        HelpTopicSheet(
            topic = topic,
            onDismiss = onDismiss,
            extraAction = { BackButton { selectedId = null } },
            fullyOpen = true,
        )
        return
    }
    val searching = query.isNotBlank()
    val entries = helpEntries()
    val results = remember(query, entries) { HelpSearch.search(query, entries) }
    val scroll = if (searching) resultScroll else rememberScrollState()
    // The window's height, not what the keyboard leaves of it: opening the keyboard must not change the layout.
    val shortWindow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < SHORT_WINDOW
    val allScrolls = searching && shortWindow
    // Fully open, so the field and the matches stay above the keyboard.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().imePadding()
                .then(if (allScrolls) Modifier.verticalScroll(scroll) else Modifier)
                .padding(horizontal = 24.dp).padding(bottom = 16.dp),
        ) {
            Text(
                if (searching) HelpMenu.root.title else node.title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }.testTag("helpSheetTitle"),
            )
            HelpSearchField(query) { query = it }
            NoResultsLine(show = searching && results.isEmpty())
            // While searching it fills the sheet, so the field doesn't move when the number of matches changes.
            Column(
                (if (allScrolls) Modifier else Modifier.weight(1f, fill = searching))
                    .fillMaxWidth().padding(vertical = 8.dp)
                    .then(if (allScrolls) Modifier else Modifier.verticalScroll(scroll)),
            ) {
                if (searching) {
                    HelpSearchResults(results) { selectedId = it }
                } else {
                    node.topicIds.mapNotNull(HelpTopics::find).forEach { t ->
                        HelpMenuRow(stringResource(t.title), "helpTopic_${t.id}") { selectedId = t.id }
                    }
                    node.children.forEach { g ->
                        HelpMenuRow(g.title, "helpGroup_${g.id}") {
                            pathText = (path + g.id).joinToString(PATH_SEPARATOR)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (!atTop && !searching) BackButton { pathText = path.dropLast(1).joinToString(PATH_SEPARATOR) }
                Button(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).testTag("helpSheetClose")) { Text("Close") }
            }
        }
    }
}

private const val PATH_SEPARATOR = "/"
private const val PLACE_SEPARATOR = " › "
private const val MAX_QUERY = 100
private val SHORT_WINDOW = 480.dp

/** Every topic with its texts, in menu order. */
@Composable
private fun helpEntries(): List<HelpEntry> =
    HelpMenu.root.allTopicIds().mapNotNull(HelpTopics::find).mapIndexed { order, t ->
        HelpEntry(t.id, stringResource(t.title), stringResource(t.text), order)
    }

@Composable
private fun HelpSearchField(query: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = { onChange(it.take(MAX_QUERY)) },
        label = { Text(stringResource(R.string.help_search_label)) },
        singleLine = true,
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            {
                IconButton(onClick = { onChange("") }, modifier = Modifier.testTag("helpSearchClear")) {
                    Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.help_search_clear))
                }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("helpSearch"),
    )
}

/**
 * "No results", which TalkBack announces. The line is always there, empty and 1 dp high while there is nothing to
 * say: only a change of text in a live region that already exists is announced, not a new one.
 */
@Composable
private fun NoResultsLine(show: Boolean) {
    Text(
        if (show) stringResource(R.string.help_search_none) else "",
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("helpNoResults")
            .then(if (show) Modifier.padding(top = 20.dp) else Modifier.height(1.dp)),
    )
}

/** The matching topics, each with its place in the menu. */
@Composable
private fun HelpSearchResults(ids: List<String>, onOpen: (String) -> Unit) {
    ids.mapNotNull(HelpTopics::find).forEach { t ->
        HelpMenuRow(stringResource(t.title), "helpTopic_${t.id}", HelpMenu.placeOf(t.id).joinToString(PLACE_SEPARATOR)) { onOpen(t.id) }
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).testTag("helpSheetBack")) { Text("Back") }
}

@Composable
private fun HelpMenuRow(label: String, tag: String, place: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (place == null) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        } else {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                Text(place, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("›", style = MaterialTheme.typography.bodyLarge)
    }
}

package com.homebudget.app.ui.common.help

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.help.HelpMenu

/**
 * The one explanation sheet: a heading, the text (scrolls when long) and a Close button. It only shows text;
 * it never saves, posts or changes anything, and the screen under it keeps every typed value.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpSheet(
    title: String,
    body: String,
    onDismiss: () -> Unit,
    extraAction: (@Composable () -> Unit)? = null,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }.testTag("helpSheetTitle"),
            )
            Column(Modifier.weight(1f, fill = false).padding(vertical = 12.dp).verticalScroll(rememberScrollState())) {
                Text(body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("helpSheetBody"))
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
internal fun HelpTopicSheet(topic: HelpTopic, onDismiss: () -> Unit, extraAction: (@Composable () -> Unit)? = null) {
    HelpSheet(stringResource(topic.title), stringResource(topic.text), onDismiss, extraAction)
}

/**
 * Settings → Help: the topics as a hierarchy that follows the main menu ([HelpMenu]; groups without topics are
 * not shown). Tapping a group opens that level (its title, Back one level, Close); tapping a topic shows its
 * sheet, whose Back returns to the level it came from. Every topic is listed whatever the category switches say.
 * The path and the open topic are kept across rotation (plain strings, "/"-joined node ids).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpListSheet(onDismiss: () -> Unit) {
    var pathText by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val saved = if (pathText.isEmpty()) emptyList() else pathText.split(PATH_SEPARATOR)
    // A saved path that no longer matches the menu falls back to the top level.
    val path = if (HelpMenu.resolve(saved) != null) saved else emptyList()
    val node = HelpMenu.resolve(path) ?: HelpMenu.root
    val atTop = path.isEmpty()
    val topic = selectedId?.let(HelpTopics::find)
    if (topic != null) {
        HelpTopicSheet(
            topic = topic,
            onDismiss = onDismiss,
            extraAction = { BackButton { selectedId = null } },
        )
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
            Text(
                node.title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }.testTag("helpSheetTitle"),
            )
            Column(Modifier.weight(1f, fill = false).padding(vertical = 8.dp).verticalScroll(rememberScrollState())) {
                node.topicIds.mapNotNull(HelpTopics::find).forEach { t ->
                    HelpMenuRow(stringResource(t.title), "helpTopic_${t.id}") { selectedId = t.id }
                }
                node.children.forEach { g ->
                    HelpMenuRow(g.title, "helpGroup_${g.id}") {
                        pathText = (path + g.id).joinToString(PATH_SEPARATOR)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (!atTop) BackButton { pathText = path.dropLast(1).joinToString(PATH_SEPARATOR) }
                Button(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).testTag("helpSheetClose")) { Text("Close") }
            }
        }
    }
}

private const val PATH_SEPARATOR = "/"

@Composable
private fun BackButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).testTag("helpSheetBack")) { Text("Back") }
}

@Composable
private fun HelpMenuRow(label: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text("›", style = MaterialTheme.typography.bodyLarge)
    }
}

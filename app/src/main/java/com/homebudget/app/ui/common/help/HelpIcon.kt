package com.homebudget.app.ui.common.help

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.help.HelpCategory
import com.homebudget.app.domain.help.HelpSelection

/** The categories whose help icons show. Provided at the app root from the settings; default all five (previews, tests). */
val LocalEnabledHelpCategories = staticCompositionLocalOf<Set<HelpCategory>> { HelpSelection.ALL }

/**
 * Outlined (i) beside a label: 48 dp, TalkBack "Help: <topic>", opens the shared [HelpSheet]. Shows nothing
 * when the ID is unknown or its category is off. Opening or closing it changes nothing else.
 */
@Composable
fun HelpIcon(id: String, modifier: Modifier = Modifier) {
    val topic = HelpTopics.find(id) ?: return
    if (topic.category !in LocalEnabledHelpCategories.current) return
    var open by rememberSaveable(id) { mutableStateOf(false) }
    val title = stringResource(topic.title)
    IconButton(onClick = { open = true }, modifier = modifier.size(48.dp)) {
        Icon(Icons.Outlined.Info, contentDescription = "Help: $title")
    }
    if (open) HelpSheet(title, stringResource(topic.text), onDismiss = { open = false })
}

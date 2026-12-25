package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private const val LARGE_FONT = 1.4f

/** A name and a second line in a top bar, one line each: the bar has a fixed height. Use with [PageTitleInFull]. */
@Composable
fun BarTitle(name: String, second: String?, onNameCut: (Boolean) -> Unit) {
    Column {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = { onNameCut(it.hasVisualOverflow) })
        // At a large font the bar has room for one line only.
        if (second != null && LocalDensity.current.fontScale < LARGE_FONT) {
            Text(second, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** At the top of the page: the name when the bar cuts it, and the second line when the bar has no room for it. */
@Composable
fun PageTitleInFull(name: String, second: String?, nameCut: Boolean) {
    val largeFont = LocalDensity.current.fontScale >= LARGE_FONT
    val showSecond = second != null && largeFont
    if (!nameCut && !showSecond) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (nameCut) Text(name, style = MaterialTheme.typography.titleMedium)
        if (showSecond) Text(second.orEmpty(), style = MaterialTheme.typography.bodySmall)
    }
}

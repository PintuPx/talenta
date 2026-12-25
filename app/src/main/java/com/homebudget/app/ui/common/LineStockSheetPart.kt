package com.homebudget.app.ui.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier

/** What the Stock part asks of the form; the first argument is the line's key. */
data class LineStockActions(
    val onAddToStock: (key: String) -> Unit = {},
    val onChoose: (key: String, itemUid: String) -> Unit = { _, _ -> },
    val onNotStock: (key: String) -> Unit = {},
    val onLoadChoices: () -> Unit = {},
    val onSheetClosed: () -> Unit = {},
)

/** The Stock part of one line in the item sheet, its message and the item list; nothing when stock doesn't apply. */
@Composable
fun LineStockSheetPart(key: String, ui: LineStockUi, actions: LineStockActions, readOnly: Boolean) {
    var choosing by rememberSaveable(key) { mutableStateOf(false) }
    ui.parts[key]?.let { part ->
        LineStockPart(
            part,
            onAddToStock = { actions.onAddToStock(key) },
            onChooseOther = { choosing = true },
            onNotStock = { actions.onNotStock(key) },
            readOnly = readOnly,
            busy = ui.busy,
        )
    }
    ui.notice?.takeIf { it.lineKey == key }?.let {
        Text(
            it.text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (choosing && !readOnly) {
        LaunchedEffect(Unit) { actions.onLoadChoices() }
        StockItemPicker(
            choices = ui.choices,
            linkedUid = ui.marks[key]?.itemUid,
            onSelect = { choosing = false; actions.onChoose(key, it) },
            onDismiss = { choosing = false },
            error = ui.choicesError,
        )
    }
}

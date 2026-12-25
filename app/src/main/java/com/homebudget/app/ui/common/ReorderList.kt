package com.homebudget.app.ui.common

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** Moves the item at [from] to [to]; out-of-range positions leave the list unchanged. */
internal fun <T> List<T>.movedItem(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().also { it.add(to, it.removeAt(from)) }
}

/**
 * The reorderable rows behind Rearrange (categories and expense members). Drag the handle (the modifier given to
 * [trailing]) or long-press the row, or use the Move up / Move down actions for TalkBack.
 */
@Composable
internal fun <T> ReorderList(
    items: List<T>,
    key: (T) -> Any,
    onMove: (from: Int, to: Int) -> Unit,
    onMoveUp: (T) -> Unit,
    onMoveDown: (T) -> Unit,
    rowModifier: (T) -> Modifier = { Modifier },
    leading: (@Composable (T) -> Unit)? = null,
    trailing: @Composable (item: T, handle: Modifier) -> Unit,
    headline: @Composable (T) -> Unit,
) {
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to -> onMove(from.index, to.index) }
    LazyColumn(state = listState) {
        itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
            ReorderableItem(reorderState, key = key(item)) { dragging ->
                val actions = buildList {
                    if (index > 0) add(CustomAccessibilityAction("Move up") { onMoveUp(item); true })
                    if (index < items.lastIndex) add(CustomAccessibilityAction("Move down") { onMoveDown(item); true })
                }
                val handle = Modifier.draggableHandle()
                ListItem(
                    modifier = rowModifier(item)
                        .longPressDraggableHandle()
                        .semantics { customActions = actions },
                    colors = ListItemDefaults.colors(
                        containerColor = if (dragging) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                    ),
                    leadingContent = leading?.let { content -> { content(item) } },
                    trailingContent = { trailing(item, handle) },
                ) { headline(item) }
            }
        }
    }
}

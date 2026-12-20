package com.homebudget.app.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.category.CategoryNames
import com.homebudget.app.domain.category.CategorySteps
import com.homebudget.app.domain.model.Category

/**
 * The two-step grid shared by the category panel and the category sheet. Shows the main groups
 * ("Name ›" when it has groups) or, when [openMainId] is set, "All <main>" and its groups.
 * Tapping a main group with groups calls [onOpen]; anything else calls [onSelect].
 */
@Composable
fun CategoryStepsGrid(
    steps: CategorySteps,
    openMainId: Long?,
    selectedId: Long?,
    onOpen: (Long) -> Unit,
    onSelect: (Category) -> Unit,
    modifier: Modifier = Modifier,
) {
    val main = openMainId?.let { id -> steps.mains.firstOrNull { it.id == id } }
    val selectedParent = steps.initialOpenMain(selectedId)
    val entries: List<Pair<Category, String>> = remember(steps, main) {
        if (main == null) {
            steps.mains.map { c -> c to (if (steps.hasGroups(c.id)) "${c.name} ›" else c.name) }
        } else {
            listOf(main to "All ${main.name}") + steps.groups(main.id).map { it to it.name }
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = categoryTileMinWidth()),
        contentPadding = PaddingValues(8.dp),
        modifier = modifier,
    ) {
        items(entries, key = { it.first.id }) { (c, label) ->
            val opensGroups = main == null && steps.hasGroups(c.id)
            val selected = c.id == selectedId || (main == null && c.id == selectedParent)
            // A group inside its main group is read with that name; the tile itself shows only the group.
            val spoken = main?.takeIf { c.parentId == it.id }?.let { CategoryNames(c.name, it.name).spoken }
            Column(
                Modifier
                    .clickable(role = Role.Button, onClickLabel = if (opensGroups) "Show groups in ${c.name}" else "Select $label") {
                        if (opensGroups) onOpen(c.id) else onSelect(c)
                    }
                    .then(
                        if (spoken != null) Modifier.semantics {
                            contentDescription = spoken
                            if (selected) this.selected = true
                        } else Modifier,
                    )
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CategoryBadge(CategoryIcons.of(c.iconKey), Color(c.colorArgb), null, size = if (selected) 52 else 44)
                Spacer(Modifier.size(4.dp))
                Text(
                    (if (selected) "✓ " else "") + label,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Tiles widen with the font size, so a group name still shows in full at a large font. */
@Composable
internal fun categoryTileMinWidth() = 88.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)

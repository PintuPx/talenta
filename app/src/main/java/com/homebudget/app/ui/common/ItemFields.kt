package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.pathLabel
import kotlinx.coroutines.CancellationException

// Shared by the stock and shopping screens: a screen area never imports another one (GuardrailTest).

/** Longest item name, as on an expense line. */
internal const val MAX_ITEM_NAME = 80

internal const val SAVE_FAILED = "Couldn't save. Try again."

/**
 * Runs one write. A rule refusal shows its own message, anything else a general one; nothing typed is logged.
 * True when the write went through.
 */
internal suspend fun attempt(onError: (String) -> Unit, block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (e: CancellationException) {
    throw e
} catch (e: IntegrityException) {
    onError(e.message ?: SAVE_FAILED)
    false
} catch (e: Exception) {
    onError(SAVE_FAILED)
    false
}

/** The categories offered for an item: active expense ones, plus the one it already has. */
internal fun pickable(categories: List<Category>, selectedId: Long?): List<Category> {
    val byId = categories.associateBy { it.id }
    val selectedMain = selectedId?.let { byId[it]?.parentId }
    return categories.filter { c ->
        c.kind == CategoryKind.EXPENSE &&
            (c.id == selectedId || c.id == selectedMain || (c.active && byId[c.parentId]?.active != false))
    }
}

@Composable
internal fun CategoryField(
    label: String,
    categories: List<Category>,
    selectedId: Long?,
    onSelect: (Long?) -> Unit,
    noCategoryIcon: ImageVector = Icons.Outlined.Inventory2,
    supporting: String? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val byId = categories.associateBy { it.id }
    val selected = selectedId?.let { byId[it] }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SelectField(
            label = label,
            value = byId.pathLabel(selectedId) ?: "No category",
            onClick = { open = true },
            modifier = Modifier.weight(1f),
            supporting = supporting,
            wrap = true,
            leading = {
                Icon(selected?.let { CategoryIcons.of(it.iconKey) } ?: noCategoryIcon, contentDescription = null)
            },
        )
        if (selectedId != null) {
            IconButton(onClick = { onSelect(null) }) { Icon(Icons.Filled.Close, contentDescription = "Remove category") }
        }
    }
    if (open) {
        CategorySheet(
            categories = pickable(categories, selectedId),
            selectedId = selectedId,
            onSelect = {
                onSelect(it.id)
                open = false
            },
            onManage = null,
            onDismiss = { open = false },
        )
    }
}

/** [noneLabel] adds a first choice for "no unit". */
@Composable
internal fun UnitField(
    unit: StockUnit?,
    onSelect: (StockUnit?) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    options: List<StockUnit> = StockUnit.entries,
    noneLabel: String? = null,
    error: String? = null,
    label: String = "Unit",
) {
    var open by rememberSaveable { mutableStateOf(false) }
    SelectField(
        label = label,
        value = unit?.label ?: noneLabel.orEmpty(),
        onClick = { open = true },
        modifier = modifier,
        error = error,
    )
    if (open) {
        ChoiceDialog<StockUnit?>(
            title = label,
            options = (if (noneLabel != null) listOf<StockUnit?>(null) else emptyList()) + options,
            selected = unit,
            label = { it?.label ?: noneLabel.orEmpty() },
            onSelect = {
                onSelect(it)
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

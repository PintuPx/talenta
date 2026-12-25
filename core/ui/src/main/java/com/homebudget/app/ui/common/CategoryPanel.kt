package com.homebudget.app.ui.common

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.category.CategorySearch
import com.homebudget.app.domain.category.CategorySteps
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.category.categoryNames
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import kotlinx.coroutines.launch

/**
 * Category picker as a bottom sheet with two modes, like an emoji panel and the keyboard: a grid with
 * Recent and Default tabs, and a typing mode that searches and can offer to create a category.
 * Stateless apart from the mode and tab; the caller owns [query] and closes the panel after [onSelect].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryPanel(
    categories: List<Category>,
    kind: CategoryKind,
    usage: Map<Long, CategoryUsage>,
    selectedId: Long?,
    query: String,
    onQueryChange: (String) -> Unit,
    onSelect: (Category) -> Unit,
    onCreate: ((String) -> Unit)?,
    onManage: (() -> Unit)?,
    onDismiss: () -> Unit,
    title: String = "Choose category",
) {
    val recent = remember(categories, kind, usage) { CategorySearch.recentOrder(categories, kind, usage) }
    val defaults = remember(categories, kind) { CategorySearch.defaultOrder(categories, kind) }
    val byId = remember(categories) { categories.associateBy { it.id } }
    val steps = remember(categories, kind) { CategorySteps.forKind(categories, kind) }
    // Which main group is open in the Default tab (null = the main groups); survives rotation.
    var openMainId by rememberSaveable { mutableStateOf<Long?>(steps.initialOpenMain(selectedId)) }
    val openMain = openMainId?.let { id -> steps.mains.firstOrNull { it.id == id } }
    var typing by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(if (recent.isNotEmpty()) 0 else 1) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }

    // While a main group is open, Back goes up one step, otherwise it closes the panel. The sheet's own
    // Back handling is switched off (it is fixed when the sheet opens) so this is the only one.
    val backGoesUp = !typing && tab == 1 && openMain != null

    LaunchedEffect(typing) {
        if (typing) {
            focus.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()) {
            // The sheet is its own window, so Back must be registered with that window's dispatcher.
            val sheetBackOwner = LocalView.current.findViewTreeOnBackPressedDispatcherOwner()
            if (sheetBackOwner != null) {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides sheetBackOwner) {
                    BackHandler {
                        if (backGoesUp) {
                            openMainId = null
                        } else {
                            // Slide the sheet away as the sheet's own Back would, then close.
                            scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
                        }
                    }
                }
            }
            if (typing) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        label = { Text("Search categories") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).focusRequester(focus),
                    )
                    IconButton(onClick = { typing = false }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.GridView, contentDescription = "Show category grid")
                    }
                }
                SearchResults(categories, kind, usage, selectedId, query, onSelect, onCreate)
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (tab == 1 && openMain != null) {
                        IconButton(onClick = { openMainId = null }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to main groups")
                        }
                        Text(openMain.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    } else {
                        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    }
                    IconButton(onClick = { typing = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Keyboard, contentDescription = "Type to search")
                    }
                    if (onManage != null) ManageCategoriesButton(onManage)
                }
                PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Recent") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Default") })
                }
                val empty = if (tab == 0) recent.isEmpty() else defaults.isEmpty()
                if (empty) {
                    Text(
                        if (tab == 0) "Nothing used yet in this space" else noCategoriesText(canManage = onManage != null),
                        modifier = Modifier.padding(16.dp),
                    )
                }
                if (tab == 0) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = categoryTileMinWidth()),
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        gridItems(recent, key = { it.id }) { c ->
                            val selected = c.id == selectedId
                            val names = categoryNames(c, byId)
                            Column(
                                Modifier
                                    .clickable(role = Role.Button, onClickLabel = "Select ${names.name}") { onSelect(c) }
                                    .then(
                                        if (names.main != null) Modifier.semantics {
                                            contentDescription = names.spoken
                                            if (selected) this.selected = true
                                        } else Modifier,
                                    )
                                    .padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                CategoryBadge(CategoryIcons.of(c.iconKey), Color(c.colorArgb), null, size = if (selected) 52 else 44)
                                Spacer(Modifier.size(4.dp))
                                Text(
                                    (if (selected) "✓ " else "") + names.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                names.main?.let { main ->
                                    Text(
                                        main,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    CategoryStepsGrid(
                        steps = steps,
                        openMainId = openMainId,
                        selectedId = selectedId,
                        onOpen = { openMainId = it },
                        onSelect = onSelect,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResults(
    categories: List<Category>,
    kind: CategoryKind,
    usage: Map<Long, CategoryUsage>,
    selectedId: Long?,
    query: String,
    onSelect: (Category) -> Unit,
    onCreate: ((String) -> Unit)?,
) {
    val hits = remember(query, categories, kind, usage) { CategorySearch.search(query, categories, kind, usage) }
    val trimmed = query.trim()
    val canCreate = onCreate != null && trimmed.isNotEmpty() && !CategorySearch.hasExactMatch(query, categories, kind)
    val similar = if (canCreate) CategorySearch.similarExisting(query, categories, kind) else null
    val similarLabel = similar?.let { s -> panelLabel(s, categories.associateBy { it.id }) }
    if (trimmed.isEmpty()) {
        Text("Type to find a category", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    } else if (hits.isEmpty() && !canCreate) {
        Text("No matching category", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        items(hits, key = { it.category.id }) { hit ->
            val c = hit.category
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = "Select ${hit.label}") { onSelect(c) }
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CategoryBadge(CategoryIcons.of(c.iconKey), Color(c.colorArgb), null, size = 36)
                Spacer(Modifier.width(12.dp))
                Text((if (c.id == selectedId) "✓ " else "") + hit.label, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (canCreate && onCreate != null) {
            item(key = "create") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = "Create category $trimmed") { onCreate(trimmed) }
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(36.dp).padding(6.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("Create \"$trimmed\"", style = MaterialTheme.typography.bodyLarge)
                    }
                    if (similarLabel != null) {
                        Text(
                            "Similar: $similarLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 48.dp),
                        )
                    }
                }
            }
        }
    }
}

/** The header button to the Categories screen, shared by the panel and the sheet. */
@Composable
internal fun ManageCategoriesButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Filled.Settings, contentDescription = "Manage categories")
    }
}

internal fun noCategoriesText(canManage: Boolean): String =
    "No active categories of this type." + if (canManage) " Tap Manage categories to add one." else ""

/** "Main › Group" for a group, just the name for a main group. */
private fun panelLabel(c: Category, byId: Map<Long, Category>): String {
    val main = c.parentId?.let { byId[it] } ?: return c.name
    return main.name + " › " + c.name
}

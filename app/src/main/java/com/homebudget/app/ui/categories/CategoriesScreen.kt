package com.homebudget.app.ui.categories

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.CategoryBadge
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.UserMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.Serializable
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CategoryEditor(
    val id: Long = 0,
    val name: String = "",
    val kind: CategoryKind,
    val iconKey: String = "misc",
    val colorArgb: Long = CategoryIcons.palette.first(),
    val active: Boolean = true,
    val error: String? = null,
    /** Main group when this is a group; null for a main group. */
    val parentId: Long? = null,
    /** A main group that has groups cannot itself become a group. */
    val hasGroups: Boolean = false,
)

/** The category editor as saved state: typed name, choices and which category is open. */
@Serializable
internal data class CategoryEditorDraft(
    val id: Long = 0,
    val name: String = "",
    val kind: String = CategoryKind.EXPENSE.name,
    val iconKey: String = "misc",
    val colorArgb: Long = 0,
    val active: Boolean = true,
    val parentId: Long? = null,
)

/** Rearrange mode: draft orders by list key (see [rearrangeKey]) and the main group whose groups are open. */
data class RearrangeState(
    val drafts: Map<String, List<Long>> = emptyMap(),
    val openParent: Long? = null,
)

internal fun rearrangeKey(kind: CategoryKind, parentId: Long?) = "${kind.name}:${parentId ?: "main"}"

/** Ids of the categories of [kind] under [parentId] (null = main groups), active and archived, in saved order. */
internal fun originalOrder(all: List<Category>, kind: CategoryKind, parentId: Long?): List<Long> =
    all.filter { it.kind == kind && it.parentId == parentId }.sortedWith(compareBy({ it.sortOrder }, { it.id })).map { it.id }

/** Moves the item at [from] to [to]; out-of-range positions leave the list unchanged. */
internal fun <T> List<T>.movedItem(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().also { it.add(to, it.removeAt(from)) }
}

@HiltViewModel
class CategoriesViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: CategoryRepository,
    private val messages: UserMessages,
) : ViewModel() {
    val categories: StateFlow<List<Category>?> = repository.observeCategories()
        .map<List<Category>, List<Category>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val editor = MutableStateFlow<CategoryEditor?>(null)

    private val _rearrange = MutableStateFlow(restoreRearrange())

    /** Null when not rearranging. The drafts survive rotation and process death through the saved state. */
    val rearrange: StateFlow<RearrangeState?> = _rearrange

    private fun restoreRearrange(): RearrangeState? {
        if (savedStateHandle.get<Boolean>(REARRANGE_KEY) != true) return null
        val keys = savedStateHandle.get<String>(REARRANGE_KEYS).orEmpty().split(';').filter { it.isNotEmpty() }
        val drafts = keys.mapNotNull { k -> savedStateHandle.get<LongArray>(DRAFT_PREFIX + k)?.let { k to it.toList() } }.toMap()
        val parent = savedStateHandle.get<Long>(REARRANGE_PARENT)?.takeIf { it > 0 }
        return RearrangeState(drafts, parent)
    }

    private fun setRearrange(state: RearrangeState?) {
        _rearrange.value?.drafts?.keys?.forEach { savedStateHandle.remove<LongArray>(DRAFT_PREFIX + it) }
        _rearrange.value = state
        savedStateHandle[REARRANGE_KEY] = state != null
        savedStateHandle[REARRANGE_KEYS] = state?.drafts?.keys?.joinToString(";").orEmpty()
        savedStateHandle[REARRANGE_PARENT] = state?.openParent ?: -1L
        state?.drafts?.forEach { (k, v) -> savedStateHandle[DRAFT_PREFIX + k] = v.toLongArray() }
    }

    fun startRearrange() = setRearrange(RearrangeState())

    fun cancelRearrange() = setRearrange(null)

    fun openGroups(parentId: Long) {
        val s = _rearrange.value ?: return
        setRearrange(s.copy(openParent = parentId))
    }

    fun closeGroups() {
        val s = _rearrange.value ?: return
        setRearrange(s.copy(openParent = null))
    }

    private fun currentOrder(s: RearrangeState, kind: CategoryKind, parentId: Long?): List<Long> =
        s.drafts[rearrangeKey(kind, parentId)] ?: originalOrder(categories.value.orEmpty(), kind, parentId)

    /** Moves one row of the list for [kind] and [parentId] (null = main groups) in the draft. */
    fun moveInDraft(kind: CategoryKind, parentId: Long?, from: Int, to: Int) {
        val s = _rearrange.value ?: return
        val moved = currentOrder(s, kind, parentId).movedItem(from, to)
        setRearrange(s.copy(drafts = s.drafts + (rearrangeKey(kind, parentId) to moved)))
    }

    fun moveUp(kind: CategoryKind, parentId: Long?, id: Long) {
        val i = currentOrder(_rearrange.value ?: return, kind, parentId).indexOf(id)
        moveInDraft(kind, parentId, i, i - 1)
    }

    fun moveDown(kind: CategoryKind, parentId: Long?, id: Long) {
        val i = currentOrder(_rearrange.value ?: return, kind, parentId).indexOf(id)
        moveInDraft(kind, parentId, i, i + 1)
    }

    /** Saves every list whose draft differs from the saved order, then leaves rearrange mode. */
    fun doneRearrange() {
        val s = _rearrange.value ?: return
        val all = categories.value ?: return
        viewModelScope.launch {
            try {
                val changed = s.drafts.mapNotNull { (key, ids) ->
                    val kind = CategoryKind.valueOf(key.substringBefore(':'))
                    val parent = key.substringAfter(':').toLongOrNull()
                    if (ids != originalOrder(all, kind, parent)) Triple(kind, parent, ids) else null
                }
                if (changed.isNotEmpty()) repository.reorderAll(changed)
                messages.show("Order saved")
            } catch (ex: IntegrityException) {
                messages.show(ex.message ?: "The order could not be saved.")
            } finally {
                setRearrange(null)
            }
        }
    }

    /** True while the editor was opened by the category panel's Create row (leaving the screen follows). */
    private var fromPanel = savedStateHandle.get<Boolean>(FROM_PANEL_KEY) ?: false

    private val _created = Channel<Long?>(Channel.BUFFERED)

    /** The new category's id after a save that came from the panel, or null when that was cancelled. */
    val created = _created.receiveAsFlow()

    /** Saved-state writes wait until the saved editor is restored, so the empty start can't erase it. */
    private var editorRestored = false

    private fun persistEditor(e: CategoryEditor?) {
        if (!editorRestored) return
        savedStateHandle.writeDraft(
            EDITOR_KEY,
            CategoryEditorDraft.serializer(),
            e?.let { CategoryEditorDraft(it.id, it.name, it.kind.name, it.iconKey, it.colorArgb, it.active, it.parentId) },
        )
    }

    init {
        // After rotation or process death the editor comes back from the saved state; a category that no
        // longer exists closes it quietly. A new category is restored at once, an existing one once it is found.
        val draft = savedStateHandle.readDraft(EDITOR_KEY, CategoryEditorDraft.serializer())
        val draftKind = draft?.let { d -> CategoryKind.entries.firstOrNull { it.name == d.kind } }
        if (draft != null && draftKind != null && draft.id != 0L) {
            viewModelScope.launch {
                val all = runCatching { repository.observeCategories().first() }.getOrNull().orEmpty()
                if (all.any { it.id == draft.id } && editor.value == null) {
                    editor.value = CategoryEditor(
                        draft.id, draft.name, draftKind, draft.iconKey, draft.colorArgb, draft.active,
                        parentId = draft.parentId, hasGroups = all.any { it.parentId == draft.id },
                    )
                }
                editorRestored = true
                persistEditor(editor.value)
            }
        } else {
            if (draft != null && draftKind != null) {
                editor.value = CategoryEditor(
                    name = draft.name, kind = draftKind, iconKey = draft.iconKey, colorArgb = draft.colorArgb,
                    active = draft.active, parentId = draft.parentId,
                )
            }
            editorRestored = true
        }
        val name = savedStateHandle.get<String>("createName")
        // Open the prefilled editor once; after rotation or process death the flag stops a second opening.
        // Process death keeps the handle but not the editor: while the panel flow is still open, reopen it.
        if (editor.value == null && name != null && (savedStateHandle.get<Boolean>(PREFILLED_KEY) != true || fromPanel)) {
            savedStateHandle[PREFILLED_KEY] = true
            val kind = runCatching { CategoryKind.valueOf(savedStateHandle.get<String>("createKind").orEmpty()) }
                .getOrDefault(CategoryKind.EXPENSE)
            fromPanel = true
            savedStateHandle[FROM_PANEL_KEY] = true
            editor.value = CategoryEditor(name = name.trim().take(MAX_NAME), kind = kind)
        }
        editor.onEach { persistEditor(it) }.launchIn(viewModelScope)
    }

    fun create(kind: CategoryKind) { editor.value = CategoryEditor(kind = kind) }

    /** New group inside [parent], starting with the parent's icon and color. */
    fun createGroup(parent: Category) {
        editor.value = CategoryEditor(kind = parent.kind, iconKey = parent.iconKey, colorArgb = parent.colorArgb, parentId = parent.id)
    }

    fun edit(c: Category) {
        val hasGroups = categories.value.orEmpty().any { it.parentId == c.id }
        editor.value = CategoryEditor(c.id, c.name, c.kind, c.iconKey, c.colorArgb, c.active, parentId = c.parentId, hasGroups = hasGroups)
    }
    fun dismiss() {
        editor.value = null
        if (fromPanel) endPanelFlow(null)
    }

    private fun endPanelFlow(id: Long?) {
        fromPanel = false
        savedStateHandle[FROM_PANEL_KEY] = false
        _created.trySend(id)
    }

    fun setActive(c: Category, active: Boolean) = viewModelScope.launch {
        repository.setActive(c.id, active)
        messages.show(if (active) "${c.name} activated" else "${c.name} deactivated. Existing transactions keep it.")
    }

    fun save() {
        val e = editor.value ?: return
        if (e.name.isBlank()) { editor.value = e.copy(error = "Enter a name"); return }
        viewModelScope.launch {
            try {
                // Same rule as the repository (which stays the last line of defence), shown before saving.
                if (e.id != 0L) repository.kindChangeBlock(e.id, e.kind)?.let { editor.value = e.copy(error = it); return@launch }
                val id = repository.save(Category(e.id, e.name, e.kind, e.iconKey, e.colorArgb, active = e.active, parentId = e.parentId))
                editor.value = null
                if (fromPanel) endPanelFlow(id)
            } catch (ex: IntegrityException) {
                editor.value = e.copy(error = ex.message)
            }
        }
    }

    private companion object {
        const val EDITOR_KEY = "categories_editor"
        const val FROM_PANEL_KEY = "createFromPanel"
        const val PREFILLED_KEY = "createPrefilled"
        const val MAX_NAME = 40
        const val REARRANGE_KEY = "rearrange"
        const val REARRANGE_KEYS = "rearrangeKeys"
        const val REARRANGE_PARENT = "rearrangeParent"
        const val DRAFT_PREFIX = "rearrangeDraft:"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(
    onBack: () -> Unit,
    onCreated: (Long) -> Unit = {},
    vm: CategoriesViewModel = hiltViewModel(),
) {
    LaunchedEffect(vm) { vm.created.collect { id -> if (id != null) onCreated(id) else onBack() } }
    val all by vm.categories.collectAsStateWithLifecycle()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val rearrange by vm.rearrange.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(CategoryKind.EXPENSE) }
    val openParent = rearrange?.openParent
    val parentName = all?.firstOrNull { it.id == openParent }?.name

    BackHandler(enabled = rearrange != null) {
        if (openParent != null) vm.closeGroups() else vm.cancelRearrange()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (rearrange == null) "Categories" else if (parentName != null) "Rearrange $parentName" else "Rearrange") },
                navigationIcon = {
                    when {
                        openParent != null -> IconButton(onClick = vm::closeGroups) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to main groups")
                        }
                        rearrange != null -> IconButton(onClick = vm::cancelRearrange) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel rearranging")
                        }
                        else -> IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    }
                },
                actions = {
                    if (rearrange == null) {
                        TextButton(onClick = vm::startRearrange, enabled = all != null) { Text("Rearrange") }
                    } else {
                        TextButton(onClick = vm::doneRearrange) { Text("Done") }
                    }
                },
            )
        },
        floatingActionButton = {
            if (rearrange == null) {
                FloatingActionButton(onClick = { vm.create(tab) }) { Icon(Icons.Filled.Add, contentDescription = "Add category") }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                CategoryKind.entries.forEach { k ->
                    Tab(
                        selected = tab == k,
                        onClick = { tab = k },
                        text = { Text(if (k == CategoryKind.EXPENSE) "Expense" else "Income") },
                    )
                }
            }
            val list = all
            val rState = rearrange
            if (list == null) {
                LoadingState()
            } else if (rState != null) {
                val parent = rState.openParent
                val byId = list.associateBy { it.id }
                val order = rState.drafts[rearrangeKey(tab, parent)] ?: originalOrder(list, tab, parent)
                RearrangeList(
                    items = order.mapNotNull { byId[it] },
                    groupCounts = list.filter { it.parentId != null }.groupingBy { it.parentId!! }.eachCount(),
                    onMove = { from, to -> vm.moveInDraft(tab, parent, from, to) },
                    onMoveUp = { vm.moveUp(tab, parent, it) },
                    onMoveDown = { vm.moveDown(tab, parent, it) },
                    onOpenGroups = if (parent == null) ({ vm.openGroups(it) }) else null,
                )
            } else {
                val ofKind = list.filter { it.kind == tab }
                val groups = ofKind.filter { it.parentId != null }.groupBy { it.parentId!! }
                LazyColumn {
                    ofKind.filter { it.parentId == null }.forEach { main ->
                        item(key = main.id) { CategoryRow(main, indent = false, vm) }
                        groups[main.id].orEmpty().forEach { g ->
                            item(key = g.id) { CategoryRow(g, indent = true, vm) }
                        }
                        item(key = "add-${main.id}") {
                            TextButton(
                                onClick = { vm.createGroup(main) },
                                modifier = Modifier.padding(start = 64.dp),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Add group to ${main.name}")
                            }
                        }
                    }
                    item { Spacer(Modifier.height(88.dp)) }
                }
            }
        }
    }

    editor?.let { e -> CategoryEditorDialog(e, all.orEmpty(), vm) }
}

/**
 * One reorderable list: the main groups, or the groups of one main group ([onOpenGroups] null).
 * Drag the handle (or long-press the row), or use the Move up / Move down actions for TalkBack.
 */
@Composable
internal fun RearrangeList(
    items: List<Category>,
    groupCounts: Map<Long, Int>,
    onMove: (from: Int, to: Int) -> Unit,
    onMoveUp: (Long) -> Unit,
    onMoveDown: (Long) -> Unit,
    onOpenGroups: ((Long) -> Unit)?,
) {
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to -> onMove(from.index, to.index) }
    LazyColumn(state = listState) {
        itemsIndexed(items, key = { _, c -> c.id }) { index, c ->
            ReorderableItem(reorderState, key = c.id) { dragging ->
                val actions = buildList {
                    if (index > 0) add(CustomAccessibilityAction("Move up") { onMoveUp(c.id); true })
                    if (index < items.lastIndex) add(CustomAccessibilityAction("Move down") { onMoveDown(c.id); true })
                }
                ListItem(
                    modifier = Modifier
                        .longPressDraggableHandle()
                        .semantics { customActions = actions },
                    colors = ListItemDefaults.colors(
                        containerColor = if (dragging) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                    ),
                    leadingContent = { CategoryBadge(CategoryIcons.of(c.iconKey), Color(c.colorArgb), null, size = 40) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val groups = groupCounts[c.id] ?: 0
                            if (onOpenGroups != null && groups > 0) {
                                TextButton(onClick = { onOpenGroups(c.id) }) { Text("Groups ($groups)") }
                            }
                            IconButton(onClick = {}, modifier = Modifier.draggableHandle()) {
                                Icon(Icons.Filled.DragHandle, contentDescription = "Drag to move ${c.name}")
                            }
                        }
                    },
                ) { Text(if (c.active) c.name else "${c.name} (archived)") }
            }
        }
    }
}

@Composable
private fun CategoryRow(c: Category, indent: Boolean, vm: CategoriesViewModel) {
    ListItem(
        modifier = Modifier.clickable(onClickLabel = "Edit ${c.name}") { vm.edit(c) }.padding(start = if (indent) 32.dp else 0.dp),
        leadingContent = { CategoryBadge(CategoryIcons.of(c.iconKey), Color(c.colorArgb), null, size = if (indent) 32 else 40) },
        supportingContent = if (!c.active) ({ Text("Inactive · hidden when adding transactions") }) else null,
        trailingContent = {
            Switch(
                checked = c.active,
                onCheckedChange = { vm.setActive(c, it) },
                modifier = Modifier.semantics { contentDescription = "${c.name} active" },
            )
        },
    ) { Text(c.name) }
}

@Composable
private fun CategoryEditorDialog(e: CategoryEditor, all: List<Category>, vm: CategoriesViewModel) {
    var pickParent by rememberSaveable { mutableStateOf(false) }
    val mains = all.filter { it.kind == e.kind && it.parentId == null && it.id != e.id }
    val parentName = e.parentId?.let { p -> all.firstOrNull { it.id == p }?.name }
    AlertDialog(
        onDismissRequest = vm::dismiss,
        title = {
            Text(
                when {
                    e.id != 0L -> "Edit category"
                    e.parentId != null -> "New group in ${parentName ?: "main group"}"
                    else -> "New ${if (e.kind == CategoryKind.EXPENSE) "expense" else "income"} category"
                }
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = e.name,
                    onValueChange = { v -> vm.editor.value = e.copy(name = v.take(40), error = null) },
                    label = { Text("Name") },
                    isError = e.error != null,
                    supportingText = e.error?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (e.hasGroups) {
                    Text(
                        "This is a main group with its own groups.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    SelectField(
                        label = "Main group",
                        value = parentName ?: "None (this is a main group)",
                        onClick = { pickParent = true },
                    )
                }
                Text("Icon", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CategoryIcons.all.forEach { (key, icon) ->
                        val selected = key == e.iconKey
                        Box(
                            Modifier
                                .size(44.dp)
                                .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                                .clickable(role = Role.RadioButton) { vm.editor.value = e.copy(iconKey = key) }
                                .semantics { this.selected = selected; contentDescription = "Icon $key" },
                            contentAlignment = Alignment.Center,
                        ) { CategoryBadge(icon, Color(e.colorArgb), null, size = 36) }
                    }
                }
                Text("Color", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CategoryIcons.palette.forEachIndexed { i, argb ->
                        val selected = argb == e.colorArgb
                        Box(
                            Modifier
                                .size(40.dp)
                                .clickable(role = Role.RadioButton) { vm.editor.value = e.copy(colorArgb = argb) }
                                .semantics { this.selected = selected; contentDescription = "Color ${i + 1}" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(32.dp).border(16.dp, Color(argb), CircleShape))
                            if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = vm::save) { Text("Save") } },
        dismissButton = { TextButton(onClick = vm::dismiss) { Text("Cancel") } },
    )
    if (pickParent) {
        val none = Category(id = -1, name = "None (this is a main group)", kind = e.kind, iconKey = "misc", colorArgb = 0)
        ChoiceDialog(
            title = "Main group",
            options = listOf(none) + mains,
            selected = mains.firstOrNull { it.id == e.parentId } ?: none,
            label = { it.name },
            onSelect = { c -> vm.editor.value = e.copy(parentId = c.id.takeIf { it > 0 }, error = null); pickParent = false },
            onDismiss = { pickParent = false },
        )
    }
}

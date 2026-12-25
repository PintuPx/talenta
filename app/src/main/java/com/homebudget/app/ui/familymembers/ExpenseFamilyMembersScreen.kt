package com.homebudget.app.ui.familymembers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.family.ExpensePerson
import com.homebudget.app.domain.family.ExpenseTag
import com.homebudget.app.data.repository.InactiveFamilyEntryException
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.domain.family.TagMembers
import com.homebudget.app.domain.family.tagMembers
import com.homebudget.app.ui.common.ReorderList
import com.homebudget.app.ui.common.movedItem
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.UserMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** An inactive member or tag that has the name the user just typed; confirming makes it active again. */
data class ReactivateOffer(val isTag: Boolean, val uid: String, val name: String)

/** Sent after an add (or a re-activation) succeeds, so the screen can clear the field and scroll. */
data class FamilyEntryAdded(val isTag: Boolean, val uid: String)

data class ExpenseFamilyState(
    val loading: Boolean = true,
    /** Active members, in member order. */
    val people: List<ExpensePerson> = emptyList(),
    val inactivePeople: List<ExpensePerson> = emptyList(),
    /** Active and inactive members, in member order. */
    val allPeople: List<ExpensePerson> = emptyList(),
    val tags: List<ExpenseTag> = emptyList(),
    val inactiveTags: List<ExpenseTag> = emptyList(),
    /** The active tags with their members. */
    val tagCards: List<TagMembers> = emptyList(),
    /** Errors only; success goes to the message bar. */
    val message: String? = null,
    val offer: ReactivateOffer? = null,
    /** The draft order (uids) while rearranging, otherwise null. */
    val rearrange: List<String>? = null,
)

/** Saved-state key of the Rearrange draft: uids only, never names. */
private const val REARRANGE_KEY = "membersRearrange"

@HiltViewModel
class ExpenseFamilyMembersViewModel @Inject constructor(
    private val repository: ExpenseFamilyRepository,
    private val userMessages: UserMessages,
    private val recurring: RecurringRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _offer = MutableStateFlow<ReactivateOffer?>(null)
    private val _added = MutableSharedFlow<FamilyEntryAdded>(extraBufferCapacity = 4)
    val added: SharedFlow<FamilyEntryAdded> = _added.asSharedFlow()

    /** True while Done is saving: the draft can't be saved again, dropped or moved. */
    private var saving = false

    // Members come from one flow, so a count and a card can't disagree for a moment.
    private val content = combine(
        repository.observeAllPeople(),
        repository.observeActiveTags(),
        repository.observeInactiveTags(),
        repository.observeTagLinks(),
    ) { people, tags, inactiveTags, links ->
        val (active, inactive) = people.partition { it.active }
        ExpenseFamilyState(
            loading = false,
            people = active,
            inactivePeople = inactive,
            allPeople = people,
            tags = tags,
            inactiveTags = inactiveTags,
            tagCards = tagMembers(tags, people, links),
        )
    }

    val state: StateFlow<ExpenseFamilyState> = combine(
        content,
        _message,
        _offer,
        savedStateHandle.getStateFlow<Array<String>?>(REARRANGE_KEY, null),
    ) { content, message, offer, draft ->
        content.copy(message = message, offer = offer, rearrange = draft?.toList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExpenseFamilyState())

    private fun draft(): List<String>? = savedStateHandle.get<Array<String>>(REARRANGE_KEY)?.toList()

    private fun setDraft(order: List<String>?) {
        savedStateHandle[REARRANGE_KEY] = order?.toTypedArray()
    }

    fun startRearrange() {
        val people = state.value.allPeople
        if (people.size >= 2) setDraft(people.map { it.uid })
    }

    /** Drops the draft: the saved order was never changed. */
    fun cancelRearrange() {
        if (!saving) setDraft(null)
    }

    fun moveMember(from: Int, to: Int) {
        if (saving) return
        val order = draft() ?: return
        setDraft(order.movedItem(from, to))
    }

    fun moveMemberUp(uid: String) {
        val index = draft()?.indexOf(uid) ?: return
        moveMember(index, index - 1)
    }

    fun moveMemberDown(uid: String) {
        val index = draft()?.indexOf(uid) ?: return
        moveMember(index, index + 1)
    }

    /** Saves the draft if it differs from the saved order, then leaves rearrange mode. */
    fun doneRearrange() {
        if (saving) return
        val order = draft() ?: return
        val loaded = state.value
        if (loaded.loading) return
        saving = true
        viewModelScope.launch {
            try {
                if (order != loaded.allPeople.map { it.uid }) repository.reorderPeople(order)
                userMessages.show("Order saved")
            } catch (e: IntegrityException) {
                userMessages.show(e.message ?: "The order could not be saved.")
            } finally {
                setDraft(null)
                saving = false
            }
        }
    }

    fun addPerson(name: String) {
        val clean = name.trim().replace(Regex("\\s+"), " ")
        _offer.value = null
        if (clean.isBlank() || clean.length > 50) {
            _message.value = "Enter a member name up to 50 characters."
            return
        }
        if (state.value.people.any { it.name.equals(clean, ignoreCase = true) }) {
            _message.value = "A member with that name already exists."
            return
        }
        viewModelScope.launch {
            try {
                val uid = repository.addPerson(clean)
                _message.value = null
                userMessages.show("Added $clean")
                _added.tryEmit(FamilyEntryAdded(isTag = false, uid = uid))
            } catch (e: InactiveFamilyEntryException) {
                _message.value = null
                _offer.value = ReactivateOffer(isTag = false, uid = e.uid, name = e.name)
            } catch (e: IntegrityException) {
                _message.value = e.message ?: "Could not save this change."
            }
        }
    }

    fun addTag(name: String) {
        val clean = name.trim().replace(Regex("\\s+"), " ")
        _offer.value = null
        if (clean.isBlank() || clean.length > 50 || clean.equals("All", ignoreCase = true)) {
            _message.value = "Enter a tag name up to 50 characters. All is built in."
            return
        }
        if (state.value.tags.any { it.name.equals(clean, ignoreCase = true) }) {
            _message.value = "A tag with that name already exists."
            return
        }
        viewModelScope.launch {
            try {
                val uid = repository.addTag(clean)
                _message.value = null
                userMessages.show("Added $clean")
                _added.tryEmit(FamilyEntryAdded(isTag = true, uid = uid))
            } catch (e: InactiveFamilyEntryException) {
                _message.value = null
                _offer.value = ReactivateOffer(isTag = true, uid = e.uid, name = e.name)
            } catch (e: IntegrityException) {
                _message.value = e.message ?: "Could not save this change."
            }
        }
    }

    fun confirmReactivate() {
        val offer = _offer.value ?: return
        viewModelScope.launch {
            try {
                if (offer.isTag) repository.activateTag(offer.uid) else repository.activatePerson(offer.uid)
                _offer.value = null
                _message.value = null
                userMessages.show("${offer.name} is active again")
                _added.tryEmit(FamilyEntryAdded(offer.isTag, offer.uid))
            } catch (e: IntegrityException) {
                _offer.value = null
                _message.value = e.message ?: "Could not save this change."
            }
        }
    }

    fun dismissOffer() {
        _offer.value = null
    }

    /** How many live repeating transactions use this person; the Make inactive dialog adds its sentence when above 0 (row 223). */
    suspend fun rulesForMember(personUid: String): Int = recurring.rulesForMember(personUid)

    fun deactivatePerson(uid: String) = runRepositoryAction { repository.deactivatePerson(uid) }
    fun deactivateTag(uid: String) = runRepositoryAction { repository.deactivateTag(uid) }
    fun activatePerson(uid: String, name: String) = runActivation(name) { repository.activatePerson(uid) }
    fun activateTag(uid: String, name: String) = runActivation(name) { repository.activateTag(uid) }
    fun setTagMember(tagUid: String, personUid: String, assigned: Boolean) =
        runRepositoryAction { repository.setTagMember(tagUid, personUid, assigned) }

    fun clearMessage() {
        _message.value = null
    }

    private fun runActivation(name: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
                _message.value = null
                userMessages.show("$name is active again")
            } catch (e: IntegrityException) {
                _message.value = e.message ?: "Could not save this change."
            }
        }
    }

    private fun runRepositoryAction(action: suspend () -> Any?) {
        viewModelScope.launch {
            try {
                action()
                _message.value = null
                userMessages.show("Change saved")
            } catch (e: IntegrityException) {
                _message.value = e.message ?: "Could not save this change."
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExpenseFamilyMembersScreen(
    onBack: () -> Unit,
    viewModel: ExpenseFamilyMembersViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    var personName by rememberSaveable { mutableStateOf("") }
    var tagName by rememberSaveable { mutableStateOf("") }
    var scrollToPerson by remember { mutableStateOf<String?>(null) }
    // Only the id is saved, so the Make inactive question survives rotation and process death; an id that
    // is no longer in the list shows nothing.
    var confirmPersonUid by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmTagUid by rememberSaveable { mutableStateOf<String?>(null) }
    val confirmPerson = confirmPersonUid?.let { uid -> state.people.firstOrNull { it.uid == uid } }
    val confirmTag = confirmTagUid?.let { uid -> state.tags.firstOrNull { it.uid == uid } }
    var ruleCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(confirmPersonUid) {
        ruleCount = confirmPersonUid?.let { viewModel.rulesForMember(it) } ?: 0
    }
    val listState = rememberLazyListState()
    val rearrange = state.rearrange
    BackHandler(enabled = rearrange != null) { viewModel.cancelRearrange() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(viewModel) {
        viewModel.added.collect { event ->
            if (event.isTag) {
                tagName = ""
            } else {
                personName = ""
                scrollToPerson = event.uid
            }
            keyboard?.hide()
        }
    }
    LaunchedEffect(scrollToPerson, state.people) {
        val uid = scrollToPerson ?: return@LaunchedEffect
        val index = state.people.indexOfFirst { it.uid == uid }
        if (index >= 0) {
            // Two items come before the members: the section header and the add-member field.
            listState.animateScrollToItem(2 + index)
            scrollToPerson = null
        }
    }
    val confirmName = confirmPerson?.name ?: confirmTag?.name
    if (confirmName != null) {
        ConfirmDialog(
            title = "Make $confirmName inactive?",
            message = if (confirmPerson != null) {
                makeInactiveMessage(confirmName, ruleCount)
            } else {
                makeInactiveTagMessage(confirmName)
            },
            confirmLabel = "Make inactive",
            destructive = false,
            onConfirm = {
                if (confirmPerson != null) {
                    viewModel.deactivatePerson(confirmPerson.uid)
                } else {
                    confirmTag?.let { viewModel.deactivateTag(it.uid) }
                }
                confirmPersonUid = null
                confirmTagUid = null
            },
            onDismiss = {
                confirmPersonUid = null
                confirmTagUid = null
            },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (rearrange == null) "Expense members and tags" else "Rearrange") },
                navigationIcon = {
                    if (rearrange == null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    } else {
                        IconButton(onClick = viewModel::cancelRearrange) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel rearranging")
                        }
                    }
                },
                actions = {
                    if (rearrange != null) TextButton(onClick = viewModel::doneRearrange) { Text("Done") }
                },
            )
        },
    ) { padding ->
        if (rearrange != null && !state.loading) {
            RearrangeMembers(state.allPeople, rearrange, viewModel, Modifier.padding(padding))
        } else Column(
            Modifier.padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.message?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = viewModel::clearMessage) { Text("Dismiss") }
            }
            state.offer?.let { offer ->
                Text(
                    "An inactive ${if (offer.isTag) "tag" else "member"} is already called ${offer.name}.",
                    color = MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = viewModel::confirmReactivate) { Text("Make ${offer.name} active again") }
                    TextButton(onClick = viewModel::dismissOffer) { Text("Cancel") }
                }
            }
            if (state.loading) {
                Text("Loading family members…")
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).imePadding(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "members-header") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Members", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (state.allPeople.size >= 2) {
                                TextButton(
                                    onClick = viewModel::startRearrange,
                                    modifier = Modifier.testTag("membersRearrange"),
                                ) { Text("Rearrange") }
                            }
                        }
                    }
                    item(key = "add-member") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                personName,
                                { personName = it },
                                label = { Text("Member name") },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                            )
                            Button(onClick = { viewModel.addPerson(personName) }) { Text("Add") }
                        }
                    }
                    items(state.people, key = { "person-" + it.uid }) { person ->
                        Row(
                            Modifier.fillMaxWidth().testTag("memberRow-${person.uid}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(person.name, Modifier.weight(1f).align(Alignment.CenterVertically))
                            TextButton(onClick = { confirmPersonUid = person.uid }) { Text("Make inactive") }
                        }
                    }
                    if (state.people.isEmpty()) {
                        item(key = "no-members") { Text("Add a member to assign transactions.") }
                    }
                    item(key = "tags-header") {
                        Text("Tags · All includes every active member", style = MaterialTheme.typography.titleMedium)
                    }
                    item(key = "add-tag") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                tagName,
                                { tagName = it },
                                label = { Text("Tag name") },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                            )
                            Button(onClick = { viewModel.addTag(tagName) }) { Text("Add tag") }
                        }
                    }
                    items(state.tagCards, key = { "tag-" + it.tag.uid }) { card ->
                        TagCard(
                            card = card,
                            allPeople = state.allPeople,
                            onMakeInactive = { confirmTagUid = card.tag.uid },
                            onSetMember = { personUid, assigned ->
                                viewModel.setTagMember(card.tag.uid, personUid, assigned)
                            },
                        )
                    }
                    if (state.inactivePeople.isNotEmpty() || state.inactiveTags.isNotEmpty()) {
                        item(key = "inactive-header") {
                            Text("Inactive", style = MaterialTheme.typography.titleMedium)
                        }
                        items(state.inactivePeople, key = { "inactive-person-" + it.uid }) { person ->
                            Row(
                                Modifier.fillMaxWidth().testTag("memberRow-${person.uid}"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "Member: ${person.name} (inactive)",
                                    Modifier.weight(1f).align(Alignment.CenterVertically),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = { viewModel.activatePerson(person.uid, person.name) }) { Text("Make active") }
                            }
                        }
                        items(state.inactiveTags, key = { "inactive-tag-" + it.uid }) { tag ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "Tag: ${tag.name}",
                                    Modifier.weight(1f).align(Alignment.CenterVertically),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = { viewModel.activateTag(tag.uid, tag.name) }) { Text("Make active") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagCard(
    card: TagMembers,
    allPeople: List<ExpensePerson>,
    onMakeInactive: () -> Unit,
    onSetMember: (personUid: String, assigned: Boolean) -> Unit,
) {
    val tag = card.tag
    val assignedUids = card.members.mapTo(HashSet()) { it.uid }
    Card(Modifier.testTag("tagCard-${tag.uid}")) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${tag.name} (${card.activeCount})",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                TextButton(onClick = onMakeInactive) { Text("Make inactive") }
            }
            if (card.activeCount == 0) {
                Text(if (card.members.isEmpty()) "No members yet" else "No active members")
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Every active member can be chosen; an inactive one shows only where it is already on the tag.
                allPeople.filter { it.active || it.uid in assignedUids }.forEach { person ->
                    MemberChip(
                        person = person,
                        assigned = person.uid in assignedUids,
                        onClick = { onSetMember(person.uid, person.uid !in assignedUids) },
                        modifier = Modifier.testTag("tagMember-${tag.uid}-${person.uid}"),
                    )
                }
            }
        }
    }
}

/** A member on a tag card. An inactive member stays readable but can't be switched. */
@Composable
private fun MemberChip(person: ExpensePerson, assigned: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    FilterChip(
        selected = assigned,
        onClick = onClick,
        modifier = modifier,
        enabled = person.active,
        label = {
            if (person.active) {
                Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                // A long name is cut, "(inactive)" never is; TalkBack reads the two as one.
                val spoken = AnnotatedString("${person.name} (inactive)")
                Row(Modifier.clearAndSetSemantics { text = spoken }) {
                    Text(person.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(" (inactive)", maxLines = 1)
                }
            }
        },
        leadingIcon = if (assigned) {
            { Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        },
        // The default disabled colors are too faint to read, so inactive members get full-strength theme roles.
        colors = FilterChipDefaults.filterChipColors(
            disabledContainerColor = Color.Transparent,
            disabledLabelColor = scheme.onSurfaceVariant,
            disabledLeadingIconColor = scheme.onSurfaceVariant,
            disabledSelectedContainerColor = scheme.surface,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = person.active,
            selected = assigned,
            disabledBorderColor = scheme.outline,
        ),
    )
}

@Composable
private fun RearrangeMembers(
    allPeople: List<ExpensePerson>,
    order: List<String>,
    viewModel: ExpenseFamilyMembersViewModel,
    modifier: Modifier,
) {
    val byUid = allPeople.associateBy { it.uid }
    Column(modifier) {
        ReorderList(
            items = order.mapNotNull { byUid[it] },
            key = { it.uid },
            onMove = viewModel::moveMember,
            onMoveUp = { viewModel.moveMemberUp(it.uid) },
            onMoveDown = { viewModel.moveMemberDown(it.uid) },
            rowModifier = { Modifier.testTag("rearrangeRow-${it.uid}") },
            trailing = { person, handle ->
                IconButton(onClick = {}, modifier = handle) {
                    Icon(Icons.Filled.DragHandle, contentDescription = "Drag to move ${person.name}")
                }
            },
        ) { person ->
            if (person.active) {
                Text(person.name)
            } else {
                Text("${person.name} (inactive)", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Tags are not listed in Reports or offered while inactive, and entries don't store them (Q6). */
internal fun makeInactiveTagMessage(name: String): String =
    "$name won't be listed in Reports or offered for new entries while it's inactive. Past entries don't change."

/** Neutral wording, no pronoun (Q15). The second paragraph is added only when repeating transactions use the person. */
internal fun makeInactiveMessage(name: String, ruleCount: Int): String {
    val base = "$name stays on past entries and in reports, but isn't offered for new entries."
    if (ruleCount <= 0) return base
    val extra = if (ruleCount == 1) {
        "$name is also on 1 repeating transaction and will be removed from it. Entries already added keep $name."
    } else {
        "$name is also on $ruleCount repeating transactions and will be removed from them. Entries already added keep $name."
    }
    return base + "\n\n" + extra
}

@Preview(showBackground = true)
@Composable
private fun ExpenseFamilyMembersPreview() {
    val sample = listOf(
        ExpensePerson("person-1", "Alex", true),
        ExpensePerson("person-2", "Sam", true),
    )
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Expense members and tags", style = MaterialTheme.typography.headlineSmall)
        Text("All includes every active member")
        sample.forEach { Text(it.name) }
    }
}

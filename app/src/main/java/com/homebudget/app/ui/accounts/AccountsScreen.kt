package com.homebudget.app.ui.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.FeatureFlags
import com.homebudget.app.data.repository.RuleUse
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.accounts.card.CardAccountRow
import com.homebudget.app.ui.accounts.card.cardRowText
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.amountPreview
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.common.icon
import com.homebudget.app.ui.common.label
import com.homebudget.app.ui.common.rememberAmountInputController
import com.homebudget.app.ui.theme.LocalFinanceColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val dueFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")
private val valueDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy")

/** "Due 4 Feb". */
internal fun dueText(date: LocalDate): String = "Due ${dueFormat.format(date)}"

/** "1st", "2nd", "3rd", "11th", "21st", "31st". */
internal fun ordinalDay(n: Int): String {
    val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$n$suffix"
}

/** One line of the "Move repeating entries?" list: "Salary (income, monthly, 1st)". */
internal fun RuleUse.summary(): String {
    val kind = if (type == TransactionType.INCOME) "income" else "expense"
    val day = ordinalDay(startAt.dayOfMonth)
    val every = when (frequency) {
        Frequency.DAILY -> if (interval == 1) "daily" else "every $interval days"
        Frequency.WEEKLY -> {
            val weekday = startAt.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
            if (interval == 1) "weekly, $weekday" else "every $interval weeks, $weekday"
        }
        Frequency.MONTHLY -> if (interval == 1) "monthly, $day" else "every $interval months, $day"
        Frequency.YEARLY -> if (interval == 1) "yearly" else "every $interval years"
    }
    return "${label.ifBlank { "Repeating entry" }} ($kind, $every)" + if (deleted) " (deleted)" else ""
}

@Composable
fun AccountsScreen(
    onOpenAccount: (Long) -> Unit,
    /** Null = the main screen (groups); a group = its drill-in list. */
    group: AccountGroup? = null,
    /** Main screen: open a group's drill-in. */
    onOpenGroup: (AccountGroup) -> Unit = {},
    /** Main screen: back to Settings or the Dashboard. Drill-in: back to the main screen. */
    onBack: (() -> Unit)? = null,
    /** Edit an existing card on the card setup screen. */
    onOpenCard: (Long) -> Unit = {},
    /** Open the card setup screen with an [AccountEditorHandoff] JSON ("" = a new, empty card). */
    onNewCard: (String) -> Unit = {},
    /** Record payment on an active card (card id). */
    onRecordPayment: (Long) -> Unit = {},
    /** [ACCOUNT_HANDOFF] JSON set by the card setup screen; open the dialog with it once, then call [onAccountHandoffHandled]. */
    accountHandoff: String? = null,
    onAccountHandoffHandled: () -> Unit = {},
    /** Main screen: + opens the choice of what to add. */
    onAddNew: () -> Unit = {},
    onOpenVouchers: () -> Unit = {},
    onOpenProgram: (Long) -> Unit = {},
    vm: AccountsViewModel = hiltViewModel(),
    methodsVm: PaymentMethodsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val methods by methodsVm.state.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val fmt = LocalMoneyFormatter.current
    var valueTarget by remember { mutableStateOf<AccountWithBalance?>(null) }

    // The card screen's Type field returns here with the typed values (D2.10); read once.
    LaunchedEffect(accountHandoff) {
        if (accountHandoff != null) {
            vm.applyHandoff(accountHandoff)
            onAccountHandoffHandled()
        }
    }

    if (methods.editor != null) {
        PaymentMethodEditorScreen(methods, methodsVm)
    } else {
        AccountsContent(
            state = state,
            group = group,
            onAdd = {
                when (group) {
                    null -> onAddNew()
                    AccountGroup.CARDS -> onNewCard("")
                    else -> vm.startCreate()
                }
            },
            onOpenAccount = onOpenAccount,
            onOpenGroup = onOpenGroup,
            onBack = onBack,
            onEdit = { row -> if (row.account.type == AccountType.CREDIT_CARD) onOpenCard(row.account.id) else vm.startEdit(row.account) },
            onUpdateValue = { valueTarget = it },
            onSetDefault = vm::setDefault,
            onRecordPayment = onRecordPayment,
            methods = methods,
            onOpenMethod = { methodsVm.openEdit(it) },
            rewards = {
                val rewardsVm: RewardsSectionViewModel = hiltViewModel()
                val rewards by rewardsVm.state.collectAsStateWithLifecycle()
                RewardsSection(
                    state = rewards,
                    onOpenGiftCards = { onOpenGroup(AccountGroup.GIFT) },
                    onOpenReloadableCards = { onOpenGroup(AccountGroup.RELOADABLE) },
                    onOpenVouchers = onOpenVouchers,
                    onOpenProgram = onOpenProgram,
                )
            },
        )
    }

    AccountDialogs(vm, onNewCard)
    valueTarget?.let { target ->
        if (FeatureFlags.INVESTMENTS) {
            InvestmentValueDialog(
                accountId = target.account.id,
                accountName = target.account.name,
                valueDate = today,
                onDismiss = { valueTarget = null },
                onSave = { text ->
                    if (vm.saveInvestmentValue(target.account.id, text, fmt.fractionDigits)) valueTarget = null
                },
            )
        }
    }
}

/** The account editor and the questions that follow it; shared by the Accounts screen and the account page. */
@Composable
private fun AccountDialogs(vm: AccountsViewModel, onNewCard: (String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val choosingNewDefault by vm.choosingNewDefault.collectAsStateWithLifecycle()
    val movePrompt by vm.movePrompt.collectAsStateWithLifecycle()

    editor?.let { e -> AccountEditorDialog(e, vm, onNewCard) }
    movePrompt?.let { p -> MoveRulesDialog(p, vm) }
    if (choosingNewDefault) {
        val options = state.active.filter { it.account.type != AccountType.INVESTMENT && !it.account.type.isStoredValueCard }
        AlertDialog(
            onDismissRequest = vm::skipNewDefault,
            title = { Text("Choose a new default account") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("The default account is preselected for new transactions and bills.")
                    options.forEach { row ->
                        TextButton(onClick = { vm.setDefault(row.account.id) }, modifier = Modifier.fillMaxWidth()) {
                            Text(row.account.name)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = vm::skipNewDefault) { Text("Skip") } },
        )
    }
}

/**
 * "Edit account" of the account page: returns the action and shows the editor's dialogs over the page.
 * A credit card opens the card setup screen instead.
 */
@Composable
fun rememberAccountEditor(
    onOpenCard: (Long) -> Unit,
    onNewCard: (String) -> Unit,
    accountHandoff: String?,
    onAccountHandoffHandled: () -> Unit,
    vm: AccountsViewModel = hiltViewModel(),
): (Long) -> Unit {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(accountHandoff) {
        if (accountHandoff != null) {
            vm.applyHandoff(accountHandoff)
            onAccountHandoffHandled()
        }
    }
    AccountDialogs(vm, onNewCard)
    return { id ->
        (state.active + state.archived).firstOrNull { it.account.id == id }?.account?.let { account ->
            if (account.type == AccountType.CREDIT_CARD) onOpenCard(id) else vm.startEdit(account)
        }
    }
}

/**
 * The main screen (groups, [group] null) or one group's drill-in (M050-14). Stateless so it can be tested without
 * a ViewModel; the dialogs belong to [AccountsScreen].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountsContent(
    state: AccountsUiState,
    group: AccountGroup?,
    onAdd: () -> Unit,
    onOpenAccount: (Long) -> Unit,
    onOpenGroup: (AccountGroup) -> Unit,
    onBack: (() -> Unit)?,
    onEdit: (AccountWithBalance) -> Unit,
    onUpdateValue: (AccountWithBalance) -> Unit,
    onSetDefault: (Long) -> Unit,
    onRecordPayment: (Long) -> Unit,
    methods: PaymentMethodsUiState = PaymentMethodsUiState(loading = false),
    onOpenMethod: (Long) -> Unit = {},
    /** The "Cards, Vouchers & Rewards" section of the main screen; it has its own state. */
    rewards: @Composable () -> Unit = {},
) {
    val fmt = LocalMoneyFormatter.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(group?.title ?: "Accounts") },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    }
                },
                actions = {
                    // Keeps the "Add account" label the old floating button had (AppSmokeTest, TalkBack).
                    IconButton(onClick = onAdd, modifier = Modifier.testTag("addAccountPlus")) {
                        Icon(Icons.Filled.Add, contentDescription = "Add account")
                    }
                },
            )
        },
    ) { padding ->
        when {
            state.loading -> LoadingState(Modifier.padding(padding))
            state.error != null -> EmptyState(Icons.Filled.ErrorOutline, "Something went wrong", state.error, Modifier.padding(padding))
            group == null -> LazyColumn(Modifier.padding(padding)) {
                item {
                    Card(
                        Modifier.fillMaxWidth().padding(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.padding(20.dp)) {
                            Text("Total balance", style = MaterialTheme.typography.labelLarge)
                            Text(fmt.format(state.total), style = MaterialTheme.typography.headlineMedium)
                            Text("Across included accounts", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                items(state.groups, key = { it.group.name }) { summary ->
                    GroupRow(summary, onClick = { onOpenGroup(summary.group) })
                }
                // The key keeps what is open while the list scrolls.
                item(key = "rewards") { rewards() }
                item { NotLinkedMethods(methods, onOpenMethod) }
                item { Spacer(Modifier.height(16.dp)) }
            }
            else -> LazyColumn(Modifier.padding(padding)) {
                val active = state.activeIn(group)
                val archived = state.archivedIn(group)
                item {
                    Text(
                        group.title,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                    )
                }
                if (active.isEmpty()) {
                    item {
                        if (group == AccountGroup.CARDS) {
                            Text("No cards yet.", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        } else {
                            EmptyState(
                                icon = Icons.Filled.Add,
                                title = "No accounts",
                                message = "Add a cash wallet, bank account or credit card to start recording transactions.",
                            )
                        }
                    }
                }
                items(active, key = { it.account.id }) { row ->
                    AccountRow(
                        row,
                        onOpen = { onOpenAccount(row.account.id) },
                        onEdit = { onEdit(row) },
                        onUpdateValue = { onUpdateValue(row) },
                        isDefault = row.account.id == state.defaultAccountId,
                        onSetDefault = { onSetDefault(row.account.id) },
                        onRecordPayment = if (row.canRecordPayment) ({ onRecordPayment(row.account.id) }) else null,
                    )
                }
                item { AddAccountRow(onAdd) }
                if (archived.isNotEmpty()) {
                    item {
                        Text(
                            "Archived",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                        )
                    }
                    items(archived, key = { it.account.id }) { row ->
                        AccountRow(
                            row,
                            onOpen = { onOpenAccount(row.account.id) },
                            onEdit = { onEdit(row) },
                            onUpdateValue = { onUpdateValue(row) },
                        )
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

/** A group on the main screen: name, how many active accounts, their balance, chevron; one 48 dp target. */
@Composable
private fun GroupRow(summary: AccountGroupSummary, onClick: () -> Unit) {
    // At the largest font the amount moves under the text so nothing is cut.
    val large = LocalDensity.current.fontScale >= 1.5f
    val amount = groupAmount(summary, LocalMoneyFormatter.current)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(summary.spoken, amount).joinToString(", ") }
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("group_${summary.group.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (summary.group == AccountGroup.CARDS) Icons.Filled.CreditCard else Icons.Filled.AccountBalance,
            contentDescription = null,
        )
        Column(Modifier.weight(1f)) {
            Text(summary.group.title, style = MaterialTheme.typography.titleMedium)
            Text(summary.countText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (large && amount != null) Text(amount, style = MaterialTheme.typography.bodyLarge)
        }
        if (!large && amount != null) Text(amount, style = MaterialTheme.typography.bodyLarge)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

/** The balance of a group; none without accounts. Cards say in words whether it is owed or in credit. */
private fun groupAmount(summary: AccountGroupSummary, fmt: MoneyFormatter): String? = when {
    summary.count == 0 -> null
    summary.group != AccountGroup.CARDS || summary.balance == 0L -> fmt.format(summary.balance)
    summary.balance < 0 -> "${fmt.format(-summary.balance)} owed"
    else -> "${fmt.format(summary.balance)} in credit"
}

/** The inline "Add account" row of a drill-in (type preset by the group in the caller). */
@Composable
private fun AddAccountRow(onAdd: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onAdd)
            .semantics(mergeDescendants = true) { contentDescription = "Add account" }
            .padding(horizontal = 16.dp)
            .testTag("addAccountInline"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Text("Add account", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun AccountRow(
    row: AccountWithBalance,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onUpdateValue: () -> Unit,
    isDefault: Boolean = false,
    onSetDefault: (() -> Unit)? = null,
    /** Non-null only on an active card (D2.9). */
    onRecordPayment: (() -> Unit)? = null,
) {
    cardRowText(row)?.let { text ->
        CardAccountRow(row, text, isDefault, onOpen, onEdit, onSetDefault, onRecordPayment)
        return
    }
    val fmt = LocalMoneyFormatter.current
    val fc = LocalFinanceColors.current
    val a = row.account
    val card = row.owed != null
    val investment = a.type == AccountType.INVESTMENT
    ListItem(
        modifier = Modifier.clickable(onClickLabel = "Open ${a.name}", onClick = onOpen),
        leadingContent = { Icon(a.type.icon(), contentDescription = null) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    buildString {
                        append(a.type.label())
                        row.nextDue?.let { append(" · ").append(dueText(it)) }
                        if (!a.includeInTotal) append(" · not in total")
                        if (isDefault) append(" · Default")
                    },
                )
                if (onRecordPayment != null) {
                    OutlinedButton(
                        onClick = onRecordPayment,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Record payment, ${a.name}" },
                    ) { Text("Record payment") }
                }
                if (onSetDefault != null && !isDefault && !a.archived && !investment) {
                    TextButton(
                        onClick = onSetDefault,
                        modifier = Modifier.semantics { contentDescription = "Set ${a.name} as default account" },
                    ) { Text("Set as default") }
                }
                if (FeatureFlags.INVESTMENTS && investment) {
                    Text("Contributions: ${fmt.format(row.contributionsBalance)}")
                    row.gainLoss?.let { gainLoss ->
                        Text("${if (gainLoss >= 0) "Gain" else "Loss"}: ${fmt.format(kotlin.math.abs(gainLoss))}")
                    } ?: Text("Current value not set")
                    TextButton(onClick = onUpdateValue) { Text("Update current value") }
                }
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (card) {
                    val credit = row.inCredit
                    val shown = credit ?: row.owed ?: 0L
                    val word = if (credit != null) "in credit" else "owed"
                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier.semantics(mergeDescendants = true) {
                            contentDescription = "${if (credit != null) "In credit" else "Owed"} ${fmt.format(shown)}"
                        },
                    ) {
                        Text(fmt.format(shown), color = if (credit == null && shown > 0) fc.expense else MaterialTheme.colorScheme.onSurface)
                        Text(
                            word,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (credit != null) fc.income else if (shown > 0) fc.expense else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(fmt.format(row.balance), color = if (row.balance < 0) fc.expense else MaterialTheme.colorScheme.onSurface)
                        if (FeatureFlags.INVESTMENTS && investment && row.currentValueMinor != null) {
                            Text("current value", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = "Edit ${a.name}") }
            }
        },
    ) { Text(a.name) }
}

@Composable
private fun InvestmentValueDialog(
    accountId: Long,
    accountName: String,
    valueDate: LocalDate,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var valueText by remember(accountId) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update current value") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter the current value for $accountName. Gain or loss is compared with contributions.")
                Text(
                    "Value on ${valueDateFormat.format(valueDate)}, including that day's transfers",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it.take(20) },
                    label = { Text("Current value") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(valueText) }) { Text("Save value") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "Move repeating entries?" (M031-04); with no other account it only says to add one first. */
@Composable
private fun MoveRulesDialog(p: MoveRulesPrompt, vm: AccountsViewModel) {
    var pickTarget by rememberSaveable { mutableStateOf(false) }
    if (p.targets.isEmpty()) {
        AlertDialog(
            onDismissRequest = vm::dismissMovePrompt,
            title = { Text("Move repeating entries?") },
            text = { Text("Add another account first, then change the type.") },
            confirmButton = { TextButton(onClick = vm::dismissMovePrompt) { Text("OK") } },
        )
        return
    }
    val n = p.rules.size
    val target = p.targets.firstOrNull { it.id == p.targetId }
    AlertDialog(
        onDismissRequest = vm::dismissMovePrompt,
        title = { Text("Move repeating entries?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (n == 1) {
                        "1 repeating entry uses ${p.accountName}. An investment account can't have income or expenses, so move it to:"
                    } else {
                        "$n repeating entries use ${p.accountName}. An investment account can't have income or expenses, so move them to:"
                    },
                )
                p.rules.forEach { Text(it.summary(), modifier = Modifier.padding(start = 8.dp)) }
                SelectField(label = "Move to", value = target?.name.orEmpty(), onClick = { pickTarget = true })
            }
        },
        confirmButton = { TextButton(onClick = vm::confirmMove, enabled = target != null) { Text("Move and change type") } },
        dismissButton = { TextButton(onClick = vm::dismissMovePrompt) { Text("Cancel") } },
    )
    if (pickTarget) {
        ChoiceDialog(
            title = "Move to",
            options = p.targets,
            selected = target,
            label = { it.name },
            onSelect = { vm.chooseMoveTarget(it.id); pickTarget = false },
            onDismiss = { pickTarget = false },
        )
    }
}

@Composable
internal fun AccountEditorDialog(e: AccountEditorState, vm: AccountsViewModel, onNewCard: (String) -> Unit) {
    var pickType by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = vm::dismissEditor,
        title = { Text(if (e.isNew) "New account" else "Edit account") },
        text = {
            AccountEditorDialogContent(
                e, vm,
                onPickType = { pickType = true },
                onDelete = { confirmDelete = true },
            )
        },
        confirmButton = { TextButton(onClick = vm::saveEditor) { Text("Save") } },
        dismissButton = { TextButton(onClick = vm::dismissEditor) { Text("Cancel") } },
    )
    if (pickType) {
        ChoiceDialog(
            title = "Account type",
            options = accountTypeChoices(e.type),
            selected = e.type,
            label = { it.label() },
            // Credit card closes the dialog and opens the card screen with the typed values (D2.10).
            onSelect = { t -> pickType = false; vm.chooseType(t)?.let(onNewCard) },
            onDismiss = { pickType = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete account?",
            message = "Only accounts without saved records can be deleted. Accounts with history can be archived instead.",
            confirmLabel = "Delete",
            onConfirm = { confirmDelete = false; vm.deleteEditing() },
            onDismiss = { confirmDelete = false },
        )
    }
}

/**
 * Body of the account editor dialog. Kept separate from the AlertDialog only because Robolectric's Compose tests never
 * go idle with a text field inside an AlertDialog window (a test-environment limit), so tests render this directly.
 */
@Composable
internal fun AccountEditorDialogContent(
    e: AccountEditorState,
    vm: AccountsViewModel,
    onPickType: () -> Unit,
    onDelete: () -> Unit,
) {
    val isCard = e.type == AccountType.CREDIT_CARD
    val amountInput = rememberAmountInputController()
    val fmt = LocalMoneyFormatter.current
    val focusManager = LocalFocusManager.current
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = e.name,
            onValueChange = { v -> vm.updateEditor { it.copy(name = v.take(60), nameError = null) } },
            label = { Text("Name") },
            isError = e.nameError != null,
            supportingText = e.nameError?.let { { Text(it) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SelectField(label = "Type", value = e.type.label(), onClick = { focusManager.clearFocus(); onPickType() })
        if (FeatureFlags.INVESTMENTS && e.type == AccountType.INVESTMENT) {
            Text(
                "Add or withdraw money with a transfer. Transfers are not income or expenses.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val hint = if (isCard) "Enter what you owed on the card (0 if nothing). Not counted as an expense."
        else "Balance on the day you start tracking. Not counted as income. Use - for overdraft."
        AmountField(
            value = e.openingText,
            onValueChange = { v -> vm.updateEditor { it.copy(openingText = v.take(AmountExpression.MAX_LENGTH), openingError = null) } },
            onCommit = vm::commitOpening,
            label = if (isCard) "Amount owed when you started" else "Opening balance",
            prefix = "",
            error = e.openingError ?: vm.openingTypingWarning(e.openingText),
            preview = AmountExpression.evaluate(e.openingText, true, fmt.fractionDigits)
                .let { amountPreview(it) { m -> fmt.format(m) } },
            supporting = hint,
            decimalKeyboard = true,
            controller = amountInput,
            modifier = Modifier.fillMaxWidth(),
            testTag = "openingBalance",
        )
        AmountOperatorRow(amountInput)
        ToggleRow(
            "Include in total balance",
            e.includeInTotal,
            help = { HelpIcon(HelpIds.ACCOUNTS_INCLUDE_IN_TOTAL) },
        ) { v -> vm.updateEditor { it.copy(includeInTotal = v) } }
        if (!e.isNew) {
            ToggleRow("Archived (hidden from pickers)", e.archived) { v -> vm.updateEditor { it.copy(archived = v) } }
            TextButton(onClick = { focusManager.clearFocus(); onDelete() }) {
                Text("Delete account", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * A labelled switch row. With [help] the label sits left of the help icon and the switch, each its own target: the
 * switch carries the label for TalkBack and the icon keeps its own 48 dp target and "Help: ..." label.
 */
@Composable
private fun ToggleRow(label: String, checked: Boolean, help: (@Composable () -> Unit)? = null, onChange: (Boolean) -> Unit) {
    if (help == null) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = null)
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable { onChange(!checked) }
                    .clearAndSetSemantics { }
                    .padding(vertical = 12.dp),
            )
            help()
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
    }
}

package com.homebudget.app.ui.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.ui.accounts.rewards.RepeatingReloadSection
import com.homebudget.app.ui.accounts.rewards.StoredCardDeleteDialog
import com.homebudget.app.ui.accounts.rewards.StoredCardHeader
import com.homebudget.app.ui.accounts.rewards.StoredCardMenuItems
import com.homebudget.app.ui.accounts.rewards.StoredCardPageActions
import com.homebudget.app.ui.accounts.rewards.StoredCardPageUiState
import com.homebudget.app.ui.accounts.rewards.StoredCardPageViewModel
import com.homebudget.app.ui.common.BarTitle
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.theme.LocalFinanceColors

private fun AccountType.shortLabel(): String = when (this) {
    AccountType.CASH -> "Cash"
    AccountType.SAVINGS -> "Savings"
    AccountType.CURRENT -> "Current"
    AccountType.CREDIT_CARD -> "Credit card"
    AccountType.INVESTMENT -> "Investment"
    AccountType.OTHER -> "Other"
    AccountType.GIFT_CARD -> "Gift card"
    AccountType.RELOADABLE_CARD -> "Reloadable card"
}

/** One account's page: balance, payment methods and a row to its transactions. Every account type opens it. */
@Composable
fun AccountPageScreen(
    onBack: () -> Unit,
    onOpenTransactions: (Long) -> Unit,
    onEditAccount: (Long) -> Unit,
    onEditCard: (Long, AccountType) -> Unit = { _, _ -> },
    onReload: (Long) -> Unit = {},
    onOpenRule: (Long) -> Unit = {},
    viewModel: AccountPageViewModel = hiltViewModel(),
    methodsViewModel: PaymentMethodsViewModel = hiltViewModel(),
    cardViewModel: StoredCardPageViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val methods by methodsViewModel.state.collectAsStateWithLifecycle()
    val card by cardViewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.notFound) { if (state.notFound) onBack() }

    if (methods.editor != null) {
        PaymentMethodEditorScreen(methods, methodsViewModel)
    } else {
        AccountPageContent(
            state = state,
            methods = methods,
            onBack = onBack,
            onOpenTransactions = onOpenTransactions,
            onEditAccount = onEditAccount,
            onAddMethod = methodsViewModel::openNew,
            onOpenMethod = methodsViewModel::openEdit,
            card = card,
            cardActions = StoredCardPageActions(
                edit = onEditCard, reload = onReload, openRule = onOpenRule, archive = cardViewModel::archive,
                restore = cardViewModel::restore, askDelete = cardViewModel::askDelete,
            ),
        )
        StoredCardDeleteDialog(card, cardViewModel::delete, cardViewModel::cancelDelete)
    }
}

/** Stateless so it can be tested without a ViewModel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountPageContent(
    state: AccountPageUiState,
    methods: PaymentMethodsUiState,
    onBack: () -> Unit,
    onOpenTransactions: (Long) -> Unit,
    onEditAccount: (Long) -> Unit,
    onAddMethod: (accountId: Long) -> Unit,
    onOpenMethod: (methodId: Long, accountId: Long) -> Unit,
    /** Gift and reloadable cards only. */
    card: StoredCardPageUiState = StoredCardPageUiState(),
    cardActions: StoredCardPageActions = StoredCardPageActions(),
) {
    val account = state.account
    var menu by remember { mutableStateOf(false) }
    var nameCut by remember { mutableStateOf(false) }
    Scaffold(
        modifier = Modifier.testTag("accountPage"),
        topBar = {
            TopAppBar(
                title = { BarTitle(account?.name ?: "Account", second = null) { nameCut = it } },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (account != null) {
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "More options for ${account.name}")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (account.type.isStoredValueCard) {
                                    StoredCardMenuItems(
                                        card, { menu = false }, cardActions.edit, cardActions.archive, cardActions.restore,
                                        cardActions.askDelete,
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text("Edit account") },
                                        onClick = { menu = false; onEditAccount(account.id) },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        when {
            state.loading -> LoadingState(Modifier.padding(padding))
            state.error != null -> EmptyState(Icons.Filled.ErrorOutline, "Something went wrong", state.error, Modifier.padding(padding))
            account == null -> Unit
            else -> Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
                if (account.type.isStoredValueCard) {
                    StoredCardHeader(card, nameCut, cardActions.reload)
                    RepeatingReloadSection(card.reloads, cardActions.openRule)
                } else {
                    AccountHeader(account, state, nameCut)
                }
                HorizontalDivider()
                if (PaymentMethodRules.isEligible(account.type)) {
                    PaymentMethodsSection(
                        state = methods,
                        accountId = account.id,
                        canAdd = !account.archived,
                        onAdd = { onAddMethod(account.id) },
                        onOpen = { onOpenMethod(it, account.id) },
                        modifier = Modifier.padding(vertical = 8.dp),
                        emptyText = if (account.type.isStoredValueCard) "None linked" else "No payment methods yet.",
                    )
                    HorizontalDivider()
                }
                ListItem(
                    modifier = Modifier.clickable(role = Role.Button) { onOpenTransactions(account.id) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null) },
                    supportingContent = { Text("View account transactions") },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                ) { Text("Transactions") }
            }
        }
    }
}

@Composable
private fun AccountHeader(account: Account, state: AccountPageUiState, nameCut: Boolean) {
    val fmt = LocalMoneyFormatter.current
    val fc = LocalFinanceColors.current
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        // The top bar has one line for the name.
        if (nameCut) Text(account.name, style = MaterialTheme.typography.titleMedium)
        Text(
            "${account.type.shortLabel()} · ${if (account.archived) "Archived" else "Active"}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.padding(top = 16.dp).semantics(mergeDescendants = true) {}) {
            Text("Current balance", style = MaterialTheme.typography.labelLarge)
            val owed = state.owed
            val inCredit = owed != null && state.balance > 0
            val shown = if (owed == null || inCredit) state.balance else owed
            val negative = if (owed == null) state.balance < 0 else owed > 0
            Text(
                fmt.format(shown),
                style = MaterialTheme.typography.headlineMedium,
                color = if (negative) fc.expense else MaterialTheme.colorScheme.onSurface,
            )
            if (owed != null) Text(if (inCredit) "in credit" else "owed", style = MaterialTheme.typography.labelMedium)
        }
    }
}

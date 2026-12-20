package com.homebudget.app.ui.navigation

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.homebudget.app.FeatureFlags
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.accounts.ACCOUNT_HANDOFF
import com.homebudget.app.ui.accounts.AccountEditorHandoff
import com.homebudget.app.ui.accounts.AccountGroup
import com.homebudget.app.ui.accounts.AccountsScreen
import com.homebudget.app.ui.accounts.card.CardSetupScreen
import com.homebudget.app.ui.adminreview.AdminReviewScreen
import com.homebudget.app.ui.bills.BillReviewScreen
import com.homebudget.app.ui.bills.BillsScreen
import com.homebudget.app.ui.budgets.BudgetsScreen
import com.homebudget.app.ui.recurring.RepeatingCalendarScreen
import com.homebudget.app.ui.reports.ReportsScreen
import com.homebudget.app.ui.categories.CategoriesScreen
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.edit.DiscardedEntryStore
import com.homebudget.app.ui.dashboard.DashboardScreen
import com.homebudget.app.ui.edit.EditTransactionScreen
import com.homebudget.app.ui.family.AppModeScreen
import com.homebudget.app.ui.familymembers.ExpenseFamilyMembersScreen
import com.homebudget.app.ui.family.FamilySetupScreen
import com.homebudget.app.ui.family.FamilyRecoveryScreen
import com.homebudget.app.ui.family.FamilyHandOverScreen
import com.homebudget.app.ui.family.FamilyUpdateBanner
import com.homebudget.app.ui.history.AdminHistoryScreen
import com.homebudget.app.ui.history.EntryHistoryScreen
import com.homebudget.app.ui.monthclose.MonthCloseScreen
import com.homebudget.app.ui.bugreport.BugReportEditScreen
import com.homebudget.app.ui.bugreport.BugReportListScreen
import com.homebudget.app.ui.settings.BackupAndDataScreen
import com.homebudget.app.ui.settings.PrivacyScreen
import com.homebudget.app.ui.settings.SettingsScreen
import com.homebudget.app.ui.transactions.TransactionListScreen
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

// Type-safe routes. 0 is used as "none" for optional ids.
@Serializable object HomeRoute
@Serializable data class TransactionsRoute(val accountId: Long = 0)
@Serializable object AccountsRoute
@Serializable object SettingsRoute
/** [createName] and [createKind] open the editor for a new category with that name, used by the category panel's Create row. */
@Serializable data class CategoriesRoute(val createName: String? = null, val createKind: String? = null)

/** Saved-state key the Categories screen uses to hand a just-created category id back to the previous screen. */
const val CREATED_CATEGORY_KEY = "createdCategoryId"
/** Set on the screen below the bill review when the review closes, so a bill expense reloads from the database. */
const val BILL_CHANGED_KEY = "billChanged"
@Serializable object PrivacyRoute
/** The Backup and data page under Settings (M050-27); its rows come with the Settings regroup (A9.4). */
@Serializable object BackupAndDataRoute
@Serializable object BugReportsRoute
@Serializable data class BugReportEditRoute(val id: String = "")
@Serializable object ReportsRoute
@Serializable object BudgetsRoute
@Serializable object RecurringRoute
@Serializable object AdminHistoryRoute
@Serializable object AdminReviewRoute
@Serializable object MonthCloseRoute
@Serializable object ModeSettingsRoute
@Serializable object FamilySetupRoute
@Serializable object FamilyRecoveryRoute
@Serializable object FamilyHandOverRoute
@Serializable object ExpenseFamilyRoute
@Serializable data class EntryHistoryRoute(val entityType: String, val entityUid: String)

/** Bill list. [startWithAdd] opens the "Add a bill" options immediately (dashboard "Scan bill"). */
@Serializable data class BillsRoute(val startWithAdd: Boolean = false)

/** Review / edit one bill. */
@Serializable data class BillRoute(val id: Long)

/**
 * Add/edit transaction. [id] > 0 edits; [duplicateOf] > 0 prefills a new transaction from another one.
 * [type] is the initial type for a new transaction.
 */
@Serializable data class EditTransactionRoute(
    val id: Long = 0,
    val type: String = TransactionType.EXPENSE.name,
    val duplicateOf: Long = 0,
    /** > 0 edits that repeating transaction (rule) instead of a transaction. */
    val recurringId: Long = 0,
    /** Opens a new transaction with "Every month" preselected. */
    val repeat: Boolean = false,
    /** > 0 opens a new transaction with the entry kept by "Entry discarded - Restore" (see DiscardedEntryStore). */
    val restoreToken: Long = 0,
    /** > 0 opens Record payment for that credit card (a transfer to it; 0.5.0 row 227). */
    val cardPaymentFor: Long = 0,
    /**
     * > 0 opens Raise transaction for cycle [raiseCycle] of that repeating transaction (row 236, M050-20): prefilled
     * from the cycle's version and the rule's active people, type locked, Repeat hidden, saved with
     * `RecurringRepository.saveForCycle`. A transfer to a credit card opens in Record payment mode with the rule's
     * source account (D2.7); the date is the due date when it is today or past and its month is open, else today (Q5, D3.11).
     */
    val raiseRuleId: Long = 0,
    /** The cycle to raise; read only when [raiseRuleId] > 0 (cycle 0 is a real cycle). */
    val raiseCycle: Int = 0,
)

/** Drill-in list of one Accounts group ([com.homebudget.app.ui.accounts.AccountGroup] name; M050-14). */
@Serializable data class AccountGroupRoute(val group: String)

/**
 * Credit card setup (row 226, M050-09). [id] > 0 edits that card; [handoff] is an
 * [com.homebudget.app.ui.accounts.AccountEditorHandoff] JSON carried from the account dialog ("" = none).
 */
@Serializable data class CardSetupRoute(val id: Long = 0, val handoff: String = "")

private data class TopLevel(val label: String, val icon: ImageVector, val route: Any, val routeClass: KClass<*>)

private val topLevels = listOf(
    TopLevel("Home", Icons.Filled.Home, HomeRoute, HomeRoute::class),
    TopLevel("Transactions", Icons.Filled.Receipt, TransactionsRoute(), TransactionsRoute::class),
    TopLevel("Reports", Icons.Filled.Insights, ReportsRoute, ReportsRoute::class),
    TopLevel("Accounts", Icons.Filled.AccountBalanceWallet, AccountsRoute, AccountsRoute::class),
    TopLevel("Settings", Icons.Filled.Settings, SettingsRoute, SettingsRoute::class),
)

@Composable
fun AppRoot(
    userMessages: UserMessages,
    discardedEntries: DiscardedEntryStore,
    navigationRequests: NavigationRequests,
    privateMode: Boolean,
    onTurnOffPrivateMode: () -> Unit,
    onRequestPrivateMode: () -> Unit,
) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    // One account's transactions (opened from Accounts, M050-14) is a drill-in screen with its own Back: no bottom bar.
    val isAccountDrillIn = backStack != null && destination?.hasRoute(TransactionsRoute::class) == true &&
        backStack?.toRoute<TransactionsRoute>()?.accountId.let { it != null && it != 0L }
    val showBottomBar = !isAccountDrillIn &&
        topLevels.any { tl -> destination?.hierarchy?.any { it.hasRoute(tl.routeClass) } == true }

    LaunchedEffect(discardedEntries) {
        discardedEntries.restoreRequests.collect { token -> nav.navigate(EditTransactionRoute(restoreToken = token)) }
    }

    LaunchedEffect(navigationRequests) {
        navigationRequests.requests.collect { request ->
            when (request) {
                NavigationRequest.RepeatingCalendar -> nav.navigate(RecurringRoute) { launchSingleTop = true }
            }
        }
    }

    LaunchedEffect(userMessages) {
        userMessages.messages.collect { msg ->
            launch {
                val result = snackbar.showSnackbar(
                    message = msg.text,
                    actionLabel = msg.actionLabel,
                    withDismissAction = msg.actionLabel == null,
                    duration = if (msg.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    // An action (e.g. Undo) that fails must never crash the app.
                    try {
                        msg.onAction?.invoke()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        userMessages.show(if (msg.actionLabel == "Undo") "Undo is no longer available." else "That is no longer available.")
                    }
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    topLevels.forEach { tl ->
                        val selected = destination?.hierarchy?.any { it.hasRoute(tl.routeClass) } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                nav.navigate(tl.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tl.icon, contentDescription = null) },
                            label = { Text(tl.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding)) {
            if (privateMode) PrivateModeBanner(onTurnOffPrivateMode)
            if (FeatureFlags.FAMILY_SHARING) FamilyUpdateBanner()
            NavHost(
                navController = nav,
                startDestination = HomeRoute,
                modifier = Modifier.weight(1f),
            ) {
            composable<HomeRoute> {
                DashboardScreen(
                    onAddTransaction = { type -> nav.navigate(EditTransactionRoute(type = type.name)) },
                    onOpenTransaction = { id -> nav.navigate(EditTransactionRoute(id = id)) },
                    onSeeAllTransactions = {
                        nav.navigate(TransactionsRoute()) {
                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onOpenAccounts = {
                        nav.navigate(AccountsRoute) {
                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onScanBill = { nav.navigate(BillsRoute(startWithAdd = true)) },
                    onOpenBills = { nav.navigate(BillsRoute()) },
                    onOpenBudgets = { nav.navigate(BudgetsRoute) },
                    onOpenMonthClose = { nav.navigate(MonthCloseRoute) },
                )
            }
            composable<TransactionsRoute> {
                TransactionListScreen(
                    onAddTransaction = { nav.navigate(EditTransactionRoute()) },
                    onOpenTransaction = { id -> nav.navigate(EditTransactionRoute(id = id)) },
                    onBack = if (it.toRoute<TransactionsRoute>().accountId != 0L) {
                        { nav.popBackStack() }
                    } else null,
                )
            }
            composable<AccountsRoute> { entry ->
                val handoff by entry.savedStateHandle.getStateFlow<String?>(ACCOUNT_HANDOFF, null).collectAsStateWithLifecycle()
                AccountsScreen(
                    onOpenAccount = { id -> nav.navigate(TransactionsRoute(accountId = id)) },
                    onOpenGroup = { g -> nav.navigate(AccountGroupRoute(g.name)) },
                    onOpenCard = { id -> nav.navigate(CardSetupRoute(id = id)) },
                    onNewCard = { json -> nav.navigate(CardSetupRoute(id = AccountEditorHandoff.decode(json)?.id ?: 0, handoff = json)) },
                    onRecordPayment = { id -> nav.navigate(EditTransactionRoute(type = TransactionType.TRANSFER.name, cardPaymentFor = id)) },
                    accountHandoff = handoff,
                    onAccountHandoffHandled = { entry.savedStateHandle.remove<String>(ACCOUNT_HANDOFF) },
                )
            }
            composable<AccountGroupRoute> { entry ->
                val handoff by entry.savedStateHandle.getStateFlow<String?>(ACCOUNT_HANDOFF, null).collectAsStateWithLifecycle()
                AccountsScreen(
                    onOpenAccount = { id -> nav.navigate(TransactionsRoute(accountId = id)) },
                    group = AccountGroup.fromRoute(entry.toRoute<AccountGroupRoute>().group),
                    onBack = { nav.popBackStack() },
                    onOpenCard = { id -> nav.navigate(CardSetupRoute(id = id)) },
                    onNewCard = { json -> nav.navigate(CardSetupRoute(id = AccountEditorHandoff.decode(json)?.id ?: 0, handoff = json)) },
                    onRecordPayment = { id -> nav.navigate(EditTransactionRoute(type = TransactionType.TRANSFER.name, cardPaymentFor = id)) },
                    accountHandoff = handoff,
                    onAccountHandoffHandled = { entry.savedStateHandle.remove<String>(ACCOUNT_HANDOFF) },
                )
            }
            composable<CardSetupRoute> {
                CardSetupScreen(
                    onDone = { nav.popBackStack() },
                    onTypeChanged = { json ->
                        nav.previousBackStackEntry?.savedStateHandle?.set(ACCOUNT_HANDOFF, json)
                        nav.popBackStack()
                    },
                )
            }
            composable<SettingsRoute> {
                SettingsScreen(
                    onManageCategories = { nav.navigate(CategoriesRoute()) },
                    onOpenPrivacy = { nav.navigate(PrivacyRoute) },
                    onOpenBugReports = { nav.navigate(BugReportsRoute) },
                    onOpenBudgets = { nav.navigate(BudgetsRoute) },
                    onOpenRecurring = { nav.navigate(RecurringRoute) },
                    onOpenHistory = { nav.navigate(AdminHistoryRoute) },
                    onOpenAdminReview = { if (FeatureFlags.FAMILY_SHARING) nav.navigate(AdminReviewRoute) },
                    onManageFamily = { if (FeatureFlags.FAMILY_SHARING) nav.navigate(FamilySetupRoute) },
                    onManageExpenseMembers = { if (FeatureFlags.FAMILY_EXPENSES) nav.navigate(ExpenseFamilyRoute) },
                    onOpenMonthClose = { nav.navigate(MonthCloseRoute) },
                    onOpenBackupAndData = { nav.navigate(BackupAndDataRoute) },
                    onOpenMode = { if (FeatureFlags.FAMILY_SHARING) nav.navigate(ModeSettingsRoute) },
                    onRequestPrivateMode = onRequestPrivateMode,
                )
            }
            composable<AdminHistoryRoute> { AdminHistoryScreen(onBack = { nav.popBackStack() }) }
            if (FeatureFlags.FAMILY_SHARING) {
                composable<AdminReviewRoute> { AdminReviewScreen() }
                composable<ModeSettingsRoute> {
                    AppModeScreen(
                        firstLaunch = false,
                        onBack = { nav.popBackStack() },
                        onOpenFamilySetup = { nav.navigate(FamilySetupRoute) },
                    )
                }
                composable<FamilySetupRoute> {
                    FamilySetupScreen(
                        onBack = { nav.popBackStack() },
                        onOpenRecovery = { nav.navigate(FamilyRecoveryRoute) },
                        onOpenHandOver = { nav.navigate(FamilyHandOverRoute) },
                    )
                }
                composable<FamilyRecoveryRoute> { FamilyRecoveryScreen(onBack = { nav.popBackStack() }) }
                composable<FamilyHandOverRoute> { FamilyHandOverScreen(onBack = { nav.popBackStack() }) }
            }
            composable<MonthCloseRoute> { MonthCloseScreen(onBack = { nav.popBackStack() }) }
            if (FeatureFlags.FAMILY_EXPENSES) {
                composable<ExpenseFamilyRoute> { ExpenseFamilyMembersScreen(onBack = { nav.popBackStack() }) }
            }
            composable<EntryHistoryRoute> {
                val route = it.toRoute<EntryHistoryRoute>()
                EntryHistoryScreen(
                    entityType = route.entityType,
                    entityUid = route.entityUid,
                    onBack = { nav.popBackStack() },
                )
            }
            composable<ReportsRoute> {
                ReportsScreen(
                    onOpenBudgets = { nav.navigate(BudgetsRoute) },
                    onOpenBill = { id -> nav.navigate(BillRoute(id)) },
                    onOpenExpense = { id -> nav.navigate(EditTransactionRoute(id = id)) },
                )
            }
            composable<BudgetsRoute> { BudgetsScreen(onBack = { nav.popBackStack() }) }
            composable<RecurringRoute> {
                RepeatingCalendarScreen(
                    onBack = { nav.popBackStack() },
                    onAdd = { nav.navigate(EditTransactionRoute(repeat = true)) },
                    onEditRule = { id -> nav.navigate(EditTransactionRoute(recurringId = id)) },
                    onRaise = { ruleId, cycle -> nav.navigate(EditTransactionRoute(raiseRuleId = ruleId, raiseCycle = cycle)) },
                    onOpenTransaction = { id -> nav.navigate(EditTransactionRoute(id = id)) },
                )
            }
            composable<CategoriesRoute> {
                CategoriesScreen(
                    onBack = { nav.popBackStack() },
                    onCreated = { id ->
                        nav.previousBackStackEntry?.savedStateHandle?.set(CREATED_CATEGORY_KEY, id)
                        nav.popBackStack()
                    },
                )
            }
            composable<BackupAndDataRoute> { BackupAndDataScreen(onBack = { nav.popBackStack() }) }
            composable<PrivacyRoute> { PrivacyScreen(onBack = { nav.popBackStack() }) }
            composable<BugReportsRoute> {
                BugReportListScreen(
                    onBack = { nav.popBackStack() },
                    onOpen = { id -> nav.navigate(BugReportEditRoute(id)) },
                    onNew = { nav.navigate(BugReportEditRoute()) },
                )
            }
            composable<BugReportEditRoute> { BugReportEditScreen(onBack = { nav.popBackStack() }) }
            composable<EditTransactionRoute> { entry ->
                val createdId by entry.savedStateHandle.getStateFlow<Long?>(CREATED_CATEGORY_KEY, null).collectAsStateWithLifecycle()
                val billChanged by entry.savedStateHandle.getStateFlow(BILL_CHANGED_KEY, false).collectAsStateWithLifecycle()
                EditTransactionScreen(
                    onDone = { nav.popBackStack() },
                    onDuplicate = { id ->
                        nav.navigate(EditTransactionRoute(duplicateOf = id)) {
                            popUpTo<EditTransactionRoute> { inclusive = true }
                        }
                    },
                    onManageCategories = { nav.navigate(CategoriesRoute()) },
                    onCreateCategory = { name, kind -> nav.navigate(CategoriesRoute(createName = name, createKind = kind)) },
                    createdCategoryId = createdId,
                    onCreatedCategoryHandled = { entry.savedStateHandle.remove<Long>(CREATED_CATEGORY_KEY) },
                    billChanged = billChanged,
                    onBillChangedHandled = { entry.savedStateHandle.remove<Boolean>(BILL_CHANGED_KEY) },
                    onOpenBill = { id -> nav.navigate(BillRoute(id)) },
                    onOpenRecurring = { id -> nav.navigate(EditTransactionRoute(recurringId = id)) },
                    onOpenHistory = { uid -> nav.navigate(EntryHistoryRoute("transaction", uid)) },
                    onManageMembers = { if (FeatureFlags.FAMILY_EXPENSES) nav.navigate(ExpenseFamilyRoute) },
                )
            }
            composable<BillsRoute> {
                BillsScreen(
                    onBack = { nav.popBackStack() },
                    onOpenBill = { id -> nav.navigate(BillRoute(id)) },
                    startWithAdd = it.toRoute<BillsRoute>().startWithAdd,
                )
            }
            composable<BillRoute> { entry ->
                val createdId by entry.savedStateHandle.getStateFlow<Long?>(CREATED_CATEGORY_KEY, null).collectAsStateWithLifecycle()
                BillReviewScreen(
                    onDone = {
                        nav.previousBackStackEntry?.savedStateHandle?.set(BILL_CHANGED_KEY, true)
                        nav.popBackStack()
                    },
                    onClose = { nav.popBackStack() },
                    onManageCategories = { nav.navigate(CategoriesRoute()) },
                    onCreateCategory = { name, kind -> nav.navigate(CategoriesRoute(createName = name, createKind = kind)) },
                    createdCategoryId = createdId,
                    onCreatedCategoryHandled = { entry.savedStateHandle.remove<Long>(CREATED_CATEGORY_KEY) },
                )
            }
            }
        }
    }
}

@Composable
private fun PrivateModeBanner(onTurnOff: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text("Private mode is on. Only private-space data is shown.", Modifier.weight(1f))
            TextButton(onClick = onTurnOff) { Text("Turn off") }
        }
    }
}

package com.homebudget.app.ui.navigation

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.homebudget.app.FeatureFlags
import com.homebudget.app.R
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.accounts.ACCOUNT_HANDOFF
import com.homebudget.app.ui.accounts.AccountEditorHandoff
import com.homebudget.app.ui.accounts.AccountGroup
import com.homebudget.app.ui.accounts.AccountPageScreen
import com.homebudget.app.ui.accounts.AccountsScreen
import com.homebudget.app.ui.accounts.AddNewKind
import com.homebudget.app.ui.accounts.AddNewScreen
import com.homebudget.app.ui.accounts.card.CardSetupScreen
import com.homebudget.app.ui.accounts.rememberAccountEditor
import com.homebudget.app.ui.accounts.rewards.ReloadScreen
import com.homebudget.app.ui.accounts.rewards.RewardProgramEditScreen
import com.homebudget.app.ui.accounts.rewards.RewardProgramScreen
import com.homebudget.app.ui.accounts.rewards.StoredCardEditScreen
import com.homebudget.app.ui.accounts.rewards.StoredCardListScreen
import com.homebudget.app.ui.accounts.rewards.VoucherEditScreen
import com.homebudget.app.ui.accounts.rewards.VoucherScreen
import com.homebudget.app.ui.accounts.rewards.VouchersScreen
import com.homebudget.app.ui.adminreview.AdminReviewScreen
import com.homebudget.app.ui.bills.BillReviewScreen
import com.homebudget.app.ui.bills.BillsScreen
import com.homebudget.app.ui.budgets.BudgetsScreen
import com.homebudget.app.ui.household.HouseholdScreen
import com.homebudget.app.ui.purposes.PurposePageScreen
import com.homebudget.app.ui.purposes.PurposesScreen
import com.homebudget.app.ui.recurring.RepeatingCalendarScreen
import com.homebudget.app.ui.reports.MethodExpensesScreen
import com.homebudget.app.ui.reports.ReportsScreen
import com.homebudget.app.ui.categories.CategoriesScreen
import com.homebudget.app.domain.report.PurchaseSource
import com.homebudget.app.ui.common.StockFormEvent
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
import com.homebudget.app.ui.shopping.ShoppingItemScreen
import com.homebudget.app.ui.shopping.ShoppingListScreen
import com.homebudget.app.ui.stock.AddStockItemScreen
import com.homebudget.app.ui.stock.StockItemScreen
import com.homebudget.app.ui.stock.StockListScreen
import com.homebudget.app.ui.stock.SuggestionsScreen
import com.homebudget.app.ui.stock.TrackStockScreen
import com.homebudget.app.ui.transactions.TransactionListScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

internal data class TopLevel(val label: String, @DrawableRes val icon: Int, val route: Any, val routeClass: KClass<*>)

/** The bottom bar, in order. Accounts opens from Settings and from the Dashboard. */
internal val topLevels = listOf(
    TopLevel("Dashboard", R.drawable.ic_layout_dashboard, HomeRoute, HomeRoute::class),
    TopLevel("Transactions", R.drawable.ic_receipt, TransactionsRoute(), TransactionsRoute::class),
    TopLevel("Reports", R.drawable.ic_bar_chart, ReportsRoute, ReportsRoute::class),
    TopLevel("Household", R.drawable.ic_house, HouseholdRoute, HouseholdRoute::class),
    TopLevel("Settings", R.drawable.ic_settings, SettingsRoute, SettingsRoute::class),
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
        navigationRequests.requests
            // Listening now: a request kept while the app was starting, and any kept later, can be followed.
            .onSubscription {
                this@LaunchedEffect.launch {
                    nav.currentBackStackEntryFlow.first() // The graph is set; navigating before that would fail.
                    navigationRequests.passOnKept()
                }
            }
            .collect { request ->
                when (request) {
                    NavigationRequest.RepeatingCalendar, NavigationRequest.RepeatingCalendarItem ->
                        nav.navigate(RecurringRoute) { launchSingleTop = true }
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
                            icon = { Icon(ImageVector.vectorResource(tl.icon), contentDescription = null) },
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
                    onOpenAccounts = { nav.navigate(AccountsRoute) { launchSingleTop = true } },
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
            composable<HouseholdRoute> {
                HouseholdScreen(
                    onOpenShopping = { nav.navigate(ShoppingListRoute) { launchSingleTop = true } },
                    onOpenStock = { nav.navigate(StockListRoute) { launchSingleTop = true } },
                )
            }
            composable<AccountsRoute> { entry ->
                val handoff by entry.savedStateHandle.getStateFlow<String?>(ACCOUNT_HANDOFF, null).collectAsStateWithLifecycle()
                AccountsScreen(
                    // A second quick tap comes while the page is closing: it must not close the page below too.
                    onBack = dropUnlessResumed { nav.popBackStack() },
                    onOpenAccount = { id -> nav.navigate(AccountPageRoute(id)) },
                    onOpenGroup = { g -> nav.navigate(AccountGroupRoute(g.name)) },
                    onAddNew = { nav.navigate(AddNewRoute) { launchSingleTop = true } },
                    onOpenVouchers = { nav.navigate(VouchersRoute) },
                    onOpenProgram = { id -> nav.navigate(RewardProgramRoute(id)) },
                    onOpenCard = { id -> nav.navigate(CardSetupRoute(id = id)) },
                    onNewCard = { json -> nav.navigate(CardSetupRoute(id = AccountEditorHandoff.decode(json)?.id ?: 0, handoff = json)) },
                    onRecordPayment = { id -> nav.navigate(EditTransactionRoute(type = TransactionType.TRANSFER.name, cardPaymentFor = id)) },
                    accountHandoff = handoff,
                    onAccountHandoffHandled = { entry.savedStateHandle.remove<String>(ACCOUNT_HANDOFF) },
                )
            }
            composable<AddNewRoute> {
                AddNewScreen(
                    onBack = { nav.popBackStack() },
                    onPick = { kind ->
                        if (kind == AddNewKind.BANK) {
                            // The account dialog belongs to the Accounts page, which opens it from a handoff.
                            val empty = AccountEditorHandoff(type = AccountType.SAVINGS.name).encode()
                            nav.previousBackStackEntry?.savedStateHandle?.set(ACCOUNT_HANDOFF, empty)
                            nav.popBackStack()
                        } else {
                            val next: Any = when (kind) {
                                AddNewKind.CREDIT_CARD -> CardSetupRoute()
                                AddNewKind.GIFT_CARD -> StoredCardEditRoute(type = AccountType.GIFT_CARD.name)
                                AddNewKind.RELOADABLE_CARD -> StoredCardEditRoute(type = AccountType.RELOADABLE_CARD.name)
                                AddNewKind.VOUCHER -> VoucherEditRoute()
                                else -> RewardProgramEditRoute()
                            }
                            nav.navigate(next) { popUpTo<AddNewRoute> { inclusive = true } }
                        }
                    },
                )
            }
            composable<StoredCardEditRoute> { StoredCardEditScreen(onDone = { nav.popBackStack() }) }
            composable<ReloadRoute> {
                ReloadScreen(
                    onDone = { nav.popBackStack() },
                    onRepeat = { r ->
                        nav.navigate(
                            if (r.ruleId > 0) {
                                EditTransactionRoute(recurringId = r.ruleId)
                            } else {
                                EditTransactionRoute(
                                    type = (if (r.fromAccount) TransactionType.TRANSFER else TransactionType.INCOME).name,
                                    reloadInto = r.cardId, reloadFrom = r.accountId, reloadCategory = r.categoryId,
                                    reloadAmount = r.amount,
                                )
                            },
                        )
                    },
                )
            }
            composable<VouchersRoute> {
                VouchersScreen(
                    onBack = { nav.popBackStack() },
                    onAdd = { nav.navigate(VoucherEditRoute()) },
                    onOpen = { id -> nav.navigate(VoucherRoute(id)) },
                )
            }
            composable<VoucherRoute> {
                VoucherScreen(onBack = { nav.popBackStack() }, onEdit = { id -> nav.navigate(VoucherEditRoute(id)) })
            }
            composable<VoucherEditRoute> { VoucherEditScreen(onDone = { nav.popBackStack() }) }
            composable<RewardProgramRoute> {
                RewardProgramScreen(
                    onBack = { nav.popBackStack() },
                    onEdit = { id -> nav.navigate(RewardProgramEditRoute(id)) },
                    onOpenHistory = { uid -> nav.navigate(EntryHistoryRoute("reward_program", uid)) },
                )
            }
            composable<RewardProgramEditRoute> { RewardProgramEditScreen(onDone = { nav.popBackStack() }) }
            composable<AccountGroupRoute> { entry ->
                val group = AccountGroup.fromRoute(entry.toRoute<AccountGroupRoute>().group)
                if (group == AccountGroup.GIFT || group == AccountGroup.RELOADABLE) {
                    val type = if (group == AccountGroup.GIFT) AccountType.GIFT_CARD else AccountType.RELOADABLE_CARD
                    StoredCardListScreen(
                        type = type,
                        onBack = { nav.popBackStack() },
                        onAdd = { nav.navigate(StoredCardEditRoute(type = type.name)) },
                        onOpen = { id -> nav.navigate(AccountPageRoute(id)) },
                    )
                    return@composable
                }
                val handoff by entry.savedStateHandle.getStateFlow<String?>(ACCOUNT_HANDOFF, null).collectAsStateWithLifecycle()
                AccountsScreen(
                    onOpenAccount = { id -> nav.navigate(AccountPageRoute(id)) },
                    group = group,
                    onBack = { nav.popBackStack() },
                    onOpenCard = { id -> nav.navigate(CardSetupRoute(id = id)) },
                    onNewCard = { json -> nav.navigate(CardSetupRoute(id = AccountEditorHandoff.decode(json)?.id ?: 0, handoff = json)) },
                    onRecordPayment = { id -> nav.navigate(EditTransactionRoute(type = TransactionType.TRANSFER.name, cardPaymentFor = id)) },
                    accountHandoff = handoff,
                    onAccountHandoffHandled = { entry.savedStateHandle.remove<String>(ACCOUNT_HANDOFF) },
                )
            }
            composable<AccountPageRoute> { entry ->
                val handoff by entry.savedStateHandle.getStateFlow<String?>(ACCOUNT_HANDOFF, null).collectAsStateWithLifecycle()
                val editAccount = rememberAccountEditor(
                    onOpenCard = { id -> nav.navigate(CardSetupRoute(id = id)) },
                    onNewCard = { json -> nav.navigate(CardSetupRoute(id = AccountEditorHandoff.decode(json)?.id ?: 0, handoff = json)) },
                    accountHandoff = handoff,
                    onAccountHandoffHandled = { entry.savedStateHandle.remove<String>(ACCOUNT_HANDOFF) },
                )
                AccountPageScreen(
                    onBack = { nav.popBackStack() },
                    onOpenTransactions = { id -> nav.navigate(TransactionsRoute(accountId = id)) },
                    onEditAccount = editAccount,
                    onEditCard = { id, type -> nav.navigate(StoredCardEditRoute(id, type.name)) },
                    onReload = { id -> nav.navigate(ReloadRoute(id)) },
                    onOpenRule = { id -> nav.navigate(EditTransactionRoute(recurringId = id)) },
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
                    onOpenAccounts = { nav.navigate(AccountsRoute) { launchSingleTop = true } },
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
                    onOpenTrackStock = { nav.navigate(TrackStockRoute()) },
                    onOpenMode = { if (FeatureFlags.FAMILY_SHARING) nav.navigate(ModeSettingsRoute) },
                    onRequestPrivateMode = onRequestPrivateMode,
                )
            }
            composable<AdminHistoryRoute> {
                AdminHistoryScreen(
                    onBack = { nav.popBackStack() },
                    onOpenEntry = { type, uid -> nav.navigate(EntryHistoryRoute(type, uid)) },
                )
            }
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
                    onOpenMethodExpenses = { route -> nav.navigate(route) },
                    onOpenPurposes = { nav.navigate(PurposesRoute) },
                )
            }
            composable<PaymentMethodExpensesRoute> {
                MethodExpensesScreen(
                    onBack = { nav.popBackStack() },
                    onOpenExpense = { id -> nav.navigate(EditTransactionRoute(id = id)) },
                )
            }
            composable<PurposesRoute> {
                PurposesScreen(
                    onBack = { nav.popBackStack() },
                    onOpenPurpose = { id -> nav.navigate(PurposeRoute(id)) },
                )
            }
            composable<PurposeRoute> {
                PurposePageScreen(
                    onBack = { nav.popBackStack() },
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
                val addedStockItem by entry.savedStateHandle.getStateFlow<String?>(ADDED_STOCK_ITEM_KEY, null).collectAsStateWithLifecycle()
                EditTransactionScreen(
                    onStockScreen = nav::openStockScreen,
                    addedStockItem = addedStockItem,
                    onAddedStockItemHandled = { entry.savedStateHandle.remove<String>(ADDED_STOCK_ITEM_KEY) },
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
                    onRepeatPayment = { id ->
                        nav.navigate(EditTransactionRoute(type = TransactionType.TRANSFER.name, cardPaymentFor = id, repeat = true))
                    },
                    onOpenHistory = { uid -> nav.navigate(EntryHistoryRoute("transaction", uid)) },
                    onManageMembers = { if (FeatureFlags.FAMILY_EXPENSES) nav.navigate(ExpenseFamilyRoute) },
                    onOpenSaved = { id ->
                        nav.navigate(EditTransactionRoute(id = id)) {
                            popUpTo<EditTransactionRoute> { inclusive = true }
                        }
                    },
                )
            }
            composable<ShoppingListRoute> {
                ShoppingListScreen(
                    onBack = { nav.popBackStack() },
                    onAddItem = { nav.navigate(ShoppingItemRoute()) },
                    onOpenItem = { uid -> nav.navigate(ShoppingItemRoute(uid)) },
                    onCreateExpense = nav::openExpenseFromList,
                )
            }
            composable<ShoppingItemRoute> { ShoppingItemScreen(onDone = { nav.popBackStack() }) }
            composable<StockListRoute> {
                StockListScreen(
                    onBack = { nav.popBackStack() },
                    onAddItem = { nav.navigate(AddStockItemRoute()) },
                    onOpenItem = { uid -> nav.navigate(StockItemRoute(uid)) },
                    onEditUse = { uid -> nav.navigate(StockItemRoute(uid, editUse = true)) },
                    onOpenListItem = { uid -> nav.navigate(ShoppingItemRoute(uid)) },
                    onSuggestions = { nav.navigate(StockSuggestionsRoute) },
                    onTrackSettings = { nav.navigate(TrackStockRoute(fromStock = true)) },
                )
            }
            composable<AddStockItemRoute> { entry ->
                val handBack: (String) -> Unit = { uid ->
                    nav.previousBackStackEntry?.savedStateHandle?.set(ADDED_STOCK_ITEM_KEY, uid)
                    nav.popBackStack()
                }
                val openInstead: (String) -> Unit = { uid ->
                    nav.navigate(StockItemRoute(uid)) { popUpTo<AddStockItemRoute> { inclusive = true } }
                }
                val fromLine = entry.toRoute<AddStockItemRoute>().fromLine
                AddStockItemScreen(
                    onDone = { nav.popBackStack() },
                    onExisting = if (fromLine) handBack else openInstead,
                    onAdded = handBack.takeIf { fromLine },
                )
            }
            composable<StockItemRoute> {
                StockItemScreen(
                    onBack = { nav.popBackStack() },
                    onOpenListItem = { uid -> nav.navigate(ShoppingItemRoute(uid)) },
                    onOpenPurchase = { source ->
                        when (source) {
                            is PurchaseSource.Expense -> nav.navigate(EditTransactionRoute(id = source.transactionId))
                            is PurchaseSource.Bill -> nav.navigate(BillRoute(source.billId))
                        }
                    },
                )
            }
            composable<StockSuggestionsRoute> {
                SuggestionsScreen(
                    onBack = { nav.popBackStack() },
                    onOpenItem = { uid -> nav.navigate(StockItemRoute(uid)) },
                )
            }
            composable<TrackStockRoute> { entry ->
                val closeStock: () -> Unit = { nav.popBackStack<StockListRoute>(inclusive = true) }
                TrackStockScreen(
                    onBack = { nav.popBackStack() },
                    onTurnedOff = closeStock.takeIf { entry.toRoute<TrackStockRoute>().fromStock },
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
                val addedStockItem by entry.savedStateHandle.getStateFlow<String?>(ADDED_STOCK_ITEM_KEY, null).collectAsStateWithLifecycle()
                BillReviewScreen(
                    onStockScreen = nav::openStockScreen,
                    addedStockItem = addedStockItem,
                    onAddedStockItemHandled = { entry.savedStateHandle.remove<String>(ADDED_STOCK_ITEM_KEY) },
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

/** Create expense on the shopping list. Two quick taps open one form: each has its own id and would save its own expense. */
internal fun NavController.openExpenseFromList(listUids: List<String>) =
    navigate(EditTransactionRoute(listUids = listUids)) { launchSingleTop = true }

/** The screen the item sheet's Stock part asks for. */
private fun NavController.openStockScreen(event: StockFormEvent) = when (event) {
    is StockFormEvent.SetStock -> navigate(StockItemRoute(event.itemUid, setStock = true))
    is StockFormEvent.AddItem ->
        navigate(AddStockItemRoute(event.name, event.unit.orEmpty(), event.categoryId ?: 0, fromLine = true))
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

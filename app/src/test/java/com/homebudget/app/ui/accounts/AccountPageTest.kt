package com.homebudget.app.ui.accounts

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.accounts.rewards.StoredCardPageUiState
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** A tap on any account opens its page; the page's Transactions row opens that account's entries (made-up data). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class AccountPageTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories

    private val openedAccounts = mutableListOf<Long>()
    private val openedTransactions = mutableListOf<Long>()
    private val edited = mutableListOf<Long>()
    private val addedFor = mutableListOf<Long>()
    private val openedMethods = mutableListOf<Pair<Long, Long>>()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun save(name: String, type: AccountType, opening: Long): Long =
        runBlocking { repos.accounts().save(Account(name = name, type = type, openingBalance = opening)) }

    private fun load(id: Long, space: SpaceProvider = SharedSpaceProvider): AccountPageUiState {
        val vm = viewModels.track(AccountPageViewModel(repos.accounts(space), SavedStateHandle(mapOf("accountId" to id))))
        return runBlocking { vm.state.first { !it.loading } }
    }

    // ---- what the page loads ----

    @Test
    fun aBankAccountShowsItsBalanceAndNoOwedAmount() {
        val id = save("Test savings", AccountType.SAVINGS, 100_000)
        val state = load(id)
        assertEquals("Test savings", state.account?.name)
        assertEquals(100_000L, state.balance)
        assertNull(state.owed)
        assertNull(state.error)
    }

    @Test
    fun aCreditCardAlsoShowsWhatIsOwed() {
        val id = save("Test card", AccountType.CREDIT_CARD, -50_000)
        val state = load(id)
        assertEquals(-50_000L, state.balance)
        assertEquals(50_000L, state.owed)
    }

    @Test
    fun giftAndReloadableCardsShowABalanceAndNoOwedAmount() {
        for (type in listOf(AccountType.GIFT_CARD, AccountType.RELOADABLE_CARD)) {
            val state = load(save("Test $type", type, 50_000))
            assertEquals(50_000L, state.balance)
            assertNull(state.owed)
        }
    }

    @Test
    fun aMissingAccountAndAnAccountOfTheOtherSpaceAreNotFound() {
        val id = save("Test savings", AccountType.SAVINGS, 0)
        assertTrue(load(4_321).notFound)
        val other = load(id, FakeSpaceProvider(Space.PRIVATE))
        assertTrue(other.notFound)
        assertNull(other.account)
    }

    // ---- the page ----

    private fun page(state: AccountPageUiState, methods: PaymentMethodsUiState = PaymentMethodsUiState(loading = false)) {
        compose.setContent {
            AppTheme {
                AccountPageContent(
                    state = state,
                    methods = methods,
                    onBack = {},
                    onOpenTransactions = { openedTransactions += it },
                    onEditAccount = { edited += it },
                    onAddMethod = { addedFor += it },
                    onOpenMethod = { method, account -> openedMethods += method to account },
                    card = StoredCardPageUiState(card = state.account?.takeIf { it.type.isStoredValueCard }, remaining = state.balance),
                )
            }
        }
    }

    private fun stateOf(type: AccountType, id: Long = 7, balance: Long = 100_000, archived: Boolean = false) =
        AccountPageUiState(
            loading = false,
            account = Account(id, "Test account", type, archived = archived),
            balance = balance,
            owed = if (type == AccountType.CREDIT_CARD) maxOf(0L, -balance) else null,
        )

    private val upi = PaymentMethod(
        id = 10, name = "UPI app X", type = PaymentMethodType.UPI, accountIds = setOf(7L), defaultAccountIds = setOf(7L),
    )

    @Test
    fun theTransactionsRowOpensOnlyThisAccountsTransactions() {
        page(stateOf(AccountType.SAVINGS))
        compose.onNodeWithTag("accountPage").assertIsDisplayed()
        compose.onNodeWithText("Savings · Active").assertIsDisplayed()
        compose.onNodeWithText("₹1,000.00").assertExists()
        compose.onNodeWithText("Transactions").performClick()
        assertEquals(listOf(7L), openedTransactions)
    }

    @Test
    fun aGiftCardPageNamesItsTypeAndHasPaymentMethods() {
        page(stateOf(AccountType.GIFT_CARD))
        compose.onNodeWithText("Gift card · Active").assertIsDisplayed()
        compose.onNodeWithText("₹1,000.00").assertExists()
        compose.onNodeWithTag("paymentMethodsSection").assertIsDisplayed()
    }

    @Test
    fun aReloadableCardPageNamesItsType() {
        page(stateOf(AccountType.RELOADABLE_CARD))
        compose.onNodeWithText("Reloadable card · Active").assertIsDisplayed()
        compose.onNodeWithText("₹1,000.00").assertExists()
    }

    @Test
    fun aCashAccountPageHasPaymentMethodsAndTransactions() {
        page(stateOf(AccountType.CASH, id = 8))
        compose.onNodeWithTag("paymentMethodsSection").assertIsDisplayed()
        compose.onNodeWithText("Transactions").performClick()
        assertEquals(listOf(8L), openedTransactions)
    }

    @Test
    fun aCardPageShowsWhatIsOwedAndOpensItsTransactions() {
        page(stateOf(AccountType.CREDIT_CARD, id = 9, balance = -50_000))
        compose.onNodeWithText("₹500.00").assertExists()
        compose.onNodeWithText("owed", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("paymentMethodsSection").assertIsDisplayed()
        compose.onNodeWithText("Transactions").performClick()
        assertEquals(listOf(9L), openedTransactions)
    }

    @Test
    fun methodsAreAddedAndOpenedForThisAccount() {
        page(stateOf(AccountType.SAVINGS), PaymentMethodsUiState(loading = false, active = listOf(upi)))
        compose.onNodeWithTag("addPaymentMethod").performClick()
        compose.onNodeWithTag("methodRow_10").performClick()
        assertEquals(listOf(7L), addedFor)
        assertEquals(listOf(10L to 7L), openedMethods)
    }

    @Test
    fun anArchivedAccountListsItsMethodsWithoutAdd() {
        page(stateOf(AccountType.SAVINGS, archived = true), PaymentMethodsUiState(loading = false, active = listOf(upi)))
        compose.onNodeWithText("Savings · Archived").assertIsDisplayed()
        compose.onNodeWithTag("methodRow_10").assertIsDisplayed()
        compose.onNodeWithTag("addPaymentMethod").assertDoesNotExist()
    }

    @Test
    fun anInvestmentAccountPageOffersNoPaymentMethods() {
        page(stateOf(AccountType.INVESTMENT))
        compose.onNodeWithTag("paymentMethodsSection").assertDoesNotExist()
        compose.onNodeWithText("Transactions").assertIsDisplayed()
    }

    @Test
    fun theMenuEditsThisAccount() {
        page(stateOf(AccountType.SAVINGS))
        compose.onNodeWithContentDescription("More options for Test account").performClick()
        compose.onNodeWithText("Edit account").performClick()
        assertEquals(listOf(7L), edited)
    }

    @Test
    fun aLoadFailureIsShownWithoutTheTransactionsRow() {
        page(AccountPageUiState(loading = false, error = "Could not load the account"))
        compose.onNodeWithText("Could not load the account").assertIsDisplayed()
        compose.onNodeWithText("Transactions").assertDoesNotExist()
    }

    // ---- the taps on Accounts ----

    private val accounts = AccountsUiState(
        loading = false,
        active = listOf(
            AccountWithBalance(Account(1, "Test savings", AccountType.SAVINGS), 100_000),
            AccountWithBalance(Account(2, "Test cash", AccountType.CASH), 5_000),
            AccountWithBalance(
                Account(3, "Test card", AccountType.CREDIT_CARD), -20_000,
                owed = 20_000, nextDue = null, canRecordPayment = true,
            ),
        ),
        total = 85_000,
        defaultAccountId = 1,
    )

    private fun accountsScreen(group: AccountGroup?, methods: PaymentMethodsUiState) {
        compose.setContent {
            AppTheme {
                AccountsContent(
                    state = accounts,
                    group = group,
                    onAdd = {},
                    onOpenAccount = { openedAccounts += it },
                    onOpenGroup = {},
                    onBack = {},
                    onEdit = {},
                    onUpdateValue = {},
                    onSetDefault = {},
                    onRecordPayment = {},
                    methods = methods,
                    onOpenMethod = { openedMethods += it to 0L },
                )
            }
        }
    }

    private fun rowLabelled(label: String) = SemanticsMatcher("click label is '$label'") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    @Test
    fun aBankAndACashRowOpenTheirAccountPage() {
        accountsScreen(AccountGroup.BANK, PaymentMethodsUiState(loading = false))
        compose.onNode(rowLabelled("Open Test savings")).performClick()
        compose.onNode(rowLabelled("Open Test cash")).performClick()
        assertEquals(listOf(1L, 2L), openedAccounts)
        assertTrue(openedTransactions.isEmpty())
    }

    @Test
    fun aCardRowOpensItsAccountPage() {
        accountsScreen(AccountGroup.CARDS, PaymentMethodsUiState(loading = false))
        compose.onNode(rowLabelled("Open Test card")).performClick()
        assertEquals(listOf(3L), openedAccounts)
    }

    @Test
    fun accountsListsMethodsThatHaveNoAccount() {
        val unlinked = PaymentMethod(id = 12, name = "Wallet Z", type = PaymentMethodType.WALLET_APP)
        accountsScreen(null, PaymentMethodsUiState(loading = false, active = listOf(upi, unlinked)))
        compose.onNodeWithText("Not linked to an account").assertIsDisplayed()
        compose.onNodeWithTag("methodRow_10").assertDoesNotExist()
        compose.onNodeWithTag("methodRow_12").performClick()
        assertEquals(listOf(12L to 0L), openedMethods)
    }

    @Test
    fun accountsHasNoNotLinkedPartWhenEveryMethodHasAnAccount() {
        accountsScreen(null, PaymentMethodsUiState(loading = false, active = listOf(upi)))
        compose.onNodeWithText("Not linked to an account").assertDoesNotExist()
    }
}

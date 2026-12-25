package com.homebudget.app.ui.accounts

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RoomInvestmentRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.theme.AppTheme
import com.homebudget.app.ui.TestViewModels
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** 0.5.0 A10.1/A10.2: the Accounts screens as drawn in M050-14, and the account dialog's help icon (made-up data). */
@RunWith(AndroidJUnit4::class)
// A tall window so every lazy row and the whole dialog are composed and on screen (the default 470 dp window cuts them off).
@Config(qualifiers = "w400dp-h2000dp")
class AccountsContentComposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()

    private var added = 0
    private var closed = 0
    private var openedGroup: AccountGroup? = null
    private var recorded: Long? = null
    private var edited: Long? = null
    private var defaulted: Long? = null
    private var valueFor: Long? = null

    private fun bank(id: Long, name: String, type: AccountType = AccountType.SAVINGS, balance: Long = 100_000) =
        AccountWithBalance(Account(id, name, type), balance)

    private fun card(id: Long, name: String, balance: Long, due: LocalDate? = null, archived: Boolean = false) =
        AccountWithBalance(
            Account(id, name, AccountType.CREDIT_CARD, includeInTotal = true, archived = archived),
            balance,
            owed = if (balance < 0) -balance else 0L,
            nextDue = due,
            canRecordPayment = !archived,
        )

    private fun show(state: AccountsUiState, group: AccountGroup?, fontScale: Float? = null) {
        compose.setContent {
            AppTheme {
                val content = @androidx.compose.runtime.Composable {
                    AccountsContent(
                        state = state,
                        group = group,
                        onAdd = { added++ },
                        onOpenAccount = {},
                        onOpenGroup = { openedGroup = it },
                        onBack = { closed++ },
                        onEdit = { edited = it.account.id },
                        onUpdateValue = { valueFor = it.account.id },
                        onSetDefault = { defaulted = it },
                        onRecordPayment = { recorded = it },
                    )
                }
                if (fontScale == null) {
                    content()
                } else {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { content() }
                }
            }
        }
    }

    /** Accounts is no longer a tab: its first page has Back too (A5). */
    @Test
    fun theFirstPageHasBack() {
        show(sample, group = null)
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, closed)
    }

    private val sample = AccountsUiState(
        loading = false,
        active = listOf(
            bank(1, "Fake wallet", AccountType.CASH),
            bank(2, "Fake savings"),
            bank(3, "Fake fund", AccountType.INVESTMENT),
            card(4, "Fake owing card", -820_000, due = LocalDate.of(2027, 2, 4)),
            AccountWithBalance(Account(5, "Fake credit card", AccountType.CREDIT_CARD), 60_000, owed = 0, nextDue = null, canRecordPayment = true),
        ),
        archived = listOf(bank(6, "Fake old savings"), card(7, "Fake old card", 0, archived = true)),
        total = 4_130_000,
        defaultAccountId = 1,
    )

    @Test
    fun mainScreenShowsTheTotalCardAndBothGroups() {
        show(sample, group = null)
        compose.onNodeWithText("Total balance").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bank Accounts, 3 accounts", substring = true).assertIsDisplayed()
        // One card owes 8,200, the other is 600 in credit.
        compose.onNodeWithContentDescription("owed", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Credit Cards, 2 cards", substring = true).performClick()
        assertEquals(AccountGroup.CARDS, openedGroup)
    }

    @Test
    fun mainScreenHasOnePlusAndNoInlineAddAndGroupsStayWithZeroAccounts() {
        show(AccountsUiState(loading = false), group = null)
        compose.onNodeWithContentDescription("Bank Accounts, 0 accounts").assertIsDisplayed()
        compose.onNodeWithContentDescription("Credit Cards, 0 cards").assertIsDisplayed()
        compose.onNodeWithText("0 accounts").assertIsDisplayed()
        compose.onNodeWithText("0 cards").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Add account").assertCountEquals(1)
        compose.onNodeWithTag("addAccountPlus").performClick()
        assertEquals(1, added)
    }

    @Test
    fun drillInHasHeadingPlusAndInlineAddAccount() {
        show(sample, group = AccountGroup.BANK)
        compose.onAllNodesWithText("Bank Accounts").assertCountEquals(2) // top bar title and section heading
        compose.onAllNodesWithContentDescription("Add account").assertCountEquals(2)
        compose.onNodeWithTag("addAccountInline").performClick()
        compose.onNodeWithTag("addAccountPlus").performClick()
        assertEquals(2, added)
        compose.onNodeWithText("Fake savings").assertIsDisplayed()
        compose.onAllNodesWithText("Fake owing card").assertCountEquals(0)
    }

    @Test
    fun everyOldActionIsStillReachableOnABankDrillIn() {
        show(sample, group = AccountGroup.BANK)
        compose.onNodeWithContentDescription("Edit Fake savings").performClick()
        assertEquals(2L, edited)
        compose.onNodeWithContentDescription("Set Fake savings as default account").performClick()
        assertEquals(2L, defaulted)
        compose.onNodeWithText("Update current value").performClick()
        assertEquals(3L, valueFor)
        compose.onNodeWithText("Current value not set").assertIsDisplayed()
        compose.onNodeWithText("Archived").assertIsDisplayed()
        compose.onNodeWithText("Fake old savings").assertIsDisplayed()
        compose.onNodeWithText("Default", substring = true).assertIsDisplayed()
    }

    @Test
    fun cardRowsShowOwedInCreditDueDateAndRecordPayment() {
        show(sample, group = AccountGroup.CARDS)
        compose.onNodeWithText("Credit card · Due 4 Feb").assertIsDisplayed()
        compose.onAllNodesWithText("owed").assertCountEquals(2) // the owing card and the archived card at 0
        compose.onNodeWithText("in credit").assertIsDisplayed()
        compose.onNodeWithContentDescription("Owed ₹8,200.00").assertIsDisplayed()
        compose.onNodeWithContentDescription("In credit ₹600.00").assertIsDisplayed()
        compose.onNodeWithContentDescription("Record payment, Fake owing card").performClick()
        assertEquals(4L, recorded)
        compose.onNodeWithContentDescription("Edit Fake owing card").performClick()
        assertEquals(4L, edited)
    }

    @Test
    fun archivedCardsHaveNoRecordPayment() {
        show(sample, group = AccountGroup.CARDS)
        compose.onNodeWithText("Fake old card").assertIsDisplayed()
        compose.onAllNodesWithText("Record payment").assertCountEquals(2) // the two active cards only
        compose.onAllNodesWithContentDescription("Record payment, Fake old card").assertCountEquals(0)
    }

    @Test
    fun anEmptyCardsGroupSaysSoAndKeepsAddAccount() {
        show(AccountsUiState(loading = false), group = AccountGroup.CARDS)
        compose.onNodeWithText("No cards yet.").assertIsDisplayed()
        compose.onNodeWithTag("addAccountInline").assertIsDisplayed()
    }

    @Test
    fun loadingAndErrorStatesStayAsTheyWere() {
        show(AccountsUiState(loading = false, error = "Could not load accounts"), group = null)
        compose.onNodeWithText("Something went wrong").assertIsDisplayed()
        compose.onNodeWithText("Could not load accounts").assertIsDisplayed()
    }

    @Test
    fun largestFontKeepsTheGroupRowsAndTheirCountVisible() {
        show(sample, group = null, fontScale = 2f)
        compose.onNodeWithContentDescription("Bank Accounts, 3 accounts", substring = true).assertIsDisplayed()
        compose.onNodeWithText("3 accounts").assertExists()
        compose.onNodeWithText("₹3,000.00").assertExists()
        compose.onNodeWithContentDescription("Credit Cards, 2 cards", substring = true).assertIsDisplayed()
    }

    @Test
    fun largestFontKeepsCardActionsReachable() {
        show(sample, group = AccountGroup.CARDS, fontScale = 2f)
        compose.onNodeWithContentDescription("Record payment, Fake owing card").assertExists()
        compose.onNodeWithContentDescription("Edit Fake owing card").assertExists()
    }

    @Test
    fun ruleSummaryReadsLikeTheMockup() {
        val use = com.homebudget.app.data.repository.RuleUse(
            ruleId = 1, label = "Fake salary", type = com.homebudget.app.domain.model.TransactionType.INCOME,
            frequency = com.homebudget.app.domain.model.Frequency.MONTHLY, interval = 1,
            startAt = java.time.LocalDateTime.of(2026, 11, 1, 9, 0),
        )
        assertEquals("Fake salary (income, monthly, 1st)", use.summary())
        assertEquals("Fake salary (income, monthly, 1st) (deleted)", use.copy(deleted = true).summary())
        assertTrue(use.copy(label = "").summary().startsWith("Repeating entry"))
    }

    // ---- A10.2: the help icon beside Include in total balance ----

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
    }

    @Test
    fun includeInTotalHasAHelpIconThatOpensTheSheetAndKeepsTypedValues() {
        val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
        val repos = TestRepositories(db, clock)
        val vm = viewModels.track(AccountsViewModel(
            repos.accounts(),
            RoomInvestmentRepository(db, clock, repos.writer, SharedSpaceProvider),
            UserMessages(),
            SavedStateHandle(),
            SharedSpaceProvider,
            TestTodayProvider(LocalDate.of(2026, 11, 20)),
        ))
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake half-typed", openingText = "12+3", includeInTotal = false) }

        compose.setContent {
            AppTheme {
                val e by vm.editor.collectAsStateWithLifecycle()
                // The dialog body without its AlertDialog window (Robolectric never idles with a text field in one).
                e?.let { Column { AccountEditorDialogContent(it, vm, onPickType = {}, onDelete = {}) } }
            }
        }

        compose.onNodeWithContentDescription("Help: Include in total balance").assertIsDisplayed()
        compose.onNodeWithContentDescription("Help: Include in total balance").performClick()
        compose.onNodeWithTag("helpSheetTitle").assertIsDisplayed()
        compose.onNodeWithTag("helpSheetClose").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("helpSheetTitle").assertDoesNotExist()

        val e = vm.editor.value!!
        assertEquals("Fake half-typed", e.name)
        assertEquals("12+3", e.openingText)
        assertEquals(false, e.includeInTotal)
        assertEquals(AccountType.SAVINGS, e.type)
    }
}

package com.homebudget.app.ui.accounts.rewards

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.ui.accounts.AccountPageContent
import com.homebudget.app.ui.accounts.AccountPageUiState
import com.homebudget.app.ui.accounts.PaymentMethodsUiState
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The card part of the account page: what it loads, its menu actions and what it shows (made-up data only). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class StoredCardPageTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var kit: RewardsKit
    private val openedTransactions = mutableListOf<Long>()

    @Before
    fun setUp() {
        kit = RewardsKit()
    }

    @After
    fun tearDown() = kit.close()

    private fun card(type: AccountType = AccountType.RELOADABLE_CARD) = kit.account("Fake card", type)

    private fun viewModel(id: Long) = kit.viewModels.track(
        StoredCardPageViewModel(
            kit.accounts, kit.bills, kit.recurring, kit.messages, kit.today, SavedStateHandle(mapOf("accountId" to id)),
        ),
    )

    private fun load(id: Long): StoredCardPageUiState {
        val vm = viewModel(id)
        return runBlocking { withTimeout(10_000) { vm.state.first { it.card != null } } }
    }

    private fun repeatingTransfer(bank: Long, card: Long) = runBlocking {
        kit.recurring.saveRule(
            RuleDraft(
                type = TransactionType.TRANSFER, amount = 100_000, accountId = bank, toAccountId = card,
                frequency = Frequency.MONTHLY, firstDue = kit.date.atTime(9, 0),
            ),
        )
    }

    // ---- what the page loads ----

    @Test
    fun aDueRepeatingReloadGivesTheDueDate() {
        val bank = kit.account("Fake bank")
        val id = card()
        repeatingTransfer(bank, id)

        val state = load(id)

        assertEquals(kit.date, state.due)
        assertEquals(1, state.reloads.size)
        assertTrue(state.reloads.single().fromAccount)
    }

    @Test
    fun anArchivedCardIsNotShownAsDue() {
        val bank = kit.account("Fake bank")
        val id = card()
        repeatingTransfer(bank, id)
        runBlocking { kit.accounts.setArchived(id, true) }

        val state = load(id)

        assertNull(state.due)
        assertEquals(1, state.reloads.size)
    }

    @Test
    fun aCardIsExpiredFromTheDayAfterItsExpiryDate() {
        val past = kit.account("Fake old card", AccountType.GIFT_CARD, expiresOn = kit.date.minusDays(1))
        val last = kit.account("Fake last day card", AccountType.GIFT_CARD, expiresOn = kit.date)

        assertTrue(load(past).expired)
        assertFalse(load(last).expired)
    }

    @Test
    fun aCardNeverUsedCanBeDeleted() {
        assertTrue(load(card()).canDelete)
    }

    @Test
    fun aCardWithAnEntryCannotBeDeleted() {
        val bank = kit.account("Fake bank")
        val id = card()
        runBlocking {
            kit.transactions.save(
                Transaction(
                    type = TransactionType.TRANSFER, amount = 1_000, accountId = bank, toAccountId = id,
                    occurredAt = kit.date.atTime(9, 0),
                ),
            )
        }

        assertFalse(load(id).canDelete)
    }

    @Test
    fun aCardWithABillCannotBeDeleted() {
        val id = card()
        runBlocking {
            kit.db.billDao().insert(
                BillEntity(
                    merchant = "Fake Stationery", billDate = FloatingTime.toStored(kit.date.atTime(9, 0)), total = null,
                    accountId = id, imageFile = null, ocrText = null, status = BillStatus.DRAFT, createdAt = 1, updatedAt = 1,
                ),
            )
        }

        assertFalse(load(id).canDelete)
    }

    @Test
    fun aCardWithARepeatingRuleCannotBeDeleted() {
        val bank = kit.account("Fake bank")
        val id = card()
        repeatingTransfer(bank, id)

        assertFalse(load(id).canDelete)
    }

    @Test
    fun archiveArchivesTheCard() {
        val id = card()

        viewModel(id).archive()

        assertTrue(kit.waitUntil { kit.stored(id).archived })
    }

    @Test
    fun restoreBringsAnArchivedCardBack() {
        val id = card()
        runBlocking { kit.accounts.setArchived(id, true) }

        viewModel(id).restore()

        assertTrue(kit.waitUntil { !kit.stored(id).archived })
    }

    // ---- the page ----

    private val account = Account(7, "Fake card", AccountType.RELOADABLE_CARD)

    private fun method(id: Long, name: String) =
        PaymentMethod(id = id, name = name, type = PaymentMethodType.UPI, accountIds = setOf(7L))

    private fun page(
        archived: Boolean = false,
        canDelete: Boolean = false,
        methods: List<PaymentMethod> = emptyList(),
    ) {
        val shown = account.copy(archived = archived)
        compose.setContent {
            AppTheme {
                AccountPageContent(
                    state = AccountPageUiState(loading = false, account = shown, balance = 50_000),
                    methods = PaymentMethodsUiState(loading = false, active = methods),
                    onBack = {},
                    onOpenTransactions = { openedTransactions += it },
                    onEditAccount = {},
                    onAddMethod = {},
                    onOpenMethod = { _, _ -> },
                    card = StoredCardPageUiState(card = shown, remaining = 50_000, canDelete = canDelete),
                )
            }
        }
    }

    private fun openMenu() = compose.onNodeWithContentDescription("More options for Fake card").performClick()

    @Test
    fun aCardWithoutLinkedMethodsSaysNoneLinked() {
        page()
        compose.onNodeWithText("None linked").assertExists()
    }

    @Test
    fun aCardListsItsOneLinkedMethod() {
        page(methods = listOf(method(10, "Fake method A")))
        compose.onNodeWithTag("methodRow_10").assertExists()
        compose.onNodeWithText("None linked").assertDoesNotExist()
    }

    @Test
    fun aCardListsSeveralLinkedMethods() {
        page(methods = listOf(method(10, "Fake method A"), method(11, "Fake method B")))
        compose.onNodeWithTag("methodRow_10").assertExists()
        compose.onNodeWithTag("methodRow_11").assertExists()
        compose.onNodeWithText("None linked").assertDoesNotExist()
    }

    @Test
    fun thePageHasOneTransactionsRowThatOpensTheCardsTransactions() {
        page()
        compose.onAllNodesWithText("Transactions").assertCountEquals(1)
        compose.onNodeWithText("Transactions").performClick()
        assertEquals(listOf(7L), openedTransactions)
    }

    @Test
    fun theMenuOfAnUnusedCardOffersDelete() {
        page(canDelete = true)
        openMenu()
        compose.onNodeWithText("Delete").assertExists()
        compose.onNodeWithText("Archive").assertExists()
    }

    @Test
    fun theMenuOfAUsedCardHasNoDelete() {
        page()
        openMenu()
        compose.onNodeWithText("Archive").assertExists()
        compose.onNodeWithText("Delete").assertDoesNotExist()
    }

    @Test
    fun theMenuOfAnArchivedCardOffersRestore() {
        page(archived = true)
        openMenu()
        compose.onNodeWithText("Restore").assertExists()
        compose.onNodeWithText("Archive").assertDoesNotExist()
    }
}

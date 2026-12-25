package com.homebudget.app.ui.accounts

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The "Payment methods" part of an account's page and the Add or Edit form (made-up data). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class PaymentMethodsSectionComposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private var added = 0
    private var opened: Long? = null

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

    private fun show(fontScale: Float? = null, content: @Composable () -> Unit) {
        compose.setContent {
            AppTheme {
                if (fontScale == null) {
                    content()
                } else {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { content() }
                }
            }
        }
    }

    private val upi = PaymentMethod(
        id = 10, name = "UPI app X", type = PaymentMethodType.UPI, accountIds = setOf(1L, 2L), defaultAccountIds = setOf(1L),
    )
    private val oldCard = PaymentMethod(
        id = 11, name = "Card Y", type = PaymentMethodType.CARD, active = false, accountIds = setOf(1L),
    )
    private val unlinked = PaymentMethod(id = 12, name = "Wallet Z", type = PaymentMethodType.WALLET_APP)

    private val listed = PaymentMethodsUiState(loading = false, active = listOf(upi, unlinked), inactive = listOf(oldCard))

    private fun section(state: PaymentMethodsUiState, accountId: Long = 1, canAdd: Boolean = true, fontScale: Float? = null) =
        show(fontScale) {
            PaymentMethodsSection(state, accountId, canAdd, onAdd = { added++ }, onOpen = { opened = it })
        }

    // ---- the section of one account ----

    @Test
    fun methodsOfTheAccountAreListedWithTypeStateAndDefault() {
        section(listed)
        compose.onNodeWithTag("methodRow_10").assertTextContains("UPI app X").assertTextContains("UPI · Active · Default")
        compose.onNodeWithTag("methodRow_11").assertTextContains("Card Y").assertTextContains("Card · Inactive")
        compose.onNodeWithTag("methodRow_12").assertDoesNotExist()

        compose.onNodeWithTag("methodRow_11").assertHasClickAction().performClick()
        assertEquals(11L, opened)
        compose.onNodeWithTag("addPaymentMethod").performClick()
        assertEquals(1, added)
    }

    @Test
    fun aSharedMethodIsDefaultOnlyOnTheAccountThatHasItAsDefault() {
        section(listed, accountId = 2)
        compose.onNodeWithTag("methodRow_10").assertTextContains("UPI · Active")
        compose.onAllNodesWithText("UPI · Active · Default").assertCountEquals(0)
        compose.onNodeWithTag("methodRow_11").assertDoesNotExist()
    }

    @Test
    fun anAccountWithoutMethodsSaysSoAndOffersAdd() {
        section(listed, accountId = 9)
        compose.onNodeWithText("No payment methods yet.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Add payment method").assertIsDisplayed()
    }

    @Test
    fun withoutAddTheListStaysAndThereIsNoAddButton() {
        section(listed, canAdd = false)
        compose.onNodeWithTag("addPaymentMethod").assertDoesNotExist()
        compose.onNodeWithTag("methodRow_10").assertIsDisplayed()
    }

    @Test
    fun loadingAndALoadFailureShowNeitherRowsNorTheEmptyText() {
        section(PaymentMethodsUiState(loading = false, error = "Could not load payment methods"))
        compose.onNodeWithText("Could not load payment methods").assertIsDisplayed()
        compose.onNodeWithText("No payment methods yet.").assertDoesNotExist()
    }

    @Test
    fun whileLoadingTheEmptyTextIsNotShown() {
        section(PaymentMethodsUiState())
        compose.onNodeWithText("No payment methods yet.").assertDoesNotExist()
    }

    @Test
    fun atTheLargestFontTheRowsAndAddStayReadable() {
        section(listed, fontScale = 2f)
        compose.onNodeWithTag("addPaymentMethod").assertIsDisplayed()
        compose.onNodeWithTag("methodRow_10").assertIsDisplayed().assertTextContains("UPI · Active · Default")
        compose.onNodeWithTag("methodRow_11").assertIsDisplayed()
    }

    @Test
    fun methodsWithoutAnAccountAreListedUnderTheirOwnHeading() {
        show { NotLinkedMethods(listed, onOpen = { opened = it }) }
        compose.onNodeWithText("Not linked to an account").assertIsDisplayed()
        compose.onNodeWithTag("methodRow_10").assertDoesNotExist()
        compose.onNodeWithTag("methodRow_12").performClick()
        assertEquals(12L, opened)
    }

    @Test
    fun theNotLinkedHeadingIsAbsentWhenEveryMethodHasAnAccount() {
        show { NotLinkedMethods(PaymentMethodsUiState(loading = false, active = listOf(upi)), onOpen = {}) }
        compose.onNodeWithText("Not linked to an account").assertDoesNotExist()
    }

    // ---- the form ----

    private fun account(name: String, type: AccountType): Long =
        runBlocking { repos.accounts().save(Account(name = name, type = type)) }

    private fun methods() = PaymentMethodRepository(db, clock, repos.writer, SharedSpaceProvider)

    private fun add(name: String, vararg accounts: Long): Long = runBlocking {
        methods().save(PaymentMethod(name = name, type = PaymentMethodType.UPI, accountIds = accounts.toSet()))
    }

    private fun vm(): PaymentMethodsViewModel {
        val vm = viewModels.track(
            PaymentMethodsViewModel(methods(), repos.accounts(), UserMessages(), SavedStateHandle(), SharedSpaceProvider),
        )
        compose.waitUntil(10_000) { !vm.state.value.loading }
        return vm
    }

    private fun showForm(vm: PaymentMethodsViewModel, fontScale: Float? = null) = show(fontScale) {
        val state by vm.state.collectAsStateWithLifecycle()
        PaymentMethodEditorScreen(state, vm)
    }

    @Test
    fun theAddFormOffersEveryAccountExceptInvestmentsAndTheDefaultOfTheOpeningAccount() {
        val savings = account("Test savings", AccountType.SAVINGS)
        val other = account("Test other", AccountType.OTHER)
        val fund = account("Test fund", AccountType.INVESTMENT)
        val vm = vm()
        vm.openNew(savings)
        showForm(vm)

        compose.onNodeWithText("Add payment method").assertIsDisplayed()
        compose.onNodeWithTag("methodAccount_$savings").assertIsOn()
        compose.onNodeWithTag("methodAccount_$other").assertIsOff()
        compose.onNodeWithTag("methodAccount_$fund").assertDoesNotExist()
        compose.onNodeWithText("Make default for Test savings").assertIsDisplayed()
        compose.onNodeWithTag("methodDefault").assertIsOff()
        compose.onNodeWithTag("methodActive").assertDoesNotExist()
        compose.onNodeWithText("Delete payment method").assertDoesNotExist()
    }

    @Test
    fun theFormSavesATypedNameOfSixtyCharactersAndAPickedType() {
        val savings = account("Test savings", AccountType.SAVINGS)
        val vm = vm()
        vm.openNew(savings)
        showForm(vm)
        val name = "n".repeat(60)

        compose.onNodeWithTag("methodName").performTextInput(name)
        compose.onNodeWithTag("methodType").performClick()
        listOf("UPI", "Card", "Wallet app", "Net banking", "Cash", "Other").forEach {
            compose.onNodeWithText(it).assertExists()
        }
        compose.onNodeWithText("Net banking").performClick()
        compose.onNodeWithText("Save payment method").performScrollTo().performClick()
        compose.waitUntil(10_000) { vm.state.value.editor == null }

        val saved = runBlocking { methods().observeMethods().first() }.single()
        assertEquals(name, saved.name)
        assertEquals(PaymentMethodType.NET_BANKING, saved.type)
    }

    @Test
    fun theOnlyTickedAccountCannotBeUnticked() {
        val savings = account("Test savings", AccountType.SAVINGS)
        val current = account("Test current", AccountType.CURRENT)
        val vm = vm()
        vm.openNew(savings)
        showForm(vm)

        compose.onNodeWithTag("methodAccount_$savings").assertIsNotEnabled()
        compose.onNodeWithTag("methodAccount_$current").performClick()
        compose.onNodeWithTag("methodAccount_$savings").assertIsEnabled()
    }

    @Test
    fun editingFromNotLinkedHidesTheDefaultAndAllowsNoAccount() {
        val savings = account("Test savings", AccountType.SAVINGS)
        val id = add("UPI app X", savings)
        runBlocking { db.paymentMethodDao().deleteLinksForMethod(id) }
        val vm = vm()
        compose.waitUntil(10_000) { vm.state.value.active.singleOrNull()?.accountIds?.isEmpty() == true }
        vm.openEdit(id)
        showForm(vm)

        compose.onNodeWithText("Edit payment method").assertIsDisplayed()
        compose.onNodeWithTag("methodDefault").assertDoesNotExist()
        compose.onNodeWithTag("methodAccount_$savings").performClick()
        compose.onNodeWithTag("methodAccount_$savings").assertIsOn().assertIsEnabled()
        compose.onNodeWithTag("methodActive").assertIsOn()
    }

    @Test
    fun switchingActiveOffDisablesTheDefault() {
        val savings = account("Test savings", AccountType.SAVINGS)
        val id = add("UPI app X", savings)
        val vm = vm()
        compose.waitUntil(10_000) { vm.state.value.active.isNotEmpty() }
        vm.openEdit(id, savings)
        showForm(vm)

        compose.onNodeWithTag("methodActive").performScrollTo().performClick()
        compose.onNodeWithTag("methodActive").assertIsOff()
        compose.onNodeWithTag("methodDefault").assertIsNotEnabled().assertIsOff()
    }

    @Test
    fun deleteAsksFirstAndCancelKeepsTheMethod() {
        val savings = account("Test savings", AccountType.SAVINGS)
        val id = add("UPI app X", savings)
        val vm = vm()
        compose.waitUntil(10_000) { vm.state.value.active.isNotEmpty() }
        vm.openEdit(id, savings)
        showForm(vm)

        compose.onNodeWithText("Delete payment method").performScrollTo().performClick()
        compose.onNodeWithText("Delete payment method?").assertIsDisplayed()
        compose.onAllNodesWithText("Cancel").assertCountEquals(2) // the form's and the question's
        compose.onNodeWithText("Delete").assertIsDisplayed()
        assertEquals(1, runBlocking { db.paymentMethodDao().getAll() }.size)

        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(10_000) { vm.state.value.editor == null }
        assertEquals(0, runBlocking { db.paymentMethodDao().getAll() }.size)
    }

    @Test
    fun atTheLargestFontEveryControlOfTheEditFormCanBeReached() {
        val savings = account("Test savings", AccountType.SAVINGS)
        val id = add("UPI app X", savings)
        val vm = vm()
        compose.waitUntil(10_000) { vm.state.value.active.isNotEmpty() }
        vm.openEdit(id, savings)
        showForm(vm, fontScale = 2f)
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("methodName").fetchSemanticsNodes().isNotEmpty() }

        listOf("methodName", "methodType", "methodAccount_$savings", "methodDefault", "methodActive").forEach {
            compose.onNodeWithTag(it).performScrollTo().assertIsDisplayed()
        }
        listOf("Save payment method", "Cancel", "Delete payment method").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }
}

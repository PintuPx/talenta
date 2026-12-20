package com.homebudget.app.ui.accounts.card

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.compose.runtime.collectAsState
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.ui.accounts.AccountEditorHandoff
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.theme.AppTheme
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

/** Fields, errors, help icons and the Type field of the card setup screen (M050-09, M050-26). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class CardSetupScreenComposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var vm: CardSetupViewModel
    private var handedOver: String? = null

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

    private fun show() {
        vm = viewModels.track(CardSetupViewModel(
            repos.accounts(), UserMessages(), SavedStateHandle(mapOf("id" to 0L, "handoff" to "")),
            TestTodayProvider(LocalDate.of(2026, 11, 20)), DefaultCurrencyProvider, SharedSpaceProvider,
        ))
        compose.setContent {
            AppTheme {
                val state by vm.state.collectAsState()
                CardSetupContent(state, vm.actions { handedOver = it }, onBack = {})
            }
        }
        compose.waitUntil(10_000) { vm.form.value != null }
    }

    private fun savedCount() = runBlocking { repos.accounts().observeAccounts().first() }.size

    @Test
    fun theSectionsAndFieldsAreThere() {
        show()
        compose.onNodeWithText("Add credit card").assertIsDisplayed()
        listOf(
            "Card details", "Name", "Credit limit (optional)", "Type", "Opening balance", "Amount owed when you started",
            "Balance date", "Billing cycle", "Statement day", "Payment due after", "Payment preferences", "Include in total balance",
        ).forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("Save Credit Card").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Delete account").assertDoesNotExist()
    }

    @Test
    fun aMissingNameShowsItsErrorAndSavesNothing() {
        show()
        compose.onNodeWithTag("saveCard").performClick()
        compose.waitUntil(10_000) { vm.form.value?.nameError != null }
        compose.onNodeWithText("Enter a name").assertIsDisplayed()
        assertEquals(0, savedCount())
    }

    @Test
    fun aHalfFilledCycleShowsTheAgreedTextOnTheEmptyHalf() {
        show()
        compose.onNodeWithTag("cardName").performTextInput("Sample Card")
        compose.onNodeWithTag("statementDay").performClick()
        compose.onNodeWithText("1st of every month").performClick()
        compose.onNodeWithTag("saveCard").performClick()
        compose.waitUntil(10_000) { vm.form.value?.dueAfterError != null }
        compose.onNodeWithText(CARD_CYCLE_ERROR).assertIsDisplayed()
        assertEquals(0, savedCount())
    }

    @Test
    fun theHelpIconsOpenTheSheetAndChangeNothing() {
        show()
        compose.onNodeWithTag("cardName").performTextInput("Half done")
        compose.onNodeWithTag("statementDay").performClick()
        compose.onNodeWithText("1st of every month").performClick()
        val before = vm.form.value

        listOf("Balance date", "Statement day", "Payment due after").forEach { topic ->
            compose.onNodeWithContentDescription("Help: $topic").assertIsDisplayed().performClick()
            compose.onNodeWithTag("helpSheetTitle").assertIsDisplayed()
            compose.onNodeWithTag("helpSheetClose").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTagCount("helpSheetTitle") == 0 }
        }

        assertEquals(before, vm.form.value)
        assertEquals("Half done", vm.form.value?.name)
        assertEquals(1, vm.form.value?.statementDay)
        assertEquals(0, savedCount())
    }

    @Test
    fun pickingAnotherTypeHandsTheValuesToTheAccountDialog() {
        show()
        compose.onNodeWithTag("cardName").performTextInput("Sample Card")
        compose.onNodeWithTag("cardType").performClick()
        compose.onNodeWithText("Savings account").performClick()
        val handoff = AccountEditorHandoff.decode(handedOver)
        assertNotNull(handoff)
        assertEquals("Sample Card", handoff?.name)
        assertEquals("SAVINGS", handoff?.type)
        assertTrue(savedCount() == 0)
    }

    @Test
    fun withNoPaymentAccountTheFieldSaysSo() {
        show()
        compose.onNodeWithTag("paymentPreferences").performClick()
        compose.onNodeWithText("No eligible account").assertIsDisplayed()
        compose.onNodeWithText("Add a Cash, Savings, Current or Other account to choose one here.").assertIsDisplayed()
        compose.onNodeWithText("Save Credit Card").assertIsEnabled()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}

package com.homebudget.app.ui

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.CategorySheet
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.familymembers.ExpenseFamilyMembersScreen
import com.homebudget.app.ui.familymembers.ExpenseFamilyMembersViewModel
import com.homebudget.app.ui.reports.ReportsScreen
import com.homebudget.app.ui.reports.ReportsViewModel
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Shared setup: an in-memory database with the repositories, on a tall screen so dialogs show fully. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class RestoreComposeBase {
    protected val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    protected val clock: Clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    protected lateinit var db: AppDatabase
    protected lateinit var repos: TestRepositories
    protected val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Before
    fun baseSetUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun baseTearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    protected fun waitForText(text: String, substring: Boolean = false) =
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
}

/** The category sheet used by the budget editor keeps the open main group after the screen is recreated. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class BudgetsRestoreComposeTest : RestoreComposeBase() {
    @Test
    fun theCategorySheetStaysOnTheChosenMainGroup() {
        val food = Category(1, "Food", CategoryKind.EXPENSE, "misc", 0xFF336699)
        val groceries = Category(2, "Groceries", CategoryKind.EXPENSE, "misc", 0xFF336699, parentId = 1)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            AppTheme {
                CategorySheet(
                    categories = listOf(food, groceries),
                    selectedId = null,
                    onSelect = {},
                    onManage = null,
                    onDismiss = {},
                    title = "Budget for",
                )
            }
        }

        waitForText("Food ›")
        compose.onNodeWithText("Food ›", useUnmergedTree = true).performClick()
        waitForText("All Food")

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("All Food").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to main groups").assertIsDisplayed()
    }
}

/** The Make inactive question stays open after the screen is recreated. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class FamilyMembersRestoreComposeTest : RestoreComposeBase() {
    @Test
    fun theMakeInactiveQuestionForAMemberSurvivesRecreation() {
        runBlocking { repos.expenseFamily.addPerson("Fake Person A") }
        val vm = viewModels.track(ExpenseFamilyMembersViewModel(repos.expenseFamily, UserMessages(), repos.recurring(), androidx.lifecycle.SavedStateHandle()))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AppTheme { ExpenseFamilyMembersScreen(onBack = {}, viewModel = vm) } }

        waitForText("Make inactive")
        compose.onNodeWithText("Make inactive").performClick()
        compose.onNodeWithText("Make Fake Person A inactive?").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Make Fake Person A inactive?").assertIsDisplayed()
    }

    @Test
    fun theMakeInactiveQuestionForATagSurvivesRecreation() {
        runBlocking { repos.expenseFamily.addTag("Fake Tag") }
        val vm = viewModels.track(ExpenseFamilyMembersViewModel(repos.expenseFamily, UserMessages(), repos.recurring(), androidx.lifecycle.SavedStateHandle()))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AppTheme { ExpenseFamilyMembersScreen(onBack = {}, viewModel = vm) } }

        waitForText("Make inactive")
        compose.onNodeWithText("Make inactive").performClick()
        compose.onNodeWithText("Make Fake Tag inactive?").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Make Fake Tag inactive?").assertIsDisplayed()
    }
}

/** The Reports export choice stays open after the screen is recreated. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class ReportsRestoreComposeTest : RestoreComposeBase() {
    @Test
    fun theExportChoiceStaysOpen() {
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "r${System.nanoTime()}.preferences_pb") },
        )
        val noStorage = object : BackupStorage {
            override suspend fun write(target: String, bytes: ByteArray) {}
            override suspend fun read(source: String): ByteArray = ByteArray(0)
            override suspend fun delete(target: String) {}
        }
        val vm = viewModels.track(ReportsViewModel(
            repos.transactions(), repos.accounts(), repos.categories(), PurchaseRepository(db), repos.paymentMethods(), settings,
            noStorage, UserMessages(), repos.expenseFamily, SharedSpaceProvider, androidx.lifecycle.SavedStateHandle(),
        ))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AppTheme { ReportsScreen(onOpenBudgets = {}, vm = vm) } }

        // The export icon is disabled until the report range has loaded.
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("Export CSV") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Export CSV").performClick()
        compose.onNodeWithText("Export transactions (CSV)").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Export transactions (CSV)").assertIsDisplayed()
        compose.onNodeWithText("All transactions").assertIsDisplayed()
    }
}

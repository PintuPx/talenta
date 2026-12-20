package com.homebudget.app.ui.settings

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.FeatureFlags
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bugreport.BugReportStore
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.theme.AppTheme
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** A9.3 / A9.4: the regrouped Settings screen and the Backup and data page (M050-27). */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SettingsRegroupComposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var db: AppDatabase
    private lateinit var vm: SettingsViewModel
    private lateinit var settings: SettingsRepository

    private class NoStorage : BackupStorage {
        override suspend fun write(target: String, bytes: ByteArray) = Unit
        override suspend fun read(source: String): ByteArray = ByteArray(0)
        override suspend fun delete(target: String) = Unit
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val images = BillImageStore(context)
        val repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        vm = viewModels.track(SettingsViewModel(
            settings, repos.backup(NoStorage(), settings, images), repos.maintenance(images), UserMessages(),
            BugReportStore(File(tmp.root, "bug_reports"), clock),
            object : com.homebudget.app.ui.bugreport.CrashReportProvider {
                override fun pending(): String? = null
                override fun clear() {}
            },
            BackupJobState(), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined + kotlinx.coroutines.SupervisorJob()),
        ))
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
    }

    private val opened = mutableListOf<String>()

    private fun showSettings() {
        opened.clear()
        compose.setContent {
            AppTheme {
                SettingsScreen(
                    onManageCategories = { opened += "Categories" },
                    onOpenPrivacy = { opened += "Privacy" },
                    onOpenBugReports = { opened += "Report a bug" },
                    onOpenBudgets = { opened += "Budgets" },
                    onOpenRecurring = { opened += "Repeating transactions" },
                    onOpenHistory = { opened += "History" },
                    onManageExpenseMembers = { opened += "Expense members and tags" },
                    onOpenMonthClose = { opened += "Month close" },
                    onOpenBackupAndData = { opened += "Backup and data" },
                    onRequestPrivateMode = {},
                    vm = vm,
                )
            }
        }
        compose.waitUntilAtLeastOneExists(hasText("Currency"), 10_000)
    }

    @Test
    fun twoGroupsAndTheirSubGroupsAreShownAsHeadings() {
        showSettings()
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        listOf("Household and money", "App", "FINANCIAL SETUP", "FINANCIAL OPERATIONS AND DATA", "PREFERENCES AND SECURITY", "HELP AND INFORMATION")
            .forEach { compose.onNode(hasText(it).and(heading)).assertExists() }
    }

    @Test
    fun householdManagementIsHiddenWhileItHasNoRows() {
        showSettings()
        if (!FeatureFlags.FAMILY_SHARING) {
            compose.onNodeWithText("HOUSEHOLD MANAGEMENT").assertDoesNotExist()
            compose.onNodeWithText("Mode").assertDoesNotExist()
            compose.onNodeWithText("Review changes").assertDoesNotExist()
        }
    }

    @Test
    fun everyOldRowIsStillReachableByItsLabel() {
        showSettings()
        listOf(
            "Currency", "Theme", "Categories", "Private mode", "Ask for device lock", "Budgets", "Repeating transactions",
            "Month close", "History", "Backup and data", "Privacy", "Report a bug", "Help",
        ).forEach { compose.onNodeWithText(it).assertExists() }
        if (FeatureFlags.FAMILY_EXPENSES) compose.onNodeWithText("Expense members and tags").assertExists()
        // The three backup rows moved to their own page.
        compose.onNodeWithText("Export backup").assertDoesNotExist()
        compose.onNodeWithText("Restore from backup").assertDoesNotExist()
        compose.onNodeWithText("Clear all data").assertDoesNotExist()
    }

    @Test
    fun rowsOpenTheSameScreens() {
        showSettings()
        listOf("Categories", "Budgets", "Repeating transactions", "Month close", "History", "Backup and data", "Privacy", "Report a bug")
            .forEach { compose.onNodeWithText(it).performScrollTo().performClick() }
        assertEquals(
            listOf("Categories", "Budgets", "Repeating transactions", "Month close", "History", "Backup and data", "Privacy", "Report a bug"),
            opened,
        )
    }

    @Test
    fun theHelpRowOpensTheTopicList() {
        showSettings()
        compose.onNodeWithText("Understand features and settings").assertExists()
        compose.onNodeWithTag("helpSheetTitle").assertDoesNotExist()
        compose.onNodeWithText("Help").performScrollTo().performClick()
        compose.onNodeWithTag("helpSheetTitle").assertExists()
    }

    @Test
    fun helpFollowsTheMenuAndBackReturnsOneLevel() {
        showSettings()
        compose.onNodeWithText("Help").performScrollTo().performClick()
        compose.onNodeWithTag("helpGroup_home").assertDoesNotExist()
        compose.onNodeWithTag("helpGroup_accounts").performClick()
        compose.onNodeWithText("Accounts").assertExists()
        compose.onNodeWithTag("helpTopic_card.balance_date").performClick()
        compose.onNodeWithTag("helpSheetTitle").assertExists()
        compose.onNodeWithText("Balance date").assertExists()
        compose.onNodeWithTag("helpSheetBack").performClick()
        compose.onNodeWithTag("helpTopic_card.balance_date").assertExists()
        compose.onNodeWithTag("helpSheetBack").performClick()
        compose.onNodeWithTag("helpGroup_accounts").assertExists()
        compose.onNodeWithTag("helpSheetBack").assertDoesNotExist()
        compose.onNodeWithTag("helpSheetClose").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("helpSheetTitle").assertDoesNotExist()
    }

    @Test
    fun privateModeHasAnInfoIcon() {
        showSettings()
        compose.onNodeWithContentDescription("Help: Private mode").assertExists()
    }

    @Test
    fun theHelpPreferencesRowSitsInHelpAndInformationCollapsed() {
        showSettings()
        compose.onNodeWithTag("helpHeader").assertExists()
        compose.onNodeWithTag("helpCategory_FIELDS").assertDoesNotExist()
    }

    @Test
    fun backupAndDataPageHoldsTheThreeRowsAndTheClearDialogKeepsItsWarning() {
        compose.setContent { AppTheme { BackupAndDataScreen(onBack = {}, vm = vm) } }
        compose.waitUntilAtLeastOneExists(hasText("Export backup"), 10_000)
        compose.onNodeWithText("Restore from backup").assertExists()
        compose.onNodeWithText("Clear all data").performScrollTo().performClick()
        compose.onNodeWithText("Clear all data?").assertExists()
        compose.onNodeWithText("I understand this cannot be undone").assertExists()
    }

    @Test
    fun exportDialogShowsTheEstimateOnlyWhenOneIsAvailable() {
        runBlocking { settings.setAskForDeviceLock(false) }
        compose.setContent { AppTheme { BackupAndDataScreen(onBack = {}, vm = vm) } }
        compose.waitUntilAtLeastOneExists(hasText("Export backup"), 10_000)
        compose.onNodeWithText("Export backup").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Choose location"), 10_000)
        compose.waitUntilAtLeastOneExists(hasText("Estimated backup size:", substring = true), 10_000)
        compose.onNode(hasText("The actual file size may differ.", substring = true)).assertExists()
    }
}

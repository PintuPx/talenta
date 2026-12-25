package com.homebudget.app.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertTextEquals
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import com.homebudget.app.ui.common.DeviceAuthResult
import com.homebudget.app.ui.common.DeviceAuthenticator
import com.homebudget.app.ui.common.LocalDeviceAuthenticator
import com.homebudget.app.ui.common.LocalOwnPickerMarker
import com.homebudget.app.ui.common.OwnPickerMarker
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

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

    private class MemoryStorage : BackupStorage {
        val files = ConcurrentHashMap<String, ByteArray>()
        override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
        override suspend fun read(source: String): ByteArray = files[source] ?: ByteArray(0)
        override suspend fun delete(target: String) { files.remove(target) }
    }

    private val storage = MemoryStorage()
    private val jobState = BackupJobState()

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
            settings, repos.backup(storage, settings, images), repos.maintenance(images), UserMessages(),
            BugReportStore(File(tmp.root, "bug_reports"), clock),
            object : com.homebudget.app.ui.bugreport.CrashReportProvider {
                override fun pending(): String? = null
                override fun clear() {}
            },
            jobState, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined + kotlinx.coroutines.SupervisorJob()),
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
                    onOpenAccounts = { opened += "Accounts" },
                    onManageCategories = { opened += "Categories" },
                    onOpenPrivacy = { opened += "Privacy" },
                    onOpenBugReports = { opened += "Report a bug" },
                    onOpenBudgets = { opened += "Budgets" },
                    onOpenRecurring = { opened += "Repeating transactions" },
                    onOpenHistory = { opened += "History" },
                    onManageExpenseMembers = { opened += "Expense members and tags" },
                    onOpenMonthClose = { opened += "Month close" },
                    onOpenBackupAndData = { opened += "Backup and data" },
                    onOpenTrackStock = { opened += "Household stock" },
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
            "Accounts", "Currency", "Theme", "Categories", "Household stock", "Private mode", "Ask for device lock", "Budgets", "Repeating transactions",
            "Month close", "History", "Backup and data", "Privacy", "Report a bug", "Help",
        ).forEach { compose.onNodeWithText(it).assertExists() }
        if (FeatureFlags.FAMILY_EXPENSES) compose.onNodeWithText("Expense members and tags").assertExists()
        // The three backup rows moved to their own page.
        compose.onNodeWithText("Export backup").assertDoesNotExist()
        compose.onNodeWithText("Restore from backup").assertDoesNotExist()
        compose.onNodeWithText("Clear all data").assertDoesNotExist()
    }

    @Test
    fun accountsIsTheFirstRowOfFinancialSetup() {
        showSettings()
        compose.onNodeWithText("Balances, cards and payments").assertExists()
        fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y
        assertTrue(top("FINANCIAL SETUP") < top("Accounts"))
        assertTrue(top("Accounts") < top("Currency"))
    }

    @Test
    fun rowsOpenTheSameScreens() {
        showSettings()
        listOf("Accounts", "Categories", "Budgets", "Repeating transactions", "Month close", "History", "Backup and data", "Privacy", "Report a bug")
            .forEach { compose.onNodeWithText(it).performScrollTo().performClick() }
        assertEquals(
            listOf("Accounts", "Categories", "Budgets", "Repeating transactions", "Month close", "History", "Backup and data", "Privacy", "Report a bug"),
            opened,
        )
    }

    @Test
    fun householdStockIsInFinancialSetupAndOpensItsSettingsOnce() {
        showSettings()
        val row = compose.onNodeWithText("Household stock").performScrollTo()
        compose.onNodeWithText("Track stock settings").assertExists()
        val top = row.getUnclippedBoundsInRoot().top
        assertTrue(compose.onNodeWithText("FINANCIAL SETUP").getUnclippedBoundsInRoot().top < top)
        assertTrue(top < compose.onNodeWithText("FINANCIAL OPERATIONS AND DATA").getUnclippedBoundsInRoot().top)
        row.performClick()
        assertEquals(listOf("Household stock"), opened)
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
        compose.onNodeWithTag("helpGroup_accounts").assertDoesNotExist()
        listOf("settings", "settings.financial_setup", "accounts").forEach {
            compose.onNodeWithTag("helpGroup_$it").performScrollTo().performClick()
        }
        compose.onNodeWithTag("helpSheetTitle").assertTextEquals("Accounts")
        compose.onNodeWithTag("helpTopic_card.balance_date").performScrollTo().performClick()
        compose.onNodeWithTag("helpSheetTitle").assertExists()
        compose.onNodeWithText("Balance date").assertExists()
        compose.onNodeWithTag("helpSheetBack").performClick()
        compose.onNodeWithTag("helpTopic_card.balance_date").assertExists()
        compose.onNodeWithTag("helpSheetBack").performClick()
        compose.onNodeWithTag("helpGroup_accounts").assertExists()
        repeat(2) { compose.onNodeWithTag("helpSheetBack").performClick() }
        compose.onNodeWithTag("helpGroup_settings").assertExists()
        compose.onNodeWithTag("helpSheetBack").assertDoesNotExist()
        compose.onNodeWithTag("helpSheetClose").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("helpSheetTitle").assertDoesNotExist()
    }

    @Test
    fun householdHelpListsTheShoppingAndStockTopics() {
        showSettings()
        compose.onNodeWithText("Help").performScrollTo().performClick()
        compose.onNodeWithTag("helpGroup_household").performScrollTo().performClick()
        listOf(
            "shopping.priority",
            "shopping.buy_by",
            "stock.recorded_and_estimated",
            "stock.check_quantity",
            "stock.forecast_limits",
            "stock.not_in_stock",
        ).forEach { compose.onNodeWithTag("helpTopic_$it").assertExists() }
        compose.onNodeWithTag("helpTopic_stock.not_in_stock").performScrollTo().performClick()
        compose.onNodeWithText("Not in stock").assertExists()
        compose.onNodeWithText("This bill line isn't linked to a stock item", substring = true).assertExists()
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

    private val asked = mutableListOf<String>()

    /** Request codes of the file pickers the page opened; no result comes back unless a test sends one. */
    private val launched = mutableListOf<Int>()

    private val pickers = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            launched += requestCode
        }
    }

    private val marker = OwnPickerMarker(clock)

    /** A screen lifecycle the test moves itself. */
    private class ScreenOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val screen = ScreenOwner()

    /** An activity that reports it is being recreated, as during a rotation. */
    class RecreatingActivity : ComponentActivity() {
        override fun isChangingConfigurations(): Boolean = true
    }

    private var lockResult: DeviceAuthResult = DeviceAuthResult.Success

    private fun moveScreenTo(state: Lifecycle.State) {
        compose.runOnUiThread { screen.registry.currentState = state }
        compose.waitForIdle()
    }

    /** [content] with a recording lock check, recording file pickers and a screen lifecycle the test controls. */
    private fun show(result: DeviceAuthResult, activity: Activity? = null, content: @androidx.compose.runtime.Composable () -> Unit) {
        lockResult = result
        val authenticator = DeviceAuthenticator { title, onResult -> asked += title; onResult(lockResult) }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = pickers
        }
        compose.runOnUiThread { screen.registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides (activity ?: LocalContext.current),
                LocalDeviceAuthenticator provides authenticator,
                LocalActivityResultRegistryOwner provides owner,
                LocalLifecycleOwner provides screen,
                LocalOwnPickerMarker provides marker,
            ) {
                AppTheme { content() }
            }
        }
    }

    private fun showBackupPage(result: DeviceAuthResult, activity: Activity? = null) {
        show(result, activity) { BackupAndDataScreen(onBack = {}, vm = vm) }
        compose.waitUntilAtLeastOneExists(hasText("Export backup"), 10_000)
    }

    private fun accountCount() = runBlocking { db.accountDao().getAll().size }

    private fun addExtraAccount() = runBlocking<Unit> {
        val account = db.accountDao().getAll().first()
        db.accountDao().insert(account.copy(id = 0, name = "Added later", uid = "added-later"))
    }

    /** Saves a backup, adds one account after it, then shows the page with the restore confirmation open. */
    private fun showRestoreConfirmation(result: DeviceAuthResult): Int {
        vm.onDeviceConfirmed()
        vm.export("file:one")
        compose.waitUntil(10_000) { storage.files.containsKey("file:one") && !vm.busy.value }
        addExtraAccount()
        showBackupPage(result)
        vm.inspectBackup("file:one")
        compose.waitUntil(10_000) { vm.pendingRestore.value != null && !vm.busy.value }
        compose.waitUntilAtLeastOneExists(hasText("Restore this backup?"), 10_000)
        return accountCount()
    }

    /** Opens the Clear dialog, ticks its box, then drops the confirmation so that none is held. */
    private fun showClearDialogWithoutConfirmation(): Int {
        addExtraAccount()
        showBackupPage(DeviceAuthResult.Success)
        compose.onNodeWithText("Clear all data").performScrollTo().performClick()
        compose.onNodeWithText("I understand this cannot be undone").performClick()
        compose.runOnUiThread { vm.clearDeviceConfirmation() }
        asked.clear()
        return accountCount()
    }

    @Test
    fun restoreAndClearAllDataStartWithTheLockCheck() {
        showBackupPage(DeviceAuthResult.Cancelled)

        compose.onNodeWithText("Clear all data").performScrollTo().performClick()
        compose.onNodeWithText("Clear all data?").assertDoesNotExist()
        compose.onNodeWithText("Restore from backup").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf("Clear all data", "Restore from backup"), asked)
        assertEquals(0, launched.size)
    }

    @Test
    fun theRestorePickerOpensOnceAfterTheLockCheckPasses() {
        showBackupPage(DeviceAuthResult.Success)

        compose.onNodeWithText("Restore from backup").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf("Restore from backup"), asked)
        assertEquals(1, launched.size)
        assertTrue(vm.hasDeviceConfirmation())
    }

    @Test
    fun leavingTheRestorePickerWithoutAFileDropsTheConfirmation() {
        showBackupPage(DeviceAuthResult.Success)
        compose.onNodeWithText("Restore from backup").performScrollTo().performClick()
        compose.waitForIdle()

        compose.runOnUiThread { pickers.dispatchResult(launched.single(), Activity.RESULT_CANCELED, null) }
        compose.waitForIdle()

        assertFalse(vm.hasDeviceConfirmation())
    }

    @Test
    fun clearAllDataNamesTheRecordsItDeletes() {
        showBackupPage(DeviceAuthResult.Success)
        compose.onNodeWithText("Delete all your records on this phone").assertExists()

        compose.onNodeWithText("Clear all data").performScrollTo().performClick()

        compose.onNodeWithText(
            "This permanently deletes all your records on this device: transactions, accounts, categories, budgets, " +
                "repeating transactions, bills and bill photos, payment methods, purposes, stock, the shopping list, vouchers, " +
                "reward points, expense members and tags, History and saved bug reports. Default categories and a Cash account will be recreated.",
            substring = true,
        ).assertExists()
    }

    @Test
    fun dismissingTheClearDialogDropsTheConfirmation() {
        showBackupPage(DeviceAuthResult.Success)
        compose.onNodeWithText("Clear all data").performScrollTo().performClick()
        compose.onNodeWithText("Clear all data?").assertExists()
        assertTrue(vm.hasDeviceConfirmation())

        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Clear all data?").assertDoesNotExist()
        assertFalse(vm.hasDeviceConfirmation())
    }

    @Test
    fun stoppingTheBackupPageDropsTheConfirmation() {
        showBackupPage(DeviceAuthResult.Success)
        vm.onDeviceConfirmed()

        moveScreenTo(Lifecycle.State.CREATED)

        assertFalse(vm.hasDeviceConfirmation())
    }

    @Test
    fun stoppingTheSettingsScreenDropsTheConfirmation() {
        show(DeviceAuthResult.Success) {
            SettingsScreen(
                onManageCategories = {}, onOpenPrivacy = {}, onOpenBugReports = {}, onOpenBudgets = {},
                onOpenRecurring = {}, onOpenHistory = {}, onManageExpenseMembers = {}, onOpenMonthClose = {},
                onOpenBackupAndData = {}, onRequestPrivateMode = {}, vm = vm,
            )
        }
        compose.waitUntilAtLeastOneExists(hasText("Currency"), 10_000)
        vm.onDeviceConfirmed()

        moveScreenTo(Lifecycle.State.CREATED)

        assertFalse(vm.hasDeviceConfirmation())
    }

    @Test
    fun aStopForARotationKeepsTheConfirmation() {
        val activity = Robolectric.buildActivity(RecreatingActivity::class.java).create().get()
        showBackupPage(DeviceAuthResult.Success, activity)
        vm.onDeviceConfirmed()

        moveScreenTo(Lifecycle.State.CREATED)

        assertTrue(vm.hasDeviceConfirmation())
    }

    @Test
    fun aStopBehindTheRestorePickerKeepsTheConfirmation() {
        showBackupPage(DeviceAuthResult.Success)
        compose.onNodeWithText("Restore from backup").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(marker.isActive())

        moveScreenTo(Lifecycle.State.CREATED)

        assertTrue(vm.hasDeviceConfirmation())
    }

    @Test
    fun anExportIsStillWrittenAfterTheScreenStoppedBehindItsPicker() {
        showBackupPage(DeviceAuthResult.Success)
        compose.onNodeWithText("Export backup").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Choose location"), 10_000)
        compose.onNodeWithText("Choose location").performClick()
        compose.waitForIdle()

        moveScreenTo(Lifecycle.State.CREATED)
        moveScreenTo(Lifecycle.State.RESUMED)
        compose.runOnUiThread {
            pickers.dispatchResult(launched.single(), Activity.RESULT_OK, Intent().setData(Uri.parse("file:two")))
        }

        compose.waitUntil(10_000) { storage.files.containsKey("file:two") && !vm.busy.value }
    }

    @Test
    fun replaceAndRestoreWithoutAConfirmationAsksForTheLockAgain() {
        val before = showRestoreConfirmation(DeviceAuthResult.Success)
        assertFalse(vm.hasDeviceConfirmation())

        compose.onNodeWithText("Replace and restore").performClick()
        compose.waitUntil(10_000) { vm.pendingRestore.value == null && !vm.busy.value }

        assertEquals(listOf("Restore from backup"), asked)
        assertEquals(before - 1, accountCount())
    }

    @Test
    fun cancellingThatLockCheckKeepsTheRestoreDialogOpenAndTheData() {
        val before = showRestoreConfirmation(DeviceAuthResult.Cancelled)

        compose.onNodeWithText("Replace and restore").performClick()
        compose.waitForIdle()

        assertEquals(listOf("Restore from backup"), asked)
        compose.onNodeWithText("Restore this backup?").assertExists()
        assertNotNull(vm.pendingRestore.value)
        assertFalse(vm.busy.value)
        assertEquals(before, accountCount())
    }

    @Test
    fun replaceAndRestoreWhileAJobRunsAsksNothing() {
        val before = showRestoreConfirmation(DeviceAuthResult.Success)
        jobState.tryStart()

        compose.onNodeWithText("Replace and restore").performClick()
        compose.waitForIdle()

        assertEquals(emptyList<String>(), asked)
        assertNotNull(vm.pendingRestore.value)
        assertEquals(before, accountCount())
    }

    @Test
    fun deleteEverythingWithoutAConfirmationAsksForTheLockAndThenDeletes() {
        val before = showClearDialogWithoutConfirmation()

        compose.onNodeWithText("Delete everything").performClick()
        compose.waitUntil(10_000) { accountCount() < before && !vm.busy.value }

        assertEquals(listOf("Clear all data"), asked)
        assertTrue(runBlocking { db.accountDao().getAll().none { it.uid == "added-later" } })
    }

    @Test
    fun cancellingThatLockCheckKeepsTheClearDialogOpenAndTheData() {
        val before = showClearDialogWithoutConfirmation()
        lockResult = DeviceAuthResult.Cancelled

        compose.onNodeWithText("Delete everything").performClick()
        compose.waitForIdle()

        assertEquals(listOf("Clear all data"), asked)
        compose.onNodeWithText("Clear all data?").assertExists()
        assertFalse(vm.busy.value)
        assertEquals(before, accountCount())
    }

    @Test
    fun deleteEverythingWhileAJobRunsAsksNothing() {
        val before = showClearDialogWithoutConfirmation()
        jobState.tryStart()

        compose.onNodeWithText("Delete everything").performClick()
        compose.waitForIdle()

        assertEquals(emptyList<String>(), asked)
        assertEquals(before, accountCount())
    }

    @Test
    fun backupAndDataPageHoldsTheThreeRowsAndTheClearDialogKeepsItsWarning() {
        showBackupPage(DeviceAuthResult.Success)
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

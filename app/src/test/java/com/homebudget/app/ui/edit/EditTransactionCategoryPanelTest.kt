package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Usage and search text for the category panel in [EditTransactionViewModel]. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionCategoryPanelTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var categoryId = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            categoryId = repos.categories().save(
                Category(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699),
            )
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun newHandle() = SavedStateHandle(
        mapOf("id" to 0L, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to 0L, "repeat" to false),
    )

    private fun open(handle: SavedStateHandle = newHandle()): EditTransactionViewModel {
        val vm = viewModels.track(EditTransactionViewModel(
            handle, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, UserMessages(), repos.monthLocks, repos.expenseFamily, repos.bills(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allAccounts.isNotEmpty() && s.allCategories.isNotEmpty()) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        return vm
    }

    @Test
    fun usageIsEmptyUntilACategoryIsUsedThenListsIt() {
        val vm = open()
        assertTrue(vm.state.value.categoryUsage.isEmpty())

        vm.setCategory(categoryId)
        vm.setAmount("5")
        runBlocking {
            vm.save()
            withTimeout(10_000) { vm.done.first() }
        }

        val deadline = System.currentTimeMillis() + 10_000
        while (vm.state.value.categoryUsage.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(1, vm.state.value.categoryUsage.getValue(categoryId).uses)
    }

    @Test
    fun queryIsKeptInTheSavedStateAndCappedAndClearedOnSelect() {
        val handle = newHandle()
        val vm = open(handle)

        vm.setCategoryQuery("x".repeat(80))
        assertEquals(60, vm.state.value.categoryQuery.length)
        assertEquals("x".repeat(60), handle.get<String>("categoryQuery"))

        vm.setCategory(categoryId)
        assertEquals("", vm.state.value.categoryQuery)
        assertEquals("", handle.get<String>("categoryQuery"))
    }

    @Test
    fun queryIsRestoredFromTheSavedState() {
        val handle = newHandle().also { it["categoryQuery"] = "gro" }
        assertEquals("gro", open(handle).state.value.categoryQuery)
    }

    @Test
    fun incomeTypeOffersNoExpenseCategories() {
        val vm = open()
        vm.setType(TransactionType.INCOME)
        assertTrue(vm.state.value.selectableCategories.none { it.kind == CategoryKind.EXPENSE })
    }

    @Test
    fun changingTheTypeDropsASubcategoryOfTheOtherKindAndKeepsOneOfTheSameKind() {
        val sub = runBlocking {
            repos.categories().save(
                Category(name = "Snacks", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699, parentId = categoryId),
            )
        }
        val vm = open()
        vm.setCategory(sub)
        assertEquals(sub, vm.state.value.categoryId)

        // Staying an expense keeps it; an income cannot use an expense subcategory.
        vm.setType(TransactionType.EXPENSE)
        assertEquals(sub, vm.state.value.categoryId)
        vm.setType(TransactionType.INCOME)
        assertEquals(null, vm.state.value.categoryId)
    }
}

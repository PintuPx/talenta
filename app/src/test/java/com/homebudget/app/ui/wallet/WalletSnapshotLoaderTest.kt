package com.homebudget.app.ui.wallet

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.BudgetRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.RoomMonthLockRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** The launcher icon and widget snapshot always reflects shared data, whichever space is open. */
@RunWith(AndroidJUnit4::class)
class WalletSnapshotLoaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeSpace(initial: Space) : SpaceProvider {
        val state = MutableStateFlow(initial)
        override val current: StateFlow<Space> = state
    }

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val space = FakeSpace(Space.SHARED)
    private val nov = YearMonth.of(2026, 11)

    private lateinit var db: AppDatabase
    private lateinit var accounts: AccountRepository
    private lateinit var categories: CategoryRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var budgets: BudgetRepository
    private lateinit var settings: SettingsRepository
    private lateinit var loader: WalletSnapshotLoader

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        accounts = AccountRepository(db, clock, writer, space)
        categories = CategoryRepository(db, clock, writer)
        transactions = TransactionRepository(db, clock, writer, family, space)
        budgets = BudgetRepository(db, writer, space)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        loader = WalletSnapshotLoader(transactions, budgets, settings, clock)
    }

    @After
    fun tearDown() {
        db.close()
        dsScope.cancel()
    }

    private suspend fun groceries() = categories.observeCategories().first().first { it.name == "Groceries" }.id

    private suspend fun expense(account: Long, amount: Long) = transactions.save(
        Transaction(
            type = TransactionType.EXPENSE, amount = amount, accountId = account, categoryId = groceries(),
            occurredAt = LocalDateTime.parse("2026-11-10T09:00"),
        ),
    )

    /** Shared: expenses 1_000 + 2_500, budget 50_000. Private: expense 7_000, budget 9_000. */
    private suspend fun seed() {
        space.state.value = Space.SHARED
        val shared = accounts.save(Account(name = "Shared wallet", type = AccountType.CASH))
        expense(shared, 1_000)
        expense(shared, 2_500)
        budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 50_000))

        space.state.value = Space.PRIVATE
        val own = accounts.save(Account(name = "Own wallet", type = AccountType.CASH))
        expense(own, 7_000)
        budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 9_000))
    }

    @Test
    fun `snapshot uses shared spending and budget when the shared space is open`() = runTest {
        seed()
        space.state.value = Space.SHARED
        val snapshot = loader.load()
        assertEquals(3_500L, snapshot.spent)
        assertEquals(50_000L, snapshot.budget?.limit)
    }

    @Test
    fun `snapshot uses shared spending and budget when the private space is open`() = runTest {
        seed()
        space.state.value = Space.PRIVATE
        val snapshot = loader.load()
        assertEquals(3_500L, snapshot.spent)
        assertEquals(50_000L, snapshot.budget?.limit)
    }

    @Test
    fun `shared range and shared month queries exclude private rows while the private space is open`() = runTest {
        seed()
        space.state.value = Space.PRIVATE

        // Sanity: the space-aware queries do show the private rows here.
        assertEquals(listOf(7_000L), transactions.observeRange(DateRange.month(nov)).first().map { it.amount })
        assertEquals(listOf(9_000L), budgets.observeForMonth(nov).first().map { it.limit })

        assertEquals(
            listOf(1_000L, 2_500L),
            transactions.observeSharedRange(DateRange.month(nov)).first().map { it.amount }.sorted(),
        )
        assertEquals(listOf(50_000L), budgets.observeSharedForMonth(nov).first().map { it.limit })
    }
}

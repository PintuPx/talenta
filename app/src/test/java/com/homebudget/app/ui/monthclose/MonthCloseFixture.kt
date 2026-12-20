package com.homebudget.app.ui.monthclose

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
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
import com.homebudget.app.data.TestTodayProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** In-memory wiring for the month-close tests, with made-up data. The clock makes October 2026 the month to close. */
class MonthCloseFixture(dir: File) {
    private val viewModels = TestViewModels()
    val clock: Clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    val october: YearMonth = YearMonth.of(2026, 10)
    val messages = UserMessages()

    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var role = FamilyRole.ADMIN
    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity("me", "You", role, AppMode.SHARED)
    }
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .addCallback(SeedDefaultsCallback())
        .allowMainThreadQueries()
        .build()
    /** The space the repositories act in; tests switch it to add private entries. */
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    /** Today for the ViewModel: 20 Nov 2026, so October 2026 is the month to close. */
    val today = TestTodayProvider(LocalDate.of(2026, 11, 20))
    private val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
    val monthLocks = RoomMonthLockRepository(db, clock, writer)
    val transactions = TransactionRepository(db, clock, writer, RoomExpenseFamilyRepository(db, clock, writer), space)
    val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(dir, "m.preferences_pb") })

    fun viewModel() = viewModels.track(MonthCloseViewModel(monthLocks, settings, transactions, clock, messages, today))

    /** Acts as [newRole] from now on (the writer reads it on every write). */
    fun actAs(newRole: FamilyRole) {
        role = newRole
    }

    /** Two expenses (1_234 and 500) and one income (50_000) in October 2026. */
    suspend fun seedOctober() {
        val accountId = AccountRepository(db, clock, writer, space)
            .save(Account(name = "Fake wallet", type = AccountType.CASH, openingBalance = 100_000))
        val categories = db.categoryDao().getAll()
        fun entry(type: TransactionType, kind: CategoryKind, amount: Long, day: Int) = Transaction(
            type = type,
            amount = amount,
            accountId = accountId,
            categoryId = categories.first { it.kind == kind }.id,
            occurredAt = LocalDateTime.of(2026, 10, day, 9, 0),
        )
        transactions.save(entry(TransactionType.EXPENSE, CategoryKind.EXPENSE, 1_234, 10))
        transactions.save(entry(TransactionType.EXPENSE, CategoryKind.EXPENSE, 500, 11))
        transactions.save(entry(TransactionType.INCOME, CategoryKind.INCOME, 50_000, 12))
    }

    /** [count] private expenses (made-up, 100 each) in October 2026; the shared space is selected again afterwards. */
    suspend fun seedPrivateOctober(count: Int) {
        spaceState.value = Space.PRIVATE
        try {
            val accountId = AccountRepository(db, clock, writer, space)
                .save(Account(name = "Fake private wallet", type = AccountType.CASH, openingBalance = 10_000))
            val category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE }
            repeat(count) { i ->
                transactions.save(
                    Transaction(
                        type = TransactionType.EXPENSE,
                        amount = 100,
                        accountId = accountId,
                        categoryId = category.id,
                        occurredAt = LocalDateTime.of(2026, 10, 1 + i, 9, 0),
                    ),
                )
            }
        } finally {
            spaceState.value = Space.SHARED
        }
    }

    /** Switches the selected space (Private mode on or off). */
    fun selectSpace(newSpace: Space) {
        spaceState.value = newSpace
    }

    fun close() {
        viewModels.clear()
        // DataStore applies writes in order: this returns after the ViewModel's own settings write is on disk.
        runBlocking { settings.setMonthCloseReminderUntil(0) }
        db.close()
        dsScope.cancel()
    }
}

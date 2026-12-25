package com.homebudget.app.data

import com.homebudget.app.data.backup.BackupRepository
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.BudgetRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.repository.PurposeRepository
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.RoomMonthLockRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.family.FamilyRole
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Clock
import java.time.LocalDate
import com.homebudget.app.data.repository.PurchaseStockSteps
import com.homebudget.app.data.repository.RoomShoppingRepository
import com.homebudget.app.data.repository.RoomStockRepository

/**
 * Wires the repositories the way the app does for Robolectric tests: Individual mode, Admin role,
 * shared space and no closed months (unless a test closes one through [monthLocks]).
 */
class TestRepositories(
    val db: AppDatabase,
    val clock: Clock,
    /** Given: the transaction and bill repositories also do the stock and shopping list work. */
    private val stockSettings: SettingsRepository? = null,
) {
    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    }
    val writer = VersionedWriter(db, clock, identity, SharedSpaceProvider, SnapshotJsonCodec(db))
    val expenseFamily = RoomExpenseFamilyRepository(db, clock, writer)
    val monthLocks = RoomMonthLockRepository(db, clock, writer)

    val defaultAccounts = com.homebudget.app.data.settings.InMemoryDefaultAccountStore()

    fun accounts(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        AccountRepository(db, clock, writer, space, defaultAccounts)
    fun categories(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        CategoryRepository(db, clock, writer, space)
    fun transactions(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        TransactionRepository(db, clock, writer, expenseFamily, space, stockSteps(space))

    fun stock(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        RoomStockRepository(
            db, clock, writer, space, TestTodayProvider(LocalDate.now(clock)), checkNotNull(stockSettings),
        )
    fun shopping(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        RoomShoppingRepository(db, clock, writer, space)
    fun stockSteps(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        stockSettings?.let { PurchaseStockSteps(db, stock(space), shopping(space), it) }

    /** Repeating transactions over the same database, space and month locks (0.5.0 Batch A, A0.6). */
    fun recurring(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        RecurringRepository(db, transactions(space), clock, writer, space, monthLocks)

    fun paymentMethods(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        PaymentMethodRepository(db, clock, writer, space)
    fun purposes(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        PurposeRepository(db, clock, writer, space)

    fun budgets(space: com.homebudget.app.data.settings.SpaceProvider = SharedSpaceProvider) =
        BudgetRepository(db, writer, space)
    /** Bill repository over the same database; no text recognition (it finds nothing). */
    fun bills(images: BillImageStore = BillImageStore(androidx.test.core.app.ApplicationProvider.getApplicationContext())) =
        com.homebudget.app.data.bill.BillRepository(
            db, clock, images,
            object : com.homebudget.app.domain.bill.BillTextRecognizer {
                override suspend fun recognize(image: java.io.File): List<com.homebudget.app.domain.bill.OcrLine> = emptyList()
            },
            writer, expenseFamily, stockSteps = stockSteps(),
        )

    /** [io]: pass the test's dispatcher to check that the work runs there (rows 234, 240). */
    fun maintenance(images: BillImageStore, io: CoroutineDispatcher = Dispatchers.IO) =
        DataMaintenanceRepository(db, clock, images, writer, io)
    fun backup(
        storage: com.homebudget.app.domain.backup.BackupStorage,
        settings: SettingsRepository,
        images: BillImageStore,
        io: CoroutineDispatcher = Dispatchers.IO,
    ) = BackupRepository(db, storage, settings, clock, images, writer, io)
}

/**
 * A [TodayProvider] for tests (0.5.0 Batch A, A0.6): starts at [start]; [set] moves to another date (e.g. across
 * midnight or the 1st of a month), and [tick] records that it was asked to re-read the clock.
 */
class TestTodayProvider(start: LocalDate) : TodayProvider {
    private val date = MutableStateFlow(start)
    override val today: StateFlow<LocalDate> = date.asStateFlow()

    /** How many times [tick] was called. */
    var ticks = 0
        private set

    fun set(newToday: LocalDate) {
        date.value = newToday
    }

    override fun tick() {
        ticks++
    }
}

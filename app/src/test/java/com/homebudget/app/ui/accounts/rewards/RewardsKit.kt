package com.homebudget.app.ui.accounts.rewards

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.RoomAdminReviewRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.RoomMonthLockRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Set-up of the card screen tests (made-up data only): an in-memory database written by a shared family's Admin
 * ([asAdmin]) or member ([asMember]), a fixed today of 20 Nov 2026. Call [close] in `@After`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RewardsKit {
    val date: LocalDate = LocalDate.of(2026, 11, 20)
    val clock: Clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries().build()

    private var identity = WriteIdentity("admin-1", "Fake Admin", FamilyRole.ADMIN, AppMode.SHARED)
    private val writer = VersionedWriter(
        db, clock,
        object : IdentityProvider {
            override suspend fun current() = identity
        },
        SharedSpaceProvider, SnapshotJsonCodec(db),
    )
    private val family = RoomExpenseFamilyRepository(db, clock, writer)
    val defaults = InMemoryDefaultAccountStore()
    val accounts = AccountRepository(db, clock, writer, SharedSpaceProvider, defaults)
    val categories = CategoryRepository(db, clock, writer, SharedSpaceProvider)
    val transactions = TransactionRepository(db, clock, writer, family, SharedSpaceProvider)
    val monthLocks = RoomMonthLockRepository(db, clock, writer)
    val recurring = RecurringRepository(db, transactions, clock, writer, SharedSpaceProvider, monthLocks)
    val bills = BillRepository(
        db, clock, BillImageStore(ApplicationProvider.getApplicationContext()),
        object : BillTextRecognizer {
            override suspend fun recognize(image: File): List<OcrLine> = emptyList()
        },
        writer, family,
    )
    val review = RoomAdminReviewRepository(db, clock, writer, bills)
    val messages = UserMessages()
    val today = TestTodayProvider(date)
    val viewModels = TestViewModels()

    /** Texts shown as snackbar messages, in order. */
    val shown = CopyOnWriteArrayList<String>()
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    init {
        Dispatchers.setMain(Dispatchers.Unconfined)
        scope.launch { messages.messages.collect { shown += it.text } }
    }

    fun close() {
        viewModels.clear()
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    fun asAdmin() {
        identity = WriteIdentity("admin-1", "Fake Admin", FamilyRole.ADMIN, AppMode.SHARED)
    }

    fun asMember() {
        identity = WriteIdentity("member-1", "Fake Member", FamilyRole.REVIEWER, AppMode.SHARED)
    }

    fun account(
        name: String,
        type: AccountType = AccountType.SAVINGS,
        opening: Long = 0,
        expiresOn: LocalDate? = null,
    ): Long = runBlocking {
        accounts.save(Account(name = name, type = type, openingBalance = opening, expiresOn = expiresOn))
    }

    fun incomeCategory(name: String = "Fake pay"): Long = runBlocking {
        categories.save(Category(name = name, kind = CategoryKind.INCOME, iconKey = "home", colorArgb = 0xFF336699))
    }

    fun allAccounts() = runBlocking { accounts.observeAccounts().first() }

    fun stored(id: Long) = allAccounts().single { it.id == id }

    fun allTransactions() = runBlocking { transactions.observeAll().first() }

    fun balance(id: Long): Long = runBlocking { accounts.observeBalances().first().getValue(id) }

    fun rules(): List<RuleFacts> = runBlocking { recurring.observeCalendar(Space.SHARED, date, date, date).first() }

    fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }
}

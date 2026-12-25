package com.homebudget.app.ui.accounts.rewards

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.RewardProgramRepository
import com.homebudget.app.data.repository.RoomAdminReviewRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.RoomMonthLockRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.VoucherRepository
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertTrue
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/** The text shown when a change waits for the Admin. */
internal const val APPROVAL_TEXT = "Sent to the Family Admin for approval."

/** Repositories over an in-memory database with a switchable space and role; no accounts at start. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RewardTestHarness {
    val now: LocalDate = LocalDate.of(2026, 11, 20)
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    val today = TestTodayProvider(now)
    val spaceState = MutableStateFlow(Space.SHARED)
    val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private var identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)

    init {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    private val db: AppDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        AppDatabase::class.java,
    )
        .addCallback(SeedDefaultsCallback())
        .allowMainThreadQueries()
        .build()
    private val writer = VersionedWriter(
        db, clock,
        object : IdentityProvider {
            override suspend fun current() = identity
        },
        space, SnapshotJsonCodec(db),
    )
    val accounts = AccountRepository(db, clock, writer, space, InMemoryDefaultAccountStore())
    val transactions = TransactionRepository(db, clock, writer, RoomExpenseFamilyRepository(db, clock, writer), space)
    val recurring = RecurringRepository(db, transactions, clock, writer, space, RoomMonthLockRepository(db, clock, writer))
    val vouchers = VoucherRepository(db, clock, writer, space)
    val programs = RewardProgramRepository(db, clock, writer, space)
    val review = RoomAdminReviewRepository(db, clock, writer, TestRepositories(db, clock).bills())

    val viewModels = TestViewModels()
    val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    val messages = UserMessages()
    val shown = CopyOnWriteArrayList<String>()

    init {
        scope.launch { messages.messages.collect { shown += it.text } }
        runBlocking { accounts.observeAccounts().first().forEach { accounts.deleteIfUnused(it.id) } }
    }

    fun asAdmin() {
        identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
    }

    fun asMember() {
        identity = WriteIdentity("member-1", "member-1", FamilyRole.REVIEWER, AppMode.SHARED)
    }

    /** The requests waiting for the Admin; leaves the Admin signed in. */
    fun pending() = runBlocking {
        asAdmin()
        review.observePending().first()
    }

    fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    fun close() {
        viewModels.clear()
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }
}

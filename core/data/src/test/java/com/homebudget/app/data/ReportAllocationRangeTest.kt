package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyReportFilter
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/**
 * Report share queries read only the asked range (end exclusive) and space, for each filter. Made-up data; each
 * entry has its own amount so a sum shows exactly which entries were read.
 */
@RunWith(AndroidJUnit4::class)
class ReportAllocationRangeTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val november = DateRange.month(YearMonth.of(2026, 11))

    private val justBefore = LocalDateTime.of(2026, 10, 31, 23, 59, 59)
    private val firstMoment = LocalDateTime.of(2026, 11, 1, 0, 0)
    private val lastMoment = LocalDateTime.of(2026, 11, 30, 23, 59, 59)
    private val justAfter = LocalDateTime.of(2026, 12, 1, 0, 0)

    private lateinit var asha: String
    private lateinit var fam: String

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        asha = repos.expenseFamily.addPerson("Asha")
        fam = repos.expenseFamily.addTag("Fam")
        repos.expenseFamily.setTagMember(fam, asha, true)

        val group = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
        // TestRepositories writes in the shared space; private rows need a writer that follows [space].
        val privateRepos = privateWriting()
        spaceState.value = Space.PRIVATE
        val wallet = privateRepos.accounts.save(Account(name = "Fake Wallet", type = AccountType.CASH))
        spaceState.value = Space.SHARED
        val cash = db.accountDao().getAll().first { !it.isPrivate }.id

        fun entry(amount: Long, at: LocalDateTime, account: Long) = Transaction(
            type = TransactionType.EXPENSE, amount = amount, accountId = account, categoryId = group, occurredAt = at,
        )
        val times = listOf(justBefore, firstMoment, lastMoment, justAfter)
        // Shared, for Asha: 1, 2, 4, 8. Shared, for nobody: 16, 32, 64, 128.
        times.forEachIndexed { i, at ->
            repos.transactions().save(entry(1L shl i, at, cash), memberUids = setOf(asha))
            repos.transactions().save(entry(16L shl i, at, cash))
        }
        // Private: the same pattern, 100 times as large.
        spaceState.value = Space.PRIVATE
        times.forEachIndexed { i, at ->
            privateRepos.transactions.save(entry(100L shl i, at, wallet), memberUids = setOf(asha))
            privateRepos.transactions.save(entry(1_600L shl i, at, wallet))
        }
        spaceState.value = Space.SHARED
    }

    private class Writing(
        val accounts: AccountRepository,
        val transactions: TransactionRepository,
    )

    private fun privateWriting(): Writing {
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity(
                "me", "You", FamilyRole.ADMIN, AppMode.PERSONAL,
            )
        }
        val writer = VersionedWriter(
            db, clock, identity, space, SnapshotJsonCodec(db),
        )
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        return Writing(
            AccountRepository(db, clock, writer, space, repos.defaultAccounts),
            TransactionRepository(db, clock, writer, family, space),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun amounts(filter: FamilyReportFilter, privateSpace: Boolean): List<Long> =
        repos.expenseFamily.observeReportAllocations(filter, privateSpace, november).first().map { it.amount }.sorted()

    @Test
    fun thePersonFilterReadsTheFirstAndLastMomentAndNothingOutside() = runTest {
        assertEquals(listOf(2L, 4L), amounts(FamilyReportFilter.Person(asha), privateSpace = false))
        assertEquals(listOf(200L, 400L), amounts(FamilyReportFilter.Person(asha), privateSpace = true))
    }

    @Test
    fun theTagFilterReadsTheFirstAndLastMomentAndNothingOutside() = runTest {
        assertEquals(listOf(2L, 4L), amounts(FamilyReportFilter.Tag(fam), privateSpace = false))
        assertEquals(listOf(200L, 400L), amounts(FamilyReportFilter.Tag(fam), privateSpace = true))
    }

    @Test
    fun theUnassignedFilterReadsTheFirstAndLastMomentAndNothingOutside() = runTest {
        assertEquals(listOf(32L, 64L), amounts(FamilyReportFilter.Unassigned, privateSpace = false))
        assertEquals(listOf(3_200L, 6_400L), amounts(FamilyReportFilter.Unassigned, privateSpace = true))
    }

    @Test
    fun noFilterReadsNothing() = runTest {
        assertEquals(emptyList<Long>(), amounts(FamilyReportFilter.None, privateSpace = false))
    }
}

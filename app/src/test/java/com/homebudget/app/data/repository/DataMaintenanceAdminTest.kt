package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.data.db.FamilyPersonEntity
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.RecurringPauseEntity
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleMemberEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Deleting all data in a family needs the Admin role; on one phone it always works. */
@RunWith(AndroidJUnit4::class)
class DataMaintenanceAdminTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var images: BillImageStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        images = BillImageStore(context)
    }

    @After
    fun tearDown() = db.close()

    private fun maintenance(
        role: FamilyRole,
        mode: AppMode,
        io: CoroutineDispatcher = Dispatchers.IO,
    ): Pair<DataMaintenanceRepository, AccountRepository> {
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "Me", role, mode)
        }
        val writer = VersionedWriter(db, clock, identity, SharedSpaceProvider, SnapshotJsonCodec(db))
        val accounts = AccountRepository(db, clock, writer, SharedSpaceProvider, com.homebudget.app.data.settings.InMemoryDefaultAccountStore())
        return DataMaintenanceRepository(db, clock, images, writer, io) to accounts
    }

    @Test
    fun sharedNonAdminIsRefusedAndNothingIsDeleted() = runBlocking {
        val (maintenance, accounts) = maintenance(FamilyRole.REVIEWER, AppMode.SHARED)
        accounts.save(Account(name = "Extra", type = AccountType.CASH))
        val before = db.accountDao().getAll().size
        try {
            maintenance.clearAllData()
            fail("should refuse")
        } catch (e: IntegrityException) {
            assertEquals("Only the Family Admin can do this.", e.message)
        }
        assertEquals(before, db.accountDao().getAll().size)
    }

    @Test
    fun personalModeStillClears() = runBlocking {
        val (maintenance, accounts) = maintenance(FamilyRole.READ_ONLY, AppMode.PERSONAL)
        accounts.save(Account(name = "Extra", type = AccountType.CASH))
        maintenance.clearAllData()
        assertTrue(db.accountDao().getAll().none { it.name == "Extra" })
    }

    @Test
    fun sharedAdminStillClears() = runBlocking {
        val (maintenance, accounts) = maintenance(FamilyRole.ADMIN, AppMode.SHARED)
        accounts.save(Account(name = "Extra", type = AccountType.CASH))
        maintenance.clearAllData()
        assertTrue(db.accountDao().getAll().none { it.name == "Extra" })
    }

    private suspend fun insertRepeatingRows() {
        val account = db.accountDao().getAll().first()
        val category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }
        val rule = RecurringRuleEntity(createdAt = 1, updatedAt = 1).let { it.copy(id = db.recurringDao().insert(it)) }
        db.recurringDao().insertVersion(
            RecurringRuleVersionEntity(
                ruleId = rule.id, effectiveFromCycle = 0, anchorCycle = 0, type = TransactionType.EXPENSE,
                amountMode = AmountMode.FIXED, amount = 5000, accountId = account.id, toAccountId = null,
                categoryId = category.id, isRefund = false, note = "", payee = "", frequency = Frequency.MONTHLY,
                interval = 1, startAt = 0, billOffsetDays = null, createdAt = 1,
            ),
        )
        db.recurringDao().insertCycle(RecurringCycleEntity(ruleId = rule.id, cycle = 0, state = CycleState.SKIPPED, createdAt = 1, updatedAt = 1))
        db.recurringDao().insertPause(RecurringPauseEntity(ruleId = rule.id, fromCycle = 1, toCycle = null, pausedAt = 1, resumedAt = null))
        val person = FamilyPersonEntity(name = "Fake Person A", active = true, createdAt = 1, updatedAt = 1)
        db.familyAllocationDao().insertPerson(person)
        db.recurringDao().insertMember(RecurringRuleMemberEntity(ruleUid = rule.uid, personUid = person.uid))
    }

    @Test
    fun clearAllDataEmptiesTheRepeatingTables() = runBlocking {
        val (maintenance, _) = maintenance(FamilyRole.ADMIN, AppMode.PERSONAL)
        insertRepeatingRows()
        assertEquals(1, db.recurringDao().getAllMembers().size)

        maintenance.clearAllData()

        assertTrue(db.recurringDao().getAll().isEmpty())
        assertTrue(db.recurringDao().getAllVersions().isEmpty())
        assertTrue(db.recurringDao().getAllCycles().isEmpty())
        assertTrue(db.recurringDao().getAllPauses().isEmpty())
        assertTrue(db.recurringDao().getAllMembers().isEmpty())
        assertTrue(db.familyAllocationDao().getPeople().isEmpty())
    }

    @Test
    fun clearAllDataRunsOnTheGivenDispatcher() = runBlocking {
        val uses = AtomicInteger()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                uses.incrementAndGet()
                Dispatchers.Default.dispatch(context, block)
            }
        }
        val (maintenance, _) = maintenance(FamilyRole.ADMIN, AppMode.PERSONAL, io = dispatcher)

        maintenance.clearAllData()

        assertTrue("the work ran on the injected dispatcher", uses.get() > 0)
    }
}

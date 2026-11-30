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
import kotlinx.coroutines.runBlocking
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

    private fun maintenance(role: FamilyRole, mode: AppMode): Pair<DataMaintenanceRepository, AccountRepository> {
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "Me", role, mode)
        }
        val writer = VersionedWriter(db, clock, identity, SharedSpaceProvider, SnapshotJsonCodec(db))
        val accounts = AccountRepository(db, clock, writer, SharedSpaceProvider, com.homebudget.app.data.settings.InMemoryDefaultAccountStore())
        return DataMaintenanceRepository(db, clock, images, writer) to accounts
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
}

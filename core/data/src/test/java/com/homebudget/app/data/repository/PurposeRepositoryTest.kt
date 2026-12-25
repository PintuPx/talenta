package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Purposes: equal names, state, spaces and delete rules (made-up data). */
@RunWith(AndroidJUnit4::class)
class PurposeRepositoryTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val space = object : SpaceProvider {
        override val current = MutableStateFlow(Space.SHARED)
    }
    private var who = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    private val identity = object : IdentityProvider {
        override suspend fun current() = who
    }
    private lateinit var db: AppDatabase
    private lateinit var writer: VersionedWriter
    private lateinit var purposes: PurposeRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        purposes = PurposeRepository(db, clock, writer, space)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun created(name: String) = (purposes.create(name) as PurposeCreate.Created).id

    private suspend fun versions(id: Long): Int {
        val uid = db.purposeDao().getById(id)!!.uid
        return db.entityVersionDao().getAll().count { it.entityType == "purpose" && it.entityUid == uid }
    }

    @Test
    fun aNameTypedInTheOtherSpaceIsNotSaved() = runTest {
        expectRefused("not in the currently selected space") { purposes.create("Fake Secret Trip", Space.PRIVATE) }
        assertTrue(db.purposeDao().getAll().isEmpty())

        space.current.value = Space.PRIVATE
        purposes.create("Fake Secret Trip", Space.PRIVATE)
        assertTrue(db.purposeDao().getAll().single().isPrivate)
    }

    private suspend fun expectRefused(contains: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: IntegrityException) {
            assertTrue(e.message ?: "", (e.message ?: "").contains(contains))
            return
        }
        fail("expected an IntegrityException")
    }

    @Test
    fun createStoresTheNormalizedNameWithOneVersion() = runTest {
        val id = created("  Fake   Trip ")
        assertEquals("Fake Trip", db.purposeDao().getById(id)!!.name)
        assertEquals(1, versions(id))
        expectRefused("") { purposes.create("   ") }
        expectRefused("") { purposes.create("x".repeat(61)) }
    }

    @Test
    fun anEqualNameIsNeverAddedTwice() = runTest {
        val id = created("Fake Trip")
        assertEquals(PurposeCreate.Existing(id, true), purposes.create(" fake  TRIP"))
        purposes.setActive(id, false)
        assertEquals(PurposeCreate.Existing(id, false), purposes.create("Fake Trip"))
        assertEquals(1, db.purposeDao().getAll().size)
    }

    @Test
    fun renameToAnExistingNameIsRefused() = runTest {
        val trip = created("Fake Trip")
        val party = created("Fake Party")
        expectRefused("already exists") { purposes.rename(party, "FAKE TRIP") }
        assertEquals("Fake Party", db.purposeDao().getById(party)!!.name)

        purposes.rename(trip, "fake trip")
        assertEquals("fake trip", db.purposeDao().getById(trip)!!.name)
        assertEquals(2, versions(trip))
    }

    @Test
    fun activeComeFirstThenByName() = runTest {
        val b = created("B")
        val a = created("A")
        val c = created("C")
        purposes.setActive(a, false)
        assertEquals(listOf(b, c, a), purposes.observePurposes().first().map { it.id })
        assertEquals(2, versions(a))
    }

    @Test
    fun eachSpaceHasItsOwnPurposes() = runTest {
        val shared = created("Fake Trip")
        space.current.value = Space.PRIVATE
        assertTrue(purposes.observePurposes().first().isEmpty())
        expectRefused("no longer exists") { purposes.rename(shared, "Other") }
        expectRefused("no longer exists") { purposes.deleteIfUnused(shared) }
        val own = created("Fake Trip")
        assertEquals(listOf(own), purposes.observePurposes().first().map { it.id })
    }

    @Test
    fun anUnusedPurposeIsDeletedEvenWithOwnHistory() = runTest {
        val id = created("Fake Trip")
        purposes.rename(id, "Fake Tour")
        assertTrue(purposes.deleteIfUnused(id))
        assertNull(db.purposeDao().getById(id))
    }

    @Test
    fun aPurposeUsedNowOrOnlyInHistoryIsNotDeleted() = runTest {
        val id = created("Fake Trip")
        val account = db.accountDao().getAll().first().id
        val category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
        val entity = TransactionEntity(
            type = TransactionType.EXPENSE, amount = 90_000, accountId = account, toAccountId = null,
            categoryId = category, isRefund = false, occurredAt = 0, note = "", payee = "", createdAt = 0,
            updatedAt = 0, purposeId = id,
        )
        var spent = 0L
        writer.apply(
            writer.change("transaction", entity.uid, false, "ADD", entity) { spent = db.transactionDao().insert(entity) },
        ).requireAccepted()
        assertFalse(purposes.deleteIfUnused(id))

        db.transactionDao().delete(spent)
        assertFalse("named in the expense's History", purposes.deleteIfUnused(id))
    }

    @Test
    fun aPurposeUsedOnlyByADraftBillIsNotDeleted() = runTest {
        val id = created("Fake Trip")
        db.billDao().insert(
            BillEntity(
                merchant = "Fake shop", billDate = 0, total = null, accountId = null, imageFile = null,
                ocrText = null, status = BillStatus.DRAFT, createdAt = 0, updatedAt = 0, purposeId = id,
            ),
        )
        assertFalse(purposes.deleteIfUnused(id))
    }

    private fun asReviewer() {
        who = WriteIdentity("member-1", "member-1", FamilyRole.REVIEWER, AppMode.SHARED)
    }

    private fun asAdmin() {
        who = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    }

    /** Writes an expense with [purposeId] and its History version; returns the row id (0 when it only waits). */
    private suspend fun expense(purposeId: Long, isPrivate: Boolean = false): Long {
        val entity = TransactionEntity(
            type = TransactionType.EXPENSE, amount = 90_000, accountId = db.accountDao().getAll().first().id,
            toAccountId = null,
            categoryId = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id,
            isRefund = false, occurredAt = 0, note = "", payee = "", createdAt = 0, updatedAt = 0,
            purposeId = purposeId, isPrivate = isPrivate,
        )
        var id = 0L
        writer.apply(
            writer.change("transaction", entity.uid, isPrivate, "ADD", entity) { id = db.transactionDao().insert(entity) },
        ).requireAccepted()
        return id
    }

    @Test
    fun aReviewersNewPurposeWaitsAndAddsNoRow() = runTest {
        asReviewer()

        assertEquals(PurposeCreate.Created(0), purposes.create("Fake Trip"))

        assertTrue(db.purposeDao().getAll().isEmpty())
        assertEquals(1, db.entityVersionDao().getAll().count { it.entityType == "purpose" && it.status == "PENDING" })
    }

    @Test
    fun aPurposeNamedOnlyInAPendingOrRejectedVersionIsNotDeleted() = runTest {
        val id = created("Fake Trip")
        asReviewer()
        expense(id)
        asAdmin()
        assertTrue(db.transactionDao().getAll().isEmpty())
        assertFalse(purposes.deleteIfUnused(id))

        val pending = db.entityVersionDao().getAll().single { it.status == "PENDING" }
        db.entityVersionDao().update(pending.copy(status = "REJECTED"))
        assertFalse(purposes.deleteIfUnused(id))
    }

    @Test
    fun aPurposeNamedOnlyInTheOtherSpaceIsNotDeleted() = runTest {
        val id = created("Fake Trip")
        space.current.value = Space.PRIVATE
        // An entry moved to private keeps its shared purpose.
        db.transactionDao().delete(expense(id, isPrivate = true))
        space.current.value = Space.SHARED

        assertFalse(purposes.deleteIfUnused(id))
    }
}

package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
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

/** Payment methods: links, defaults, spaces and delete rules (made-up data). */
@RunWith(AndroidJUnit4::class)
class PaymentMethodRepositoryTest {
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
    private lateinit var methods: PaymentMethodRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        methods = PaymentMethodRepository(db, clock, writer, space)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun account(
        name: String,
        type: AccountType = AccountType.SAVINGS,
        isPrivate: Boolean = false,
        archived: Boolean = false,
    ): Long = db.accountDao().insert(
        AccountEntity(
            name = name, type = type, openingBalance = 0, includeInTotal = true, archived = archived,
            sortOrder = 9, createdAt = 0, updatedAt = 0, isPrivate = isPrivate,
        ),
    )

    private fun method(name: String, vararg accounts: Long, defaults: Set<Long> = emptySet()) = PaymentMethod(
        name = name, type = PaymentMethodType.UPI, accountIds = accounts.toSet(), defaultAccountIds = defaults,
    )

    private suspend fun load(id: Long) = methods.observeMethods().first().first { it.id == id }

    private suspend fun versions(id: Long): Int {
        val uid = db.paymentMethodDao().getById(id)!!.uid
        return db.entityVersionDao().getAll().count { it.entityType == "payment_method" && it.entityUid == uid }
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

    /** An expense with [methodId], written with its History version. */
    private suspend fun expense(accountId: Long, methodId: Long): Long {
        val category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
        val entity = TransactionEntity(
            type = TransactionType.EXPENSE, amount = 45_000, accountId = accountId, toAccountId = null,
            categoryId = category, isRefund = false, occurredAt = 0, note = "", payee = "", createdAt = 0,
            updatedAt = 0, paymentMethodId = methodId,
        )
        var id = 0L
        writer.apply(
            writer.change("transaction", entity.uid, false, "ADD", entity) { id = db.transactionDao().insert(entity) },
        ).requireAccepted()
        return id
    }

    @Test
    fun saveStoresLinksAndDefaultAsOneVersion() = runTest {
        val savings = account("Fake savings")
        val current = account("Fake current", AccountType.CURRENT)
        val id = methods.save(method("  UPI app X  ", savings, current, defaults = setOf(savings)))

        val saved = load(id)
        assertEquals("UPI app X", saved.name)
        assertEquals(setOf(savings, current), saved.accountIds)
        assertEquals(setOf(savings), saved.defaultAccountIds)
        assertEquals(1, versions(id))

        methods.save(saved.copy(accountIds = setOf(current), defaultAccountIds = setOf(current)))
        assertEquals(setOf(current), load(id).accountIds)
        assertEquals(setOf(current), load(id).defaultAccountIds)
        assertEquals(2, versions(id))

        methods.save(load(id))
        assertEquals("an unchanged save adds no version", 2, versions(id))
    }

    @Test
    fun nameAccountAndDefaultAreChecked() = runTest {
        val savings = account("Fake savings")
        val other = account("Fake other")
        val investment = account("Fake fund", AccountType.INVESTMENT)
        val private = account("Fake private", isPrivate = true)
        val archived = account("Fake old", archived = true)

        expectRefused("") { methods.save(method("   ", savings)) }
        expectRefused("") { methods.save(method("x".repeat(61), savings)) }
        expectRefused("investment") { methods.save(method("UPI app X", investment)) }
        expectRefused("no longer exists") { methods.save(method("UPI app X", private)) }
        expectRefused("archived") { methods.save(method("UPI app X", archived)) }
        expectRefused("linked accounts") { methods.save(method("UPI app X", savings, defaults = setOf(other))) }
        expectRefused("at least one account") { methods.save(method("UPI app X")) }
        assertTrue(db.paymentMethodDao().getAll().isEmpty())
        assertTrue(db.paymentMethodDao().getAllLinks().isEmpty())
    }

    @Test
    fun archivedLinkedAccountMayStayLinkedButCannotBecomeTheDefault() = runTest {
        val savings = account("Fake savings")
        val id = methods.save(method("UPI app X", savings))
        db.accountDao().update(db.accountDao().getById(savings)!!.copy(archived = true))

        methods.save(load(id).copy(name = "UPI app Y"))
        assertEquals(setOf(savings), load(id).accountIds)
        expectRefused("archived") { methods.save(load(id).copy(defaultAccountIds = setOf(savings))) }
    }

    @Test
    fun aMethodWithoutAccountsCanStillBeSaved() = runTest {
        val savings = account("Fake savings")
        val id = methods.save(method("UPI app X", savings))
        db.paymentMethodDao().deleteLinksForMethod(id)

        methods.save(load(id).copy(name = "UPI app Y"))
        assertEquals("UPI app Y", load(id).name)
        assertTrue(load(id).accountIds.isEmpty())
    }

    @Test
    fun aNewDefaultClearsTheEarlierOneWithItsOwnVersion() = runTest {
        val savings = account("Fake savings")
        val current = account("Fake current", AccountType.CURRENT)
        val first = methods.save(method("UPI app X", savings, current, defaults = setOf(savings, current)))
        val second = methods.save(method("Card Y", savings, defaults = setOf(savings)))

        assertEquals(setOf(current), load(first).defaultAccountIds)
        assertEquals(setOf(savings), load(second).defaultAccountIds)
        assertEquals(2, versions(first))
        assertEquals(1, versions(second))
        assertEquals(1, db.paymentMethodDao().getAllLinks().count { it.accountId == savings && it.isDefault })
    }

    @Test
    fun inactiveRemovesDefaultsAndReactivatingRestoresNone() = runTest {
        val savings = account("Fake savings")
        val id = methods.save(method("UPI app X", savings, defaults = setOf(savings)))
        val spent = expense(savings, id)

        methods.setActive(id, false)
        assertFalse(load(id).active)
        assertTrue(load(id).defaultAccountIds.isEmpty())
        assertEquals(setOf(savings), load(id).accountIds)
        assertEquals(2, versions(id))
        assertEquals("the expense keeps its method", id, db.transactionDao().getById(spent)!!.paymentMethodId)

        methods.setActive(id, true)
        assertTrue(load(id).active)
        assertTrue(load(id).defaultAccountIds.isEmpty())

        methods.save(load(id).copy(active = false, defaultAccountIds = setOf(savings)))
        assertTrue(load(id).defaultAccountIds.isEmpty())
    }

    @Test
    fun activeMethodsComeFirstAndOnlyTheCurrentSpaceIsListed() = runTest {
        val savings = account("Fake savings")
        val private = account("Fake private", isPrivate = true)
        val first = methods.save(method("UPI app X", savings))
        val second = methods.save(method("Card Y", savings))
        methods.setActive(first, false)
        assertEquals(listOf(second, first), methods.observeMethods().first().map { it.id })

        space.current.value = Space.PRIVATE
        assertTrue(methods.observeMethods().first().isEmpty())
        expectRefused("no longer exists") { methods.setActive(second, false) }
        expectRefused("no longer exists") { methods.deleteIfUnused(second) }
        expectRefused("no longer exists") { methods.save(method("UPI app Z", savings)) }
        val own = methods.save(method("Wallet Z", private))
        assertEquals(listOf(own), methods.observeMethods().first().map { it.id })
    }

    @Test
    fun anUnusedMethodIsDeletedWithItsLinksEvenWithOwnHistory() = runTest {
        val savings = account("Fake savings")
        val id = methods.save(method("UPI app X", savings, defaults = setOf(savings)))
        methods.setActive(id, false)
        val uid = db.paymentMethodDao().getById(id)!!.uid

        assertTrue(methods.deleteIfUnused(id))
        assertNull(db.paymentMethodDao().getById(id))
        assertTrue(db.paymentMethodDao().getAllLinks().isEmpty())
        assertTrue(db.entityVersionDao().getAll().any { it.entityUid == uid && it.deleted })
    }

    @Test
    fun aMethodUsedNowOrOnlyInHistoryIsNotDeleted() = runTest {
        val savings = account("Fake savings")
        val id = methods.save(method("UPI app X", savings))
        val spent = expense(savings, id)
        assertFalse(methods.deleteIfUnused(id))

        db.transactionDao().delete(spent)
        assertFalse("named in the expense's History", methods.deleteIfUnused(id))
        assertEquals(setOf(savings), load(id).accountIds)
    }

    @Test
    fun aMethodUsedOnlyByADraftBillIsNotDeleted() = runTest {
        val savings = account("Fake savings")
        val id = methods.save(method("UPI app X", savings))
        db.billDao().insert(
            BillEntity(
                merchant = "Fake shop", billDate = 0, total = null, accountId = null, imageFile = null,
                ocrText = null, status = BillStatus.DRAFT, createdAt = 0, updatedAt = 0, paymentMethodId = id,
            ),
        )
        assertFalse(methods.deleteIfUnused(id))
    }

    private fun asReviewer() {
        who = WriteIdentity("member-1", "member-1", FamilyRole.REVIEWER, AppMode.SHARED)
    }

    private fun asAdmin() {
        who = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    }

    @Test
    fun aReviewersNewDefaultChangesNothingAndANewMethodReturnsZero() = runTest {
        val savings = account("Fake savings")
        val first = methods.save(method("UPI app X", savings, defaults = setOf(savings)))
        val second = methods.save(method("Card Y", savings))
        val linksBefore = db.paymentMethodDao().getAllLinks().toSet()
        asReviewer()

        methods.save(load(second).copy(defaultAccountIds = setOf(savings)))
        val added = methods.save(method("Wallet Z", savings, defaults = setOf(savings)))

        assertEquals(0L, added)
        assertEquals(2, db.paymentMethodDao().getAll().size)
        assertEquals(linksBefore, db.paymentMethodDao().getAllLinks().toSet())
        assertEquals(setOf(savings), load(first).defaultAccountIds)
        assertEquals(2, db.entityVersionDao().getAll().count { it.status == "PENDING" })
    }

    @Test
    fun aMethodNamedOnlyInAPendingOrRejectedVersionIsNotDeleted() = runTest {
        val savings = account("Fake savings")
        val id = methods.save(method("UPI app X", savings))
        asReviewer()
        expense(savings, id) // Waits for approval: no row is written.
        asAdmin()
        assertTrue(db.transactionDao().getAll().isEmpty())
        assertFalse(methods.deleteIfUnused(id))

        val pending = db.entityVersionDao().getAll().single { it.status == "PENDING" }
        db.entityVersionDao().update(pending.copy(status = "REJECTED"))
        assertFalse(methods.deleteIfUnused(id))
    }

    @Test
    fun aMethodNamedOnlyInTheOtherSpaceIsNotDeleted() = runTest {
        val savings = account("Fake savings")
        val id = methods.save(method("UPI app X", savings))
        space.current.value = Space.PRIVATE
        // An entry moved to private keeps its shared method.
        val entity = TransactionEntity(
            type = TransactionType.EXPENSE, amount = 45_000, accountId = savings, toAccountId = null,
            categoryId = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id,
            isRefund = false, occurredAt = 0, note = "", payee = "", createdAt = 0, updatedAt = 0,
            paymentMethodId = id, isPrivate = true,
        )
        var spent = 0L
        writer.apply(
            writer.change("transaction", entity.uid, true, "ADD", entity) { spent = db.transactionDao().insert(entity) },
        ).requireAccepted()
        db.transactionDao().delete(spent)
        space.current.value = Space.SHARED

        assertFalse(methods.deleteIfUnused(id))
    }
}

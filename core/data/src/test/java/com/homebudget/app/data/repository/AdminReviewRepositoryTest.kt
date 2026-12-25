package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.review.ApproveOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Approving a member's change to a payment method or purpose. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class AdminReviewRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var methods: PaymentMethodRepository
    private lateinit var purposes: PurposeRepository
    private lateinit var review: RoomAdminReviewRepository
    private lateinit var txns: TransactionRepository
    private var identity = admin()
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = MutableStateFlow(Space.SHARED)
    }
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        val writer = VersionedWriter(db, clock, provider, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        val bills = BillRepository(
            db, clock, BillImageStore(context),
            object : BillTextRecognizer {
                override suspend fun recognize(image: File): List<OcrLine> = emptyList()
            },
            writer, family, space,
        )
        methods = PaymentMethodRepository(db, clock, writer, space)
        purposes = PurposeRepository(db, clock, writer, space)
        review = RoomAdminReviewRepository(db, clock, writer, bills)
        txns = TransactionRepository(db, clock, writer, family, space)
    }

    @After
    fun tearDown() = db.close()

    // ---- helpers ----

    private fun admin() = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)

    private fun asAdmin() {
        identity = admin()
    }

    private fun asMember() {
        identity = WriteIdentity("member-1", "member-1", FamilyRole.REVIEWER, AppMode.SHARED)
    }

    private suspend fun account(name: String): Long = db.accountDao().insert(
        AccountEntity(
            name = name, type = AccountType.SAVINGS, openingBalance = 0, includeInTotal = true, archived = false,
            sortOrder = 80, createdAt = 1, updatedAt = 1,
        ),
    )

    private fun method(name: String, account: Long, id: Long = 0, default: Boolean = false) = PaymentMethod(
        id = id, name = name, type = PaymentMethodType.UPI, accountIds = setOf(account),
        defaultAccountIds = if (default) setOf(account) else emptySet(),
    )

    private suspend fun pendingUid(type: String): String =
        db.entityVersionDao().getAll().last { it.status == "PENDING" && it.entityType == type }.entityUid

    private suspend fun approve(type: String, uid: String) = review.approve("$type:$uid", emptyMap())

    private suspend fun isDefault(methodId: Long) =
        db.paymentMethodDao().getLinksForMethod(methodId).any { it.isDefault }

    private suspend fun refusal(block: suspend () -> Unit): String {
        try {
            block()
        } catch (e: IntegrityException) {
            return e.message.orEmpty()
        }
        fail("expected IntegrityException")
        return ""
    }

    /** An expense on [accountId], written without History, using [methodId] or [purposeId]. */
    private suspend fun useIn(accountId: Long, methodId: Long? = null, purposeId: Long? = null) {
        db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 2_500, accountId = accountId, toAccountId = null,
                categoryId = db.categoryDao().getAll().first { it.name == "Vegetables" }.id, isRefund = false,
                occurredAt = FloatingTime.toStored(LocalDateTime.of(2026, 11, 18, 9, 0)), note = "", payee = "",
                createdAt = 1, updatedAt = 1, paymentMethodId = methodId, purposeId = purposeId,
            ),
        )
    }

    // ---- payment methods ----

    @Test
    fun aNewMethodIsWrittenWithItsLinksAndClearsTheEarlierDefault() = runTest {
        val bank = account("Fake Bank")
        val earlier = methods.save(method("Fake Pay One", bank, default = true))
        val earlierUid = db.paymentMethodDao().getById(earlier)!!.uid
        val versionsBefore = db.entityVersionDao().getAll().count { it.entityUid == earlierUid }
        asMember()
        methods.save(method("Fake Pay Two", bank, default = true))
        val uid = pendingUid("payment_method")
        assertNull(db.paymentMethodDao().getByUid(uid))
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, approve("payment_method", uid))

        val added = db.paymentMethodDao().getByUid(uid)!!
        assertEquals("Fake Pay Two", added.name)
        assertTrue(isDefault(added.id))
        assertFalse(isDefault(earlier))
        assertEquals(versionsBefore + 1, db.entityVersionDao().getAll().count { it.entityUid == earlierUid })
    }

    @Test
    fun aChangedMethodIsWrittenWithItsNewLinks() = runTest {
        val bank = account("Fake Bank")
        val wallet = account("Fake Wallet")
        val id = methods.save(method("Fake Pay", bank))
        val uid = db.paymentMethodDao().getById(id)!!.uid
        asMember()
        methods.save(method("Fake Pay New", wallet, id = id))
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, approve("payment_method", uid))

        assertEquals("Fake Pay New", db.paymentMethodDao().getById(id)!!.name)
        assertEquals(listOf(wallet), db.paymentMethodDao().getLinksForMethod(id).map { it.accountId })
    }

    @Test
    fun anInactiveMethodKeepsNoDefault() = runTest {
        val bank = account("Fake Bank")
        val id = methods.save(method("Fake Pay", bank))
        val uid = db.paymentMethodDao().getById(id)!!.uid
        asMember()
        methods.setActive(id, false)
        asAdmin()
        // Made the default after the request.
        methods.save(method("Fake Pay", bank, id = id, default = true))

        assertEquals(ApproveOutcome.APPROVED, approve("payment_method", uid))

        assertFalse(db.paymentMethodDao().getById(id)!!.active)
        assertFalse(isDefault(id))
    }

    @Test
    fun anUnusedMethodIsDeletedWithItsLinks() = runTest {
        val bank = account("Fake Bank")
        val id = methods.save(method("Fake Pay", bank))
        val uid = db.paymentMethodDao().getById(id)!!.uid
        asMember()
        assertTrue(methods.deleteIfUnused(id))
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, approve("payment_method", uid))

        assertNull(db.paymentMethodDao().getById(id))
        assertTrue(db.paymentMethodDao().getLinksForMethod(id).isEmpty())
    }

    @Test
    fun aUsedMethodIsNotDeleted() = runTest {
        val bank = account("Fake Bank")
        val id = methods.save(method("Fake Pay", bank))
        val uid = db.paymentMethodDao().getById(id)!!.uid
        asMember()
        methods.deleteIfUnused(id)
        asAdmin()
        useIn(bank, methodId = id)

        assertEquals(ApprovalChecks.RECORD_USED, refusal { approve("payment_method", uid) })

        assertNotNull(db.paymentMethodDao().getById(id))
        assertEquals(1, db.paymentMethodDao().getLinksForMethod(id).size)
    }

    @Test
    fun aMethodRequestShowsNames() = runTest {
        val bank = account("Fake Bank")
        asMember()
        methods.save(method("Fake Pay", bank, default = true))
        asAdmin()

        val changes = review.observePending().first().single().changes.associate { it.field to it.newValue }

        assertEquals("Fake Bank", changes["Accounts"])
        assertEquals("Fake Bank", changes["Default for"])
    }

    // ---- purposes ----

    @Test
    fun aNewARenamedAndADeletedPurposeAreApproved() = runTest {
        asMember()
        purposes.create("Fake Trip")
        val uid = pendingUid("purpose")
        asAdmin()
        approve("purpose", uid)
        val id = db.purposeDao().getByUid(uid)!!.id

        asMember()
        purposes.rename(id, "Fake Journey")
        asAdmin()
        approve("purpose", uid)
        assertEquals("Fake Journey", db.purposeDao().getById(id)!!.name)

        asMember()
        assertTrue(purposes.deleteIfUnused(id))
        asAdmin()
        approve("purpose", uid)
        assertNull(db.purposeDao().getById(id))
    }

    @Test
    fun anEqualPurposeNameIsNotAddedTwice() = runTest {
        asMember()
        purposes.create("Fake Trip")
        val uid = pendingUid("purpose")
        asAdmin()
        purposes.create("fake  trip")

        assertEquals("A purpose with this name already exists.", refusal { approve("purpose", uid) })

        assertNull(db.purposeDao().getByUid(uid))
    }

    @Test
    fun aUsedPurposeIsNotDeleted() = runTest {
        purposes.create("Fake Trip")
        val purpose = db.purposeDao().getAll().single()
        asMember()
        purposes.deleteIfUnused(purpose.id)
        asAdmin()
        useIn(account("Fake Bank"), purposeId = purpose.id)

        assertEquals(ApprovalChecks.RECORD_USED, refusal { approve("purpose", purpose.uid) })

        assertNotNull(db.purposeDao().getById(purpose.id))
    }

    // ---- two requests, archived accounts ----

    @Test
    fun twoRequestsForTheDefaultOfOneAccountLeaveOnlyTheSecond() = runTest {
        val bank = account("Fake Bank")
        val first = methods.save(method("Fake Pay One", bank))
        val second = methods.save(method("Fake Pay Two", bank))
        val firstUid = db.paymentMethodDao().getById(first)!!.uid
        val secondUid = db.paymentMethodDao().getById(second)!!.uid
        asMember()
        methods.save(method("Fake Pay One", bank, id = first, default = true))
        methods.save(method("Fake Pay Two", bank, id = second, default = true))
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, approve("payment_method", firstUid))
        assertTrue(isDefault(first))
        val versionsBefore = versionCount(firstUid)
        assertEquals(ApproveOutcome.APPROVED, approve("payment_method", secondUid))

        assertFalse(isDefault(first))
        assertTrue(isDefault(second))
        assertEquals(versionsBefore + 1, versionCount(firstUid))
    }

    @Test
    fun aStoredDefaultOfAnArchivedAccountIsDroppedOnApproval() = runTest {
        val bank = account("Fake Bank")
        val id = methods.save(method("Fake Pay", bank, default = true))
        val uid = db.paymentMethodDao().getById(id)!!.uid
        asMember()
        methods.save(method("Fake Pay New", bank, id = id, default = true))
        asAdmin()
        archive(bank)

        assertEquals(ApproveOutcome.APPROVED, approve("payment_method", uid))

        assertEquals("Fake Pay New", db.paymentMethodDao().getById(id)!!.name)
        assertEquals(listOf(bank), db.paymentMethodDao().getLinksForMethod(id).map { it.accountId })
        assertFalse(isDefault(id))
    }

    @Test
    fun aNewDefaultOnAnArchivedAccountIsRefused() = runTest {
        val bank = account("Fake Bank")
        val id = methods.save(method("Fake Pay", bank))
        val uid = db.paymentMethodDao().getById(id)!!.uid
        asMember()
        methods.save(method("Fake Pay", bank, id = id, default = true))
        asAdmin()
        archive(bank)

        assertEquals(
            "An archived account can't have a default payment method.",
            refusal { approve("payment_method", uid) },
        )
        assertFalse(isDefault(id))
    }

    // ---- versions written without the method and purpose keys ----

    @Test
    fun aNoteChangeFromAnOlderRequestKeepsAMethodAndPurposeSetSince() = runTest {
        val (id, pay, trip) = expenseWithChoices()
        val uid = db.transactionDao().getById(id)!!.uid
        forgetNewKeys(uid)
        asMember()
        txns.save(txns.get(id)!!.copy(note = "Fake note"))
        forgetNewKeys(uid)
        asAdmin()
        txns.save(txns.get(id)!!.copy(paymentMethodId = pay, purposeId = trip))

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", uid))

        val after = db.transactionDao().getById(id)!!
        assertEquals("Fake note", after.note)
        assertEquals(pay, after.paymentMethodId)
        assertEquals(trip, after.purposeId)
    }

    private suspend fun versionCount(uid: String) = db.entityVersionDao().getAll().count { it.entityUid == uid }

    private suspend fun archive(accountId: Long) =
        db.accountDao().update(db.accountDao().getById(accountId)!!.copy(archived = true))

    /** A saved expense without a method or purpose, and a method and a purpose that fit it. */
    private suspend fun expenseWithChoices(): Triple<Long, Long, Long> {
        val bank = account("Fake Bank")
        val pay = methods.save(method("Fake Pay", bank))
        val trip = (purposes.create("Fake Trip") as PurposeCreate.Created).id
        val id = txns.save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 2_500, accountId = bank,
                categoryId = db.categoryDao().getAll().first { it.name == "Vegetables" }.id,
                occurredAt = LocalDateTime.of(2026, 11, 18, 9, 0),
            ),
        )
        return Triple(id, pay, trip)
    }

    /** Rewrites every version of [uid] as one written before the method and purpose keys. */
    private suspend fun forgetNewKeys(uid: String) {
        db.entityVersionDao().getAll().filter { it.entityUid == uid }.forEach { version ->
            val kept = (Json.parseToJsonElement(version.snapshot) as JsonObject)
                .filterKeys { it != "paymentMethodUid" && it != "purposeUid" }
            db.entityVersionDao().update(version.copy(snapshot = JsonObject(kept).toString()))
        }
    }
}

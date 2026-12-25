package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.PaymentMethodEntity
import com.homebudget.app.data.db.PurposeEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.time.YearMonth
import java.time.ZoneOffset

/** Payment method and purpose of a bill and of the expenses it writes (made-up data). */
@RunWith(AndroidJUnit4::class)
class BillMethodPurposeTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private lateinit var methods: PaymentMethodRepository
    private lateinit var purposes: PurposeRepository
    private var bank = 0L
    private var pay = 0L
    private var trip = 0L
    private var vegetables = 0L
    private var dairy = 0L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        bills = repos.bills()
        methods = PaymentMethodRepository(db, clock, repos.writer)
        purposes = PurposeRepository(db, clock, repos.writer)
        runBlocking {
            bank = repos.accounts().save(Account(name = "SBI Savings", type = AccountType.SAVINGS))
            pay = method("Google Pay", bank)
            trip = (purposes.create("Munnar Trip") as PurposeCreate.Created).id
            val categories = db.categoryDao().getAll()
            vegetables = categories.first { it.name == "Vegetables" }.id
            dairy = categories.first { it.name == "Dairy & Eggs" }.id
        }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun method(name: String, vararg linked: Long) =
        methods.save(PaymentMethod(name = name, type = PaymentMethodType.UPI, accountIds = linked.toSet()))

    private fun lines() = listOf(
        BillItem(position = 0, description = "Fake Tomato", amount = 10_000, categoryId = vegetables),
        BillItem(position = 1, description = "Fake Milk", amount = 19_000, categoryId = dairy),
    )

    /** The same data, seen and written in Private mode. */
    private fun privateBills(): BillRepository {
        val space = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val recognizer = object : BillTextRecognizer {
            override suspend fun recognize(image: File): List<OcrLine> = emptyList()
        }
        val images = BillImageStore(ApplicationProvider.getApplicationContext())
        return BillRepository(db, clock, images, recognizer, writer, repos.expenseFamily, space)
    }

    private suspend fun draft() = bills.createDraft(null, bank)

    private suspend fun bill(id: Long) = bills.get(id)!!.copy(merchant = "Fake Mart", billDate = nov18)

    private suspend fun approve(id: Long, methodId: Long?, purposeId: Long?) =
        bills.approve(bill(id).copy(paymentMethodId = methodId, purposeId = purposeId), bills.items(id).ifEmpty { lines() })

    private suspend fun expenses(billId: Long) = db.transactionDao().getForBill(billId)

    private suspend fun assertExpenses(billId: Long, methodId: Long?, purposeId: Long?) {
        val rows = expenses(billId)
        assertEquals(listOf(10_000L, 19_000L), rows.map { it.amount }.sorted())
        assertTrue(rows.all { it.paymentMethodId == methodId && it.purposeId == purposeId })
    }

    private suspend fun expectRefused(contains: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: IntegrityException) {
            assertTrue(e.message ?: "", (e.message ?: "").contains(contains, ignoreCase = true))
            return
        }
        fail("expected an IntegrityException")
    }

    @Test
    fun approvingPutsBothValuesOnEveryExpense() = runTest {
        val id = draft()

        approve(id, pay, trip)

        assertExpenses(id, pay, trip)
        assertEquals(pay, bills.get(id)!!.paymentMethodId)
        assertEquals(trip, bills.get(id)!!.purposeId)
        assertEquals(pay, bills.keptTargets(id).paymentMethodId)
        assertEquals(trip, bills.keptTargets(id).purposeId)
    }

    @Test
    fun approvingAgainReplacesAValueChangedOnOneExpenseAndCanClearBoth() = runTest {
        val other = method("UPI app X", bank)
        val id = draft()
        approve(id, pay, trip)
        val one = repos.transactions().get(expenses(id).first().id)!!
        repos.transactions().save(one.copy(paymentMethodId = other, purposeId = null))

        approve(id, pay, trip)
        assertExpenses(id, pay, trip)

        approve(id, null, null)
        assertExpenses(id, null, null)
    }

    @Test
    fun anInactiveStoredValueIsKeptButNotNewlyChosen() = runTest {
        val id = draft()
        approve(id, pay, trip)
        methods.setActive(pay, false)
        purposes.setActive(trip, false)

        approve(id, pay, trip)
        assertExpenses(id, pay, trip)

        val fresh = draft()
        expectRefused("payment method is inactive") { approve(fresh, pay, null) }
        expectRefused("purpose is inactive") { approve(fresh, null, trip) }
        assertTrue(expenses(fresh).isEmpty())
    }

    @Test
    fun aDraftWithAValueMadeInactiveIsNotApprovedUntilChanged() = runTest {
        val id = draft()
        bills.saveDraft(bill(id).copy(paymentMethodId = pay, purposeId = trip), lines())
        methods.setActive(pay, false)
        purposes.setActive(trip, false)

        bills.saveDraft(bill(id), bills.items(id))
        assertEquals(pay, bills.get(id)!!.paymentMethodId)
        expectRefused("payment method is inactive") { approve(id, pay, null) }
        expectRefused("purpose is inactive") { approve(id, null, trip) }
        assertTrue(expenses(id).isEmpty())

        approve(id, null, null)
        assertExpenses(id, null, null)
    }

    @Test
    fun aDraftWhoseMethodIsNoLongerLinkedIsNotApproved() = runTest {
        val elsewhere = repos.accounts().save(Account(name = "Bank B Savings", type = AccountType.SAVINGS))
        val id = draft()
        bills.saveDraft(bill(id).copy(paymentMethodId = pay), lines())
        methods.save(methods.observeMethods().first().first { it.id == pay }.copy(accountIds = setOf(elsewhere)))

        expectRefused("isn't linked to SBI Savings") { approve(id, pay, null) }
        assertTrue(expenses(id).isEmpty())
    }

    @Test
    fun aDraftTakesOnlyAnAccountOfItsSpace() = runTest {
        val other = repos.accounts().save(Account(name = "Bank B Savings", type = AccountType.SAVINGS))
        val id = draft()
        bills.saveDraft(bill(id), lines())
        db.accountDao().update(db.accountDao().getById(other)!!.copy(isPrivate = true))
        val before = db.billDao().getById(id)!!

        expectRefused("Account not found") { bills.saveDraft(bill(id).copy(accountId = other), emptyList()) }
        assertEquals(before, db.billDao().getById(id))
        assertEquals(2, bills.items(id).size)

        // Private drafts too: the bill is private now, its new account is shared.
        db.billDao().update(before.copy(isPrivate = true, accountId = other))
        val privateBills = privateBills()
        val stored = privateBills.get(id)!!
        expectRefused("Account not found") { privateBills.saveDraft(stored.copy(accountId = bank), emptyList()) }
        assertEquals(other, db.billDao().getById(id)!!.accountId)
        privateBills.saveDraft(stored.copy(accountId = null), emptyList())
        assertNull(db.billDao().getById(id)!!.accountId)
    }

    @Test
    fun aPrivateDraftKeepsTheSharedAccountItHasAndTakesNoOther() = runTest {
        val other = repos.accounts().save(Account(name = "Bank B Savings", type = AccountType.SAVINGS))
        val id = draft()
        db.billDao().update(db.billDao().getById(id)!!.copy(isPrivate = true))
        val privateBills = privateBills()
        val stored = privateBills.get(id)!!

        privateBills.saveDraft(stored.copy(merchant = "Fake Mart"), emptyList())
        assertEquals(bank, db.billDao().getById(id)!!.accountId)
        assertEquals("Fake Mart", db.billDao().getById(id)!!.merchant)

        expectRefused("Account not found") { privateBills.saveDraft(stored.copy(accountId = other), emptyList()) }
        assertEquals(bank, db.billDao().getById(id)!!.accountId)

        // Once it has no account, the shared one is a new choice and refused.
        privateBills.saveDraft(stored.copy(accountId = null), emptyList())
        expectRefused("Account not found") { privateBills.saveDraft(stored, emptyList()) }
        assertNull(db.billDao().getById(id)!!.accountId)
    }

    @Test
    fun aBillMovedToPrivateIsApprovedAgainWithItsSharedAccountMethodAndPurpose() = runTest {
        val id = draft()
        approve(id, pay, trip)
        repos.transactions().moveSpace(expenses(id).first().id, toPrivate = true)
        val privateBills = privateBills()

        privateBills.approve(privateBills.get(id)!!.copy(merchant = "Fake Mart 2"), privateBills.items(id))

        val bill = db.billDao().getById(id)!!
        assertTrue(bill.isPrivate)
        assertEquals("Fake Mart 2", bill.merchant)
        assertEquals(bank, bill.accountId)
        assertTrue(expenses(id).all { it.isPrivate && it.accountId == bank })
        assertExpenses(id, pay, trip)
    }

    /**
     * A shared typed bill with the method and purpose, approved, moved to private and back in draft because its last
     * expense was deleted there. Returns its id and the repository that sees it.
     */
    private suspend fun privateDraftWithSharedValues(): Pair<Long, BillRepository> {
        val id = draft()
        approve(id, pay, trip)
        repos.transactions().moveSpace(expenses(id).first().id, toPrivate = true)
        val space = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        val privateTransactions = TransactionRepository(db, clock, writer, family, space)
        expenses(id).forEach { privateTransactions.delete(it.id) }

        val privateBills = privateBills()
        val stored = privateBills.get(id)!!
        assertEquals(BillStatus.DRAFT, stored.status)
        assertEquals(pay, stored.paymentMethodId)
        assertEquals(trip, stored.purposeId)
        assertTrue(expenses(id).isEmpty())
        return id to privateBills
    }

    /** Approving with these values is refused with [text] and leaves the bill, its lines and History as they were. */
    private suspend fun assertApprovalRefused(
        id: Long,
        privateBills: BillRepository,
        methodId: Long,
        purposeId: Long,
        text: String,
    ) {
        val bill = db.billDao().getById(id)!!
        val items = privateBills.items(id)
        val versions = db.entityVersionDao().getAll().size

        expectRefused(text) {
            privateBills.approve(privateBills.get(id)!!.copy(paymentMethodId = methodId, purposeId = purposeId), items)
        }

        assertEquals(bill, db.billDao().getById(id))
        assertEquals(items, privateBills.items(id))
        assertEquals(versions, db.entityVersionDao().getAll().size)
        assertTrue(expenses(id).isEmpty())
    }

    @Test
    fun aPrivateDraftKeepsItsSharedMethodAndPurposeWhenApprovedAgain() = runTest {
        val (id, privateBills) = privateDraftWithSharedValues()

        privateBills.approve(privateBills.get(id)!!, privateBills.items(id))

        val bill = db.billDao().getById(id)!!
        assertTrue(bill.isPrivate)
        assertEquals(pay, bill.paymentMethodId)
        assertEquals(trip, bill.purposeId)
        assertTrue(expenses(id).all { it.isPrivate && it.accountId == bank })
        assertExpenses(id, pay, trip)
    }

    @Test
    fun aPrivateDraftIsNotApprovedWithItsSharedMethodMadeInactive() = runTest {
        val (id, privateBills) = privateDraftWithSharedValues()
        methods.setActive(pay, false)

        assertApprovalRefused(id, privateBills, pay, trip, "This payment method is inactive. Choose another one.")
    }

    @Test
    fun aPrivateDraftIsNotApprovedWithItsSharedPurposeMadeInactive() = runTest {
        val (id, privateBills) = privateDraftWithSharedValues()
        purposes.setActive(trip, false)

        assertApprovalRefused(id, privateBills, pay, trip, "This purpose is inactive. Choose another one or clear it.")
    }

    @Test
    fun aPrivateDraftTakesNoOtherSharedMethod() = runTest {
        val other = method("UPI app X", bank)
        val (id, privateBills) = privateDraftWithSharedValues()

        assertApprovalRefused(id, privateBills, other, trip, "Payment method no longer exists")
    }

    @Test
    fun aPrivateDraftTakesNoOtherSharedPurpose() = runTest {
        val other = (purposes.create("Fake Trip") as PurposeCreate.Created).id
        val (id, privateBills) = privateDraftWithSharedValues()

        assertApprovalRefused(id, privateBills, pay, other, "Purpose no longer exists")
    }

    @Test
    fun aDraftKeepsItsChoiceAndChecksTheLink() = runTest {
        val elsewhere = repos.accounts().save(Account(name = "Bank B Savings", type = AccountType.SAVINGS))
        val unlinked = method("UPI app X", elsewhere)
        val id = draft()

        bills.saveDraft(bill(id).copy(paymentMethodId = pay, purposeId = trip), lines())
        assertEquals(pay, bills.get(id)!!.paymentMethodId)
        assertEquals(trip, bills.get(id)!!.purposeId)

        expectRefused("isn't linked to SBI Savings") {
            bills.saveDraft(bill(id).copy(paymentMethodId = unlinked), bills.items(id))
        }
        // Without an account there is no link to check.
        bills.saveDraft(bill(id).copy(accountId = null, paymentMethodId = unlinked), bills.items(id))
        assertEquals(unlinked, bills.get(id)!!.paymentMethodId)
    }

    @Test
    fun aClosedMonthRefusesApprovingWithAnotherChoice() = runTest {
        val id = draft()
        approve(id, pay, trip)
        repos.monthLocks.close(YearMonth.of(2026, 11))

        expectRefused("closed") { approve(id, null, null) }

        assertExpenses(id, pay, trip)
        assertEquals(pay, bills.get(id)!!.paymentMethodId)
    }

    @Test
    fun aScannedBillsExpenseCantDifferFromItsBill() = runTest {
        val id = draft()
        approve(id, pay, trip)
        db.billDao().update(db.billDao().getById(id)!!.copy(scanned = true))
        val one = repos.transactions().get(expenses(id).first().id)!!

        expectRefused("scanned bill") { repos.transactions().save(one.copy(paymentMethodId = null)) }
        expectRefused("scanned bill") { repos.transactions().save(one.copy(purposeId = null)) }
        repos.transactions().save(one.copy(note = "Fake note"))
        assertExpenses(id, pay, trip)
    }

    @Test
    fun changePastCategoriesGivesNewExpensesTheBillsValues() = runTest {
        val id = draft()
        approve(id, pay, trip)
        val dining = db.categoryDao().getAll().first { it.name == "Dining" }.id

        bills.changePastCategories("Fake Tomato", dining)

        assertExpenses(id, pay, trip)
        val added = expenses(id).single { it.categoryId == dining }
        assertEquals(pay, added.paymentMethodId)
        assertEquals(trip, added.purposeId)
        assertNull(expenses(id).firstOrNull { it.categoryId == vegetables })
        assertEquals(2, repos.transactions().observeAll().first().size)
    }

    @Test
    fun undoOfChangePastCategoriesBringsTheExpensesBackWithBothValues() = runTest {
        val id = draft()
        approve(id, pay, trip)
        val dining = db.categoryDao().getAll().first { it.name == "Dining" }.id

        // A new group (one expense replaced), then a group that is already there (two expenses become one).
        for (target in listOf(dining, dairy)) {
            val change = bills.changePastCategories("Fake Tomato", target)

            bills.undoPastCategoryChange(change.writeResult.bulkId)

            assertExpenses(id, pay, trip)
            assertEquals(29_000L, expenses(id).sumOf { it.amount })
            assertEquals(setOf<Long?>(vegetables, dairy), expenses(id).map { it.categoryId }.toSet())
        }
    }

    @Test
    fun undoOfChangePastCategoriesIsRefusedAfterAMethodOrPurposeChangedOnAnExpense() = runTest {
        val dining = db.categoryDao().getAll().first { it.name == "Dining" }.id
        for (clearMethod in listOf(true, false)) {
            val id = draft()
            approve(id, pay, trip)
            val change = bills.changePastCategories("Fake Tomato", dining)
            val one = repos.transactions().get(expenses(id).first { it.categoryId == dining }.id)!!
            repos.transactions().save(if (clearMethod) one.copy(paymentMethodId = null) else one.copy(purposeId = null))
            val before = expenses(id)

            expectRefused(BillRepository.UNDO_REFUSED_CHANGED) { bills.undoPastCategoryChange(change.writeResult.bulkId) }

            assertEquals(before, expenses(id))
        }
    }

    @Test
    fun approvingAnUnchangedBillAgainAddsNoVersionForItOrItsExpenses() = runTest {
        val id = draft()
        approve(id, pay, trip)
        val billUid = db.billDao().getById(id)!!.uid
        val uids = expenses(id).map { it.uid }.toSet() + billUid
        suspend fun versions() = db.entityVersionDao().getAll().filter { it.entityUid in uids }
            .groupingBy { it.entityUid }.eachCount()
        val before = versions()
        assertEquals(3, before.size)

        approve(id, pay, trip)

        assertEquals(before, versions())
        assertExpenses(id, pay, trip)
    }

    @Test
    fun aBillWithAPrivateMethodOrPurposeOnItOrOnOneExpenseStaysPrivate() = runTest {
        val inPrivate = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        val secretPay = db.paymentMethodDao().insert(
            PaymentMethodEntity(
                name = "Secret pay", type = PaymentMethodType.UPI, active = true, createdAt = 1, updatedAt = 1,
                isPrivate = true,
            ),
        )
        val secretTrip = db.purposeDao().insert(
            PurposeEntity(name = "Secret Trip", active = true, createdAt = 1, updatedAt = 1, isPrivate = true),
        )
        val id = draft()
        approve(id, pay, trip)
        repos.transactions().moveSpace(expenses(id).first().id, toPrivate = true)
        val bill = db.billDao().getById(id)!!
        // The private value is on the second expense; the move is asked for on the first.
        val (first, second) = expenses(id)
        val privateTransactions = repos.transactions(inPrivate)

        suspend fun assertNothingMoves(text: String) {
            val versions = db.entityVersionDao().getAll().size
            expectRefused(text) { privateTransactions.moveSpace(first.id, toPrivate = false) }
            assertTrue(db.billDao().getById(id)!!.isPrivate)
            assertTrue(expenses(id).all { it.isPrivate })
            assertEquals(versions, db.entityVersionDao().getAll().size)
        }
        val methodText = "This entry uses a private payment method (Secret pay). Change it first."
        val purposeText = "This entry uses a private purpose (Secret Trip). Change or clear it first."

        db.billDao().update(bill.copy(paymentMethodId = secretPay))
        assertNothingMoves(methodText)
        db.billDao().update(bill.copy(purposeId = secretTrip))
        assertNothingMoves(purposeText)
        db.billDao().update(bill)

        db.transactionDao().update(second.copy(paymentMethodId = secretPay))
        assertNothingMoves(methodText)
        db.transactionDao().update(second.copy(purposeId = secretTrip))
        assertNothingMoves(purposeText)
        db.transactionDao().update(second)

        // With the shared values back, the same move goes through.
        privateTransactions.moveSpace(first.id, toPrivate = false)
        assertTrue(expenses(id).none { it.isPrivate })
        assertExpenses(id, pay, trip)
    }
}

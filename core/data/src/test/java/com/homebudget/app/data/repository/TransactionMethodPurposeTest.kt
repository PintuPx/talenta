package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.ExecutionMode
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
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Payment method and purpose of an entry: pair rule, closed months, move, Undo (made-up data). */
@RunWith(AndroidJUnit4::class)
class TransactionMethodPurposeTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov10 = LocalDateTime.of(2026, 11, 10, 9, 30)
    private val november = YearMonth.of(2026, 11)
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    }

    private lateinit var db: AppDatabase
    private lateinit var accounts: AccountRepository
    private lateinit var txns: TransactionRepository
    private lateinit var methods: PaymentMethodRepository
    private lateinit var purposes: PurposeRepository
    private lateinit var locks: RoomMonthLockRepository
    private lateinit var recurring: RecurringRepository
    private var sbi = 0L
    private var bankB = 0L
    private var category = 0L
    private var incomeCategory = 0L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        accounts = AccountRepository(db, clock, writer, space, InMemoryDefaultAccountStore())
        txns = TransactionRepository(db, clock, writer, RoomExpenseFamilyRepository(db, clock, writer), space)
        methods = PaymentMethodRepository(db, clock, writer, space)
        purposes = PurposeRepository(db, clock, writer, space)
        locks = RoomMonthLockRepository(db, clock, writer)
        recurring = RecurringRepository(db, txns, clock, writer, space, locks)
        runBlocking {
            sbi = account("SBI Savings")
            bankB = account("Bank B Savings")
            val categories = db.categoryDao().getAll().filter { it.parentId == null }
            category = categories.first { it.kind == CategoryKind.EXPENSE }.id
            incomeCategory = categories.first { it.kind == CategoryKind.INCOME }.id
        }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun account(name: String) =
        accounts.save(Account(name = name, type = AccountType.SAVINGS, openingBalance = 1_000_000))

    private suspend fun method(name: String, vararg linked: Long) =
        methods.save(PaymentMethod(name = name, type = PaymentMethodType.UPI, accountIds = linked.toSet()))

    private suspend fun purpose(name: String) = (purposes.create(name) as PurposeCreate.Created).id

    private fun expense(
        accountId: Long = sbi,
        methodId: Long? = null,
        purposeId: Long? = null,
        amount: Long = 45_000,
    ) = Transaction(
        type = TransactionType.EXPENSE, amount = amount, accountId = accountId, categoryId = category,
        occurredAt = nov10, paymentMethodId = methodId, purposeId = purposeId,
    )

    private suspend fun stored(id: Long) = db.transactionDao().getById(id)!!

    private suspend fun balance(accountId: Long) = accounts.observeBalances().first().getValue(accountId)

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
    fun anExpenseByAMethodLowersOnlyItsAccountOnce() = runTest {
        val pay = method("Google Pay", sbi, bankB)

        val id = txns.save(expense(methodId = pay))

        assertEquals(pay, txns.get(id)!!.paymentMethodId)
        assertEquals(955_000L, balance(sbi))
        assertEquals(1_000_000L, balance(bankB))
    }

    @Test
    fun changingOnlyTheMethodChangesNoBalanceOrOtherField() = runTest {
        val app = method("UPI app X", bankB)
        val id = txns.save(expense(accountId = bankB, amount = 65_000))
        val before = txns.get(id)!!

        txns.save(before.copy(paymentMethodId = app))

        assertEquals(935_000L, balance(bankB))
        val after = txns.get(id)!!
        assertEquals(before.copy(paymentMethodId = app, updatedAt = after.updatedAt), after)
    }

    @Test
    fun changingOnlyThePurposeChangesNoAmountAccountCategoryDateForShareOrBalance() = runTest {
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val person = RoomExpenseFamilyRepository(db, clock, writer).addPerson("Fake Person A")
        val trip = purpose("Munnar Trip")
        val other = purpose("Fake Trip")
        val id = txns.save(expense(amount = 65_000), memberUids = setOf(person))
        val before = txns.get(id)!!
        val shares = txns.memberShares(id)
        assertEquals(listOf(person to 65_000L), shares.map { it.personUid to it.amount })

        // Set, change and clear.
        for (purposeId in listOf(trip, other, null)) {
            txns.save(txns.get(id)!!.copy(purposeId = purposeId), memberUids = setOf(person))

            val after = txns.get(id)!!
            assertEquals(before.copy(purposeId = purposeId, updatedAt = after.updatedAt), after)
            assertEquals(shares, txns.memberShares(id))
            assertEquals(935_000L, balance(sbi))
            assertEquals(1_000_000L, balance(bankB))
        }
    }

    @Test
    fun incomeAndTransferNeverKeepAMethodOrPurpose() = runTest {
        val pay = method("Google Pay", sbi)
        val trip = purpose("Munnar Trip")

        val income = txns.save(
            expense(methodId = pay, purposeId = trip).copy(type = TransactionType.INCOME, categoryId = incomeCategory),
        )
        val transfer = txns.save(
            expense(methodId = pay, purposeId = trip)
                .copy(type = TransactionType.TRANSFER, categoryId = null, toAccountId = bankB),
        )

        for (id in listOf(income, transfer)) {
            assertNull(stored(id).paymentMethodId)
            assertNull(stored(id).purposeId)
        }
    }

    @Test
    fun aNewOrChangedPairMustBeActiveAndLinked() = runTest {
        val onB = method("UPI app X", bankB)
        val off = method("Old card", sbi)
        methods.setActive(off, false)
        val oldTrip = purpose("Old Trip")
        purposes.setActive(oldTrip, false)

        expectRefused("isn't linked to SBI Savings") { txns.save(expense(methodId = onB)) }
        expectRefused("payment method is inactive") { txns.save(expense(methodId = off)) }
        expectRefused("purpose is inactive") { txns.save(expense(purposeId = oldTrip)) }
        assertTrue(txns.observeAll().first().isEmpty())

        val id = txns.save(expense())
        expectRefused("inactive") { txns.save(txns.get(id)!!.copy(paymentMethodId = off)) }
        expectRefused("isn't linked") { txns.save(txns.get(id)!!.copy(paymentMethodId = onB)) }
    }

    @Test
    fun aMethodOrPurposeOfTheOtherSpaceIsRefused() = runTest {
        spaceState.value = Space.PRIVATE
        val secretBank = account("Secret bank")
        val secretPay = method("Secret pay", secretBank)
        val secretTrip = purpose("Secret Trip")
        spaceState.value = Space.SHARED

        expectRefused("no longer exists") { txns.save(expense(methodId = secretPay)) }
        expectRefused("no longer exists") { txns.save(expense(purposeId = secretTrip)) }
    }

    @Test
    fun storedValuesStaySaveableWhenInactiveOrUnlinked() = runTest {
        val pay = method("Google Pay", sbi)
        val trip = purpose("Munnar Trip")
        val id = txns.save(expense(methodId = pay, purposeId = trip))
        methods.save(PaymentMethod(id = pay, name = "Google Pay", type = PaymentMethodType.UPI, accountIds = setOf(bankB)))
        methods.setActive(pay, false)
        purposes.setActive(trip, false)

        txns.save(txns.get(id)!!.copy(note = "Fake note"))

        assertEquals(pay, stored(id).paymentMethodId)
        assertEquals(trip, stored(id).purposeId)
        // The same method on another account needs the link; it may be inactive.
        val third = account("Bank C Savings")
        expectRefused("isn't linked") { txns.save(txns.get(id)!!.copy(accountId = third)) }
        txns.save(txns.get(id)!!.copy(accountId = bankB))
        assertEquals(bankB, stored(id).accountId)
    }

    @Test
    fun aClosedMonthRefusesSetChangeAndClear() = runTest {
        val pay = method("Google Pay", sbi)
        val other = method("UPI app X", sbi)
        val trip = purpose("Munnar Trip")
        val bare = txns.save(expense())
        val full = txns.save(expense(methodId = pay, purposeId = trip))
        locks.close(november)

        expectRefused("closed") { txns.save(txns.get(bare)!!.copy(paymentMethodId = pay)) }
        expectRefused("closed") { txns.save(txns.get(bare)!!.copy(purposeId = trip)) }
        expectRefused("closed") { txns.save(txns.get(full)!!.copy(paymentMethodId = other)) }
        expectRefused("closed") { txns.save(txns.get(full)!!.copy(paymentMethodId = null, purposeId = null)) }
        assertNull(stored(bare).paymentMethodId)
        assertEquals(pay, stored(full).paymentMethodId)
        assertEquals(trip, stored(full).purposeId)
    }

    @Test
    fun undoOfADeleteKeepsBothAlsoWhenInactive() = runTest {
        val pay = method("Google Pay", sbi)
        val trip = purpose("Munnar Trip")
        val removed = txns.delete(txns.save(expense(methodId = pay, purposeId = trip)))!!
        methods.setActive(pay, false)
        purposes.setActive(trip, false)

        txns.restore(removed)

        assertEquals(pay, stored(removed.id).paymentMethodId)
        assertEquals(trip, stored(removed.id).purposeId)
    }

    @Test
    fun undoIsRefusedWhenTheMethodNoLongerExists() = runTest {
        val pay = method("Google Pay", sbi)
        val removed = txns.delete(txns.save(expense(methodId = pay)))!!
        // Not possible through the repository (History keeps a used method); made directly.
        db.paymentMethodDao().deleteLinksForMethod(pay)
        db.paymentMethodDao().delete(pay)

        expectRefused("Payment method no longer exists") { txns.restore(removed) }
        assertTrue(txns.observeAll().first().isEmpty())
    }

    @Test
    fun movingToSharedRefusesAPrivatePurpose() = runTest {
        val id = txns.save(expense())
        txns.moveSpace(id, toPrivate = true)
        spaceState.value = Space.PRIVATE
        val secretBank = account("Secret bank")
        val secretTrip = purpose("Secret Trip")
        txns.save(txns.get(id)!!.copy(accountId = secretBank, purposeId = secretTrip))
        // Back on a shared account, so only the purpose stands in the way (made directly).
        db.transactionDao().update(stored(id).copy(accountId = sbi))

        expectRefused("This entry uses a private purpose (Secret Trip). Change or clear it first.") {
            txns.moveSpace(id, toPrivate = false)
        }
        assertTrue(stored(id).isPrivate)
    }

    @Test
    fun movingToSharedRefusesAPrivateMethod() = runTest {
        val id = txns.save(expense())
        txns.moveSpace(id, toPrivate = true)
        spaceState.value = Space.PRIVATE
        val secretPay = method("Secret pay", account("Secret bank"))
        db.transactionDao().update(stored(id).copy(paymentMethodId = secretPay))

        expectRefused("This entry uses a private payment method (Secret pay). Change it first.") {
            txns.moveSpace(id, toPrivate = false)
        }
        assertTrue(stored(id).isPrivate)
    }

    @Test
    fun anEntryMovedToPrivateKeepsItsSharedAccountMethodAndPurpose() = runTest {
        val pay = method("Google Pay", sbi)
        val trip = purpose("Munnar Trip")
        val id = txns.save(expense(methodId = pay, purposeId = trip))
        txns.moveSpace(id, toPrivate = true)
        spaceState.value = Space.PRIVATE

        txns.save(txns.get(id)!!.copy(note = "Fake note"))

        assertEquals("Fake note", stored(id).note)
        assertEquals(sbi, stored(id).accountId)
        assertEquals(pay, stored(id).paymentMethodId)
        assertEquals(trip, stored(id).purposeId)
    }

    @Test
    fun aMovedEntryOnASharedAccountTakesNoMethodOfAnotherAccount() = runTest {
        val id = txns.save(expense())
        txns.moveSpace(id, toPrivate = true)
        spaceState.value = Space.PRIVATE
        val secretPay = method("Secret pay", account("Secret bank"))

        expectRefused("This payment method isn't linked to SBI Savings. Choose another one.") {
            txns.save(txns.get(id)!!.copy(paymentMethodId = secretPay))
        }
        assertNull(stored(id).paymentMethodId)
    }

    @Test
    fun anEntryMovedToPrivateKeepsItsSharedPurpose() = runTest {
        val trip = purpose("Munnar Trip")
        val id = txns.save(expense(purposeId = trip))
        txns.moveSpace(id, toPrivate = true)
        spaceState.value = Space.PRIVATE

        txns.save(txns.get(id)!!.copy(accountId = account("Secret bank"), note = "Fake note"))

        assertEquals(trip, stored(id).purposeId)
    }

    @Test
    fun anEntryOfARepeatingRuleHasNoneAndOneCanBeSetLater() = runTest {
        val rule = db.insertRuleRows(listOf(sbi), category).rule
        val pay = defaultMethod("Google Pay", sbi)
        val trip = purpose("Munnar Trip")

        // Nothing chosen on the raise: the account's default method is not filled in.
        val id = recurring.saveForCycle(expense(), rule.id, 0)

        assertNull(stored(id).paymentMethodId)
        assertNull(stored(id).purposeId)
        txns.save(txns.get(id)!!.copy(paymentMethodId = pay))
        assertEquals(pay, stored(id).paymentMethodId)
        assertEquals(rule.id, stored(id).recurringId)

        // What is chosen on the raise is kept (spec 3.5).
        val chosen = recurring.saveForCycle(expense(methodId = pay, purposeId = trip), rule.id, 1)
        assertEquals(pay, stored(chosen).paymentMethodId)
        assertEquals(trip, stored(chosen).purposeId)
    }

    @Test
    fun anAutomaticallyAddedEntryHasNeitherValue() = runTest {
        val rule = db.insertRuleRows(listOf(sbi), category).rule
        db.recurringDao().update(rule.copy(executionMode = ExecutionMode.AUTO))
        defaultMethod("Google Pay", sbi)
        purpose("Munnar Trip")

        assertEquals(1, recurring.postDue(LocalDate.of(2026, 11, 20)).posted)

        val added = txns.observeAll().first().single()
        assertEquals(rule.id, added.recurringId)
        assertEquals(5_000L, added.amount)
        assertNull(added.paymentMethodId)
        assertNull(added.purposeId)
    }

    @Test
    fun anExpenseWithItemLinesKeepsBothOnSaveAndEdit() = runTest {
        val pay = method("Google Pay", sbi)
        val trip = purpose("Munnar Trip")
        val second = db.categoryDao().getAll()
            .filter { it.parentId == null && it.kind == CategoryKind.EXPENSE }[1].id
        val lines = listOf(
            ExpenseLine(item = "Fake Tomato", categoryId = category, amount = 20_000),
            ExpenseLine(item = "Fake Milk", categoryId = second, amount = 25_000),
        )

        val id = txns.save(expense(methodId = pay, purposeId = trip).copy(categoryId = null, lines = lines))

        assertEquals(pay, stored(id).paymentMethodId)
        assertEquals(trip, stored(id).purposeId)

        val saved = txns.get(id)!!
        txns.save(saved.copy(lines = saved.lines.map { it.copy(item = "${it.item} edited") }))

        val after = txns.get(id)!!
        assertEquals(listOf("Fake Tomato edited", "Fake Milk edited"), after.lines.map { it.item })
        assertEquals(pay, after.paymentMethodId)
        assertEquals(trip, after.purposeId)
        assertEquals(955_000L, balance(sbi))
    }

    private suspend fun defaultMethod(name: String, account: Long) = methods.save(
        PaymentMethod(
            name = name, type = PaymentMethodType.UPI,
            accountIds = setOf(account), defaultAccountIds = setOf(account),
        ),
    )
}

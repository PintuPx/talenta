package com.homebudget.app.data.bill

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.backup.BackupValidator
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** A bill moved to private with its expenses keeps the shared account it was paid from. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class PrivateBillSharedAccountTest {

    @get:Rule val tmp = TemporaryFolder()
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var images: BillImageStore
    private lateinit var bills: BillRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var accounts: AccountRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)

    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    }
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        images = BillImageStore(context)
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        bills = BillRepository(db, clock, images, noOcr, writer, family, space)
        transactions = TransactionRepository(db, clock, writer, family, space)
        accounts = AccountRepository(db, clock, writer, space)
    }

    @After
    fun tearDown() {
        db.close()
        dsScope.cancel()
    }

    private suspend fun cat(name: String) = repos.categories().observeCategories().first().first { it.name == name }.id
    private suspend fun cashId() = accounts.observeAccountsInSpace(Space.SHARED).first().first().id

    private suspend fun lines() = listOf(
        BillItem(position = 0, description = "Veggie", amount = 4_000, categoryId = cat("Vegetables"), included = true),
        BillItem(position = 1, description = "Milk", amount = 5_600, categoryId = cat("Dairy & Eggs"), included = true),
    )

    /** A shared bill paid from the shared Cash account, moved to private with its expenses; Private mode stays on. */
    private suspend fun movedBill(): Long {
        val id = bills.createDraft(null, cashId())
        bills.approve(bills.get(id)!!.copy(merchant = "Fake Mart", billDate = nov18), lines())
        transactions.moveSpace(db.transactionDao().getForBill(id).first().id, toPrivate = true)
        spaceState.value = Space.PRIVATE
        return id
    }

    private suspend fun assertPaidFrom(accountId: Long, billId: Long, expenses: Int) {
        val bill = db.billDao().getById(billId)!!
        assertEquals(accountId, bill.accountId)
        assertTrue(bill.isPrivate)
        val rows = db.transactionDao().getForBill(billId)
        assertEquals(expenses, rows.size)
        assertTrue(rows.all { it.accountId == accountId && it.isPrivate })
    }

    @Test
    fun approvingAMovedBillAgainKeepsItsSharedAccount() = runTest {
        val id = movedBill()

        bills.approve(bills.get(id)!!.copy(merchant = "New Mart"), bills.items(id))

        assertPaidFrom(cashId(), id, 2)
        assertEquals("New Mart", bills.get(id)!!.merchant)
    }

    @Test
    fun aNewGroupOnAMovedBillGetsAnExpenseOnTheSameSharedAccount() = runTest {
        val id = movedBill()
        val dining = cat("Dining")

        bills.approve(
            bills.get(id)!!,
            bills.items(id).map { if (it.description == "Milk") it.copy(categoryId = dining) else it },
        )

        assertPaidFrom(cashId(), id, 2)
        assertTrue(db.transactionDao().getForBill(id).any { it.categoryId == dining })
    }

    @Test
    fun aMovedBillWhoseExpensesWereDeletedCanBeAddedAgain() = runTest {
        val id = movedBill()
        db.transactionDao().getForBill(id).forEach { transactions.delete(it.id) }

        bills.approve(bills.get(id)!!, bills.items(id))

        assertPaidFrom(cashId(), id, 2)
    }

    private suspend fun assertRefused(block: suspend () -> Unit) {
        val before = listOf(db.billDao().getAll(), db.billDao().getAllItems(), db.transactionDao().getAll())
        val refused = runCatching { block() }.exceptionOrNull()
        assertTrue("expected a refusal, got $refused", refused is IntegrityException)
        assertEquals(before, listOf(db.billDao().getAll(), db.billDao().getAllItems(), db.transactionDao().getAll()))
    }

    @Test
    fun aMovedBillCannotTakeAnotherSharedAccount() = runTest {
        val other = accounts.save(Account(name = "Fake Other", type = AccountType.CASH))
        val id = movedBill()

        assertRefused { bills.approve(bills.get(id)!!.copy(accountId = other), bills.items(id)) }
    }

    @Test
    fun aSharedAccountCannotComeBackOnceAPrivateOneWasSaved() = runTest {
        val id = movedBill()
        val cash = cashId()
        val wallet = accounts.save(Account(name = "Fake Wallet", type = AccountType.CASH))
        bills.approve(bills.get(id)!!.copy(accountId = wallet), bills.items(id))
        assertPaidFrom(wallet, id, 2)

        assertRefused { bills.approve(bills.get(id)!!.copy(accountId = cash), bills.items(id)) }
    }

    @Test
    fun aNewPrivateBillRefusesASharedAccount() = runTest {
        val cash = cashId()
        spaceState.value = Space.PRIVATE
        assertRefused { bills.createDraft(null, cash) }
        val id = bills.createDraft(null, null)

        assertRefused { bills.approve(bills.get(id)!!.copy(merchant = "Fake Mart", accountId = cash), lines()) }
    }

    @Test
    fun aSharedBillRefusesAPrivateAccount() = runTest {
        val cash = cashId()
        spaceState.value = Space.PRIVATE
        val wallet = accounts.save(Account(name = "Fake Wallet", type = AccountType.CASH))
        spaceState.value = Space.SHARED
        val id = bills.createDraft(null, cash)

        assertRefused { bills.approve(bills.get(id)!!.copy(merchant = "Fake Mart", accountId = wallet), lines()) }
    }

    @Test
    fun changePastEntriesAndItsUndoKeepTheSharedAccount() = runTest {
        val id = movedBill()

        val change = bills.changePastCategories("Veggie", cat("Dining"))
        assertEquals(1, change.changedEntries)
        assertPaidFrom(cashId(), id, 2)

        bills.undoPastCategoryChange(change.writeResult.bulkId)
        assertPaidFrom(cashId(), id, 2)
    }

    @Test
    fun theBackupOfAPrivateBillOnASharedAccountIsValid() = runTest {
        movedBill()
        val storage = object : BackupStorage {
            override suspend fun write(target: String, bytes: ByteArray) = Unit
            override suspend fun read(source: String): ByteArray = ByteArray(0)
            override suspend fun delete(target: String) = Unit
        }
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })

        val snapshot = repos.backup(storage, settings, images).createSnapshot()

        assertEquals(null, BackupValidator.validate(snapshot))
    }
}

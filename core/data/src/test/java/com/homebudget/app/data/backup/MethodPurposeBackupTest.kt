package com.homebudget.app.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.InMemoryPreferences
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.data.repository.PurposeRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Payment methods and purposes made through the repositories, over export and restore. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class MethodPurposeBackupTest {

    private class MemoryStorage : BackupStorage {
        val files = HashMap<String, ByteArray>()
        override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
        override suspend fun read(source: String): ByteArray = files.getValue(source)
        override suspend fun delete(target: String) { files.remove(target) }
    }

    private val clock: Clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val storage = MemoryStorage()
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    }

    private lateinit var context: Context
    private lateinit var source: AppDatabase
    private lateinit var target: AppDatabase
    private lateinit var images: BillImageStore
    private lateinit var settings: SettingsRepository
    private lateinit var writer: VersionedWriter
    private lateinit var accounts: AccountRepository
    private lateinit var methods: PaymentMethodRepository
    private lateinit var purposes: PurposeRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var bills: BillRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        source = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        target = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        images = BillImageStore(context)
        settings = SettingsRepository(InMemoryPreferences())
        writer = VersionedWriter(source, clock, identity, space, SnapshotJsonCodec(source))
        val family = RoomExpenseFamilyRepository(source, clock, writer)
        val noOcr = object : BillTextRecognizer {
            override suspend fun recognize(image: File): List<OcrLine> = emptyList()
        }
        accounts = AccountRepository(source, clock, writer, space)
        methods = PaymentMethodRepository(source, clock, writer, space)
        purposes = PurposeRepository(source, clock, writer, space)
        transactions = TransactionRepository(source, clock, writer, family, space)
        bills = BillRepository(source, clock, images, noOcr, writer, family, space)
    }

    @After
    fun tearDown() {
        source.close()
        target.close()
    }

    private suspend fun account(name: String, type: AccountType) = accounts.save(Account(name = name, type = type))

    private suspend fun method(name: String, type: PaymentMethodType, linked: Set<Long>, defaults: Set<Long> = emptySet()) =
        methods.save(PaymentMethod(name = name, type = type, accountIds = linked, defaultAccountIds = defaults))

    private suspend fun purpose(name: String) = (purposes.create(name) as PurposeCreate.Created).id

    private suspend fun expense(account: Long, amount: Long, category: Long, method: Long, purpose: Long) = transactions.save(
        Transaction(
            type = TransactionType.EXPENSE, amount = amount, accountId = account, categoryId = category,
            occurredAt = LocalDateTime.of(2026, 11, 18, 12, 0), paymentMethodId = method, purposeId = purpose,
        ),
    )

    private suspend fun filledBill(account: Long, category: Long) =
        bills.createDraft(null, account).let { id ->
            bills.get(id)!!.copy(merchant = "Fake Mart", billDate = LocalDateTime.of(2026, 11, 18, 19, 5)) to
                listOf(BillItem(position = 0, description = "Fake Milk", amount = 2_500, categoryId = category))
        }

    private suspend fun dump(db: AppDatabase): Map<String, List<Any>> = mapOf(
        "accounts" to db.accountDao().getAll().sortedBy { it.id },
        "methods" to db.paymentMethodDao().getAll().sortedBy { it.id },
        "links" to db.paymentMethodDao().getAllLinks().sortedBy { it.id },
        "purposes" to db.purposeDao().getAll().sortedBy { it.id },
        "transactions" to db.transactionDao().getAll().sortedBy { it.id },
        "bills" to db.billDao().getAll().sortedBy { it.id },
        "billItems" to db.billDao().getAllItems().sortedBy { it.id },
        "versions" to db.entityVersionDao().getAll().sortedBy { it.id },
    )

    @Test
    fun methodsAndPurposesOfBothSpacesSurviveExportAndRestoreIntoAnEmptyDatabase() = runTest {
        val category = source.categoryDao().getAll().first { it.name == "Vegetables" }.id

        val bank = account("Fake Bank", AccountType.SAVINGS)
        val wallet = account("Fake Wallet", AccountType.OTHER)
        val upi = method("UPI app X", PaymentMethodType.UPI, linked = setOf(bank, wallet), defaults = setOf(bank, wallet))
        val card = method("Card Y", PaymentMethodType.CARD, linked = setOf(bank))
        val old = method("Old transfer", PaymentMethodType.NET_BANKING, linked = setOf(bank))
        val trip = purpose("Fake Trip")
        val oldPlan = purpose("Old plan")
        val tripExpense = expense(bank, 65_000, category, upi, trip)
        val oldExpense = expense(bank, 1_200, category, old, oldPlan)
        val (sharedDraft, sharedLines) = filledBill(bank, category)
        bills.approve(sharedDraft.copy(paymentMethodId = card, purposeId = trip), sharedLines)
        methods.setActive(old, false)
        purposes.setActive(oldPlan, false)

        spaceState.value = Space.PRIVATE
        val own = account("Fake Own Bank", AccountType.SAVINGS)
        val ownPay = method("Own pay", PaymentMethodType.WALLET_APP, linked = setOf(own), defaults = setOf(own))
        val ownTrip = purpose("Fake Trip")
        val ownExpense = expense(own, 1_500, category, ownPay, ownTrip)
        val (ownDraft, ownLines) = filledBill(own, category)
        bills.saveDraft(ownDraft.copy(paymentMethodId = ownPay, purposeId = ownTrip), ownLines)
        spaceState.value = Space.SHARED

        val before = dump(source)
        val sourceBackup = TestRepositories(source, clock).backup(storage, settings, images)
        val saved = sourceBackup.exportTo("methods")
        assertTrue(saved.toString(), saved is ExportResult.Saved)
        val decoded = sourceBackup.inspect("methods")
        assertTrue(decoded.toString(), decoded is BackupDecodeResult.Valid)

        val restored = TestRepositories(target, clock)
        restored.backup(storage, settings, images).restore((decoded as BackupDecodeResult.Valid).file)

        val after = dump(target)
        before.forEach { (table, rows) -> assertEquals("table $table", rows, after.getValue(table)) }

        val targetMethods = restored.paymentMethods(space)
        val targetPurposes = restored.purposes(space)
        val shared = targetMethods.observeMethods().first().associateBy { it.id }
        assertEquals(setOf(upi, card, old), shared.keys)
        assertEquals(setOf(bank, wallet), shared.getValue(upi).accountIds)
        assertEquals(setOf(bank, wallet), shared.getValue(upi).defaultAccountIds)
        assertEquals(emptySet<Long>(), shared.getValue(card).defaultAccountIds)
        assertEquals(listOf(true, true, false), listOf(upi, card, old).map { shared.getValue(it).active })
        assertEquals(
            mapOf(trip to true, oldPlan to false),
            targetPurposes.observePurposes().first().associate { it.id to it.active },
        )

        val entries = target.transactionDao().getAll().associateBy { it.id }
        assertEquals(upi to trip, entries.getValue(tripExpense).let { it.paymentMethodId to it.purposeId })
        assertEquals(old to oldPlan, entries.getValue(oldExpense).let { it.paymentMethodId to it.purposeId })
        assertEquals(ownPay to ownTrip, entries.getValue(ownExpense).let { it.paymentMethodId to it.purposeId })
        assertTrue(entries.getValue(ownExpense).isPrivate)
        val billRows = target.billDao().getAll().associateBy { it.id }
        assertEquals(card to trip, billRows.getValue(sharedDraft.id).let { it.paymentMethodId to it.purposeId })
        assertEquals(ownPay to ownTrip, billRows.getValue(ownDraft.id).let { it.paymentMethodId to it.purposeId })
        assertTrue(billRows.getValue(ownDraft.id).isPrivate)
        assertEquals(
            listOf(card to trip),
            entries.values.filter { it.billId == sharedDraft.id }.map { it.paymentMethodId to it.purposeId },
        )

        spaceState.value = Space.PRIVATE
        val ownMethod = targetMethods.observeMethods().first().single()
        assertEquals(ownPay, ownMethod.id)
        assertEquals(setOf(own), ownMethod.accountIds)
        assertEquals(setOf(own), ownMethod.defaultAccountIds)
        assertEquals(listOf(ownTrip), targetPurposes.observePurposes().first().map { it.id })
    }
}

package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.report.PurchaseSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Purchased lines (Item prices): quantity, unit and where each line came from, and the space it belongs to. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class PurchaseRepositoryQuantityTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val recognizer = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }
    private lateinit var db: AppDatabase
    private lateinit var bills: BillRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var accounts: AccountRepository
    private lateinit var categories: CategoryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        bills = BillRepository(db, clock, BillImageStore(context), recognizer, writer, family, space)
        transactions = TransactionRepository(db, clock, writer, family, space)
        accounts = AccountRepository(db, clock, writer, space, com.homebudget.app.data.settings.InMemoryDefaultAccountStore())
        categories = CategoryRepository(db, clock, writer, space)
    }

    @After
    fun tearDown() = db.close()

    /** One approved bill line and one expense line in the current space; returns (bill id, expense id). */
    private suspend fun seed(tag: String, billQuantity: Long, expenseQuantity: Long): Pair<Long, Long> {
        val account = accounts.save(Account(name = "Wallet $tag", type = AccountType.CASH))
        val group = categories.save(Category(name = "Food $tag", kind = CategoryKind.EXPENSE, iconKey = "other", colorArgb = 0xFF336699))
        val billId = bills.createDraft(null, account)
        bills.approve(
            bills.get(billId)!!.copy(merchant = "Fresh Mart $tag", billDate = LocalDateTime.of(2026, 11, 18, 19, 5), total = 9_600),
            listOf(BillItem(position = 0, description = "Sugar $tag", amount = 9_600, categoryId = group, quantityMilli = billQuantity, unit = "KG")),
        )
        val expenseId = transactions.save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 8_250, accountId = account, categoryId = null,
                occurredAt = LocalDateTime.of(2026, 11, 19, 9, 0), payee = "Corner Shop $tag",
                lines = listOf(ExpenseLine(item = "Rice $tag", categoryId = group, amount = 8_250, quantityMilli = expenseQuantity, unit = "PCS")),
            ),
        )
        return billId to expenseId
    }

    @Test
    fun purchasedLinesCarryQuantityUnitAndWhereTheyCameFrom() = runTest {
        val (billId, expenseId) = seed("A", billQuantity = 2_000, expenseQuantity = 5_000)

        val lines = PurchaseRepository(db, space).observePurchasedLines().first()

        val sugar = lines.first { it.description == "Sugar A" }
        assertEquals(2_000L, sugar.quantityMilli)
        assertEquals("KG", sugar.unit)
        assertEquals(PurchaseSource.Bill(billId), sugar.source)
        assertEquals(9_600L, sugar.amount)

        val rice = lines.first { it.description == "Rice A" }
        assertEquals(5_000L, rice.quantityMilli)
        assertEquals("PCS", rice.unit)
        assertEquals(PurchaseSource.Expense(expenseId), rice.source)
    }

    @Test
    fun aLineWithoutAQuantityHasNone() = runTest {
        val account = accounts.save(Account(name = "Wallet", type = AccountType.CASH))
        val group = categories.save(Category(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "other", colorArgb = 0xFF336699))
        val id = transactions.save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 3_000, accountId = account, categoryId = null,
                occurredAt = LocalDateTime.of(2026, 11, 19, 9, 0),
                lines = listOf(ExpenseLine(item = "Milk", categoryId = group, amount = 3_000)),
            ),
        )

        val milk = PurchaseRepository(db, space).observePurchasedLines().first().single()
        assertNull(milk.quantityMilli)
        assertNull(milk.unit)
        assertEquals(PurchaseSource.Expense(id), milk.source)
    }

    @Test
    fun theOtherSpacesLinesAreLeftOut() = runTest {
        seed("shared", billQuantity = 1_000, expenseQuantity = 1_000)
        spaceState.value = Space.PRIVATE
        seed("mine", billQuantity = 3_000, expenseQuantity = 4_000)
        val purchases = PurchaseRepository(db, space)

        val mine = purchases.observePurchasedLines().first()
        assertEquals(setOf("Sugar mine", "Rice mine"), mine.map { it.description }.toSet())

        spaceState.value = Space.SHARED
        val shared = purchases.observePurchasedLines().first()
        assertEquals(setOf("Sugar shared", "Rice shared"), shared.map { it.description }.toSet())
    }
}

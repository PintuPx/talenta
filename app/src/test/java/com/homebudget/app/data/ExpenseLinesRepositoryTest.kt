package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.TransactionFilter
import com.homebudget.app.data.repository.RoomAdminReviewRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.RecurringRule
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

/** Add items (schema v6): an expense with item lines is stored, edited, deleted, restored and refused correctly. */
@RunWith(AndroidJUnit4::class)
class ExpenseLinesRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var accounts: AccountRepository
    private lateinit var categories: CategoryRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var bills: BillRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov10 = LocalDateTime.of(2026, 11, 10, 9, 0)

    private val noRecognizer = object : BillTextRecognizer {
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
        accounts = repos.accounts()
        categories = repos.categories()
        transactions = repos.transactions()
        bills = BillRepository(db, clock, BillImageStore(context), noRecognizer, repos.writer, repos.expenseFamily)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun cat(name: String) = categories.observeCategories().first().first { it.name == name }.id
    private suspend fun cashId() = accounts.observeAccounts().first().first().id

    private fun line(item: String, categoryId: Long, amount: Long, uid: String = java.util.UUID.randomUUID().toString()) =
        ExpenseLine(item = item, categoryId = categoryId, amount = amount, uid = uid)

    private suspend fun withLines(vararg lines: ExpenseLine, total: Long = lines.sumOf { it.amount }) = Transaction(
        type = TransactionType.EXPENSE, amount = total, accountId = cashId(), categoryId = null,
        occurredAt = nov10, lines = lines.toList(),
    )

    private suspend fun expectRefused(message: String? = null, block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            if (message != null) assertEquals(message, e.message)
        }
        assertTrue(transactions.observeAll().first().isEmpty())
        assertTrue(db.expenseLineDao().getAll().isEmpty())
    }

    // --- Save and read ---

    @Test
    fun `an expense with two lines in two groups is stored with its lines in order`() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val id = transactions.save(withLines(line("Tomato", veg, 4_050), line("Milk", dairy, 6_025)))

        val entity = db.transactionDao().getByIdInSpace(id, false)!!
        assertNull(entity.categoryId)
        assertEquals(10_075L, entity.amount)
        val rows = db.expenseLineDao().getForTransaction(id)
        assertEquals(listOf(0, 1), rows.map { it.position })
        assertEquals(listOf("Tomato", "Milk"), rows.map { it.item })
        assertEquals(listOf(4_050L, 6_025L), rows.map { it.amount })
        assertEquals(listOf(veg, dairy), rows.map { it.categoryId })

        val loaded = transactions.get(id)!!
        assertNull(loaded.categoryId)
        assertEquals(listOf("Tomato", "Milk"), loaded.lines.map { it.item })
        assertEquals(listOf(4_050L, 6_025L), loaded.lines.map { it.amount })
        assertEquals(rows.map { it.uid }, loaded.lines.map { it.uid })
    }

    @Test
    fun `line text is trimmed and quantity and unit are stored`() = runTest {
        val veg = cat("Vegetables")
        val l = ExpenseLine(item = "  Rice  ", categoryId = veg, amount = 5_000, quantityMilli = 2_500, unit = " KG ")
        val id = transactions.save(withLines(l))
        val stored = transactions.get(id)!!.lines.single()
        assertEquals("Rice", stored.item)
        assertEquals(2_500L, stored.quantityMilli)
        assertEquals("KG", stored.unit)
    }

    // --- Edit ---

    @Test
    fun `editing lines keeps the id of an unchanged uid, drops a removed line and gives a new line a new id`() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val dining = cat("Dining")
        val id = transactions.save(withLines(line("Tomato", veg, 4_000), line("Milk", dairy, 6_000), line("Curd", dairy, 2_000)))
        val before = transactions.get(id)!!
        val tomato = before.lines[0]
        val milk = before.lines[1]
        val curd = before.lines[2]

        val edited = tomato.copy(amount = 4_500)
        val added = line("Snack", dining, 1_500)
        // Milk is removed; Curd is unchanged; total = 4_500 + 2_000 + 1_500
        transactions.save(before.copy(amount = 8_000, lines = listOf(edited, curd, added)))

        val after = transactions.get(id)!!
        assertEquals(8_000L, after.amount)
        assertEquals(listOf("Tomato", "Curd", "Snack"), after.lines.map { it.item })
        assertEquals(listOf(4_500L, 2_000L, 1_500L), after.lines.map { it.amount })
        assertEquals(tomato.id, after.lines[0].id)
        assertEquals(curd.id, after.lines[1].id)
        assertEquals(tomato.uid, after.lines[0].uid)
        assertFalse(after.lines.any { it.id == milk.id })
        assertTrue(after.lines[2].id != 0L)
        assertFalse(after.lines[2].id in setOf(tomato.id, milk.id, curd.id))
        assertEquals(listOf(0, 1, 2), db.expenseLineDao().getForTransaction(id).map { it.position })
        assertEquals(3, db.expenseLineDao().getAll().size)
    }

    @Test
    fun `a line copied with a uid used by another expense gets a fresh uid and the original is untouched`() = runTest {
        val veg = cat("Vegetables")
        val firstId = transactions.save(withLines(line("Tomato", veg, 4_000)))
        val original = transactions.get(firstId)!!.lines.single()

        // Duplicate: same line (same uid) saved on a new expense.
        val copyId = transactions.save(withLines(original.copy(id = 0)))

        val copy = transactions.get(copyId)!!.lines.single()
        assertNotEquals(original.uid, copy.uid)
        assertNotEquals(original.id, copy.id)
        val stillOriginal = transactions.get(firstId)!!.lines.single()
        assertEquals(original, stillOriginal)
        assertEquals(2, db.expenseLineDao().getAll().size)
    }

    @Test
    fun `a line may keep an inactive group it already used when the entry is edited`() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val id = transactions.save(withLines(line("Tomato", veg, 4_000), line("Milk", dairy, 6_000)))
        categories.setActive(veg, false)

        val before = transactions.get(id)!!
        transactions.save(before.copy(amount = 11_000, lines = listOf(before.lines[0].copy(amount = 5_000), before.lines[1])))

        assertEquals(listOf(5_000L, 6_000L), transactions.get(id)!!.lines.map { it.amount })
    }

    @Test
    fun `a new line cannot start using an inactive group on edit`() = runTest {
        val veg = cat("Vegetables")
        val dining = cat("Dining")
        val id = transactions.save(withLines(line("Tomato", veg, 4_000)))
        categories.setActive(dining, false)
        val before = transactions.get(id)!!

        try {
            transactions.save(before.copy(amount = 5_000, lines = before.lines + line("Snack", dining, 1_000)))
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals("This category is no longer used", e.message)
        }
        assertEquals(1, transactions.get(id)!!.lines.size)
        assertEquals(4_000L, transactions.get(id)!!.amount)
    }

    // --- Refusals ---

    @Test
    fun `both a group and lines is refused`() = runTest {
        val veg = cat("Vegetables")
        expectRefused("An expense with items has no group of its own") {
            transactions.save(withLines(line("Tomato", veg, 4_000)).copy(categoryId = veg))
        }
    }

    @Test
    fun `lines that are one paisa off the amount are refused`() = runTest {
        val veg = cat("Vegetables")
        expectRefused("The items don't add up to the amount") {
            transactions.save(withLines(line("Tomato", veg, 4_000), line("Onion", veg, 1_000), total = 5_001))
        }
        expectRefused("The items don't add up to the amount") {
            transactions.save(withLines(line("Tomato", veg, 4_000), line("Onion", veg, 1_000), total = 4_999))
        }
    }

    @Test
    fun `a line amount of zero is refused`() = runTest {
        val veg = cat("Vegetables")
        expectRefused("Each item must have an amount") {
            transactions.save(withLines(line("Tomato", veg, 5_000), line("Free sample", veg, 0)))
        }
    }

    @Test
    fun `a line in an income category is refused`() = runTest {
        expectRefused("An item's group must be an expense group") {
            transactions.save(withLines(line("Pay", cat("Salary"), 5_000)))
        }
    }

    @Test
    fun `a line in an inactive group is refused`() = runTest {
        val veg = cat("Vegetables")
        categories.setActive(veg, false)
        expectRefused("This category is no longer used") {
            transactions.save(withLines(line("Tomato", veg, 5_000)))
        }
    }

    @Test
    fun `a line in a missing group is refused`() = runTest {
        expectRefused("Category not found") {
            transactions.save(withLines(line("Tomato", 987_654, 5_000)))
        }
    }

    @Test
    fun `an item name over 80 characters and a quantity of zero are refused`() = runTest {
        val veg = cat("Vegetables")
        expectRefused("An item name is too long") {
            transactions.save(withLines(line("x".repeat(81), veg, 5_000)))
        }
        expectRefused("Enter a quantity above 0") {
            transactions.save(withLines(ExpenseLine(item = "Rice", categoryId = veg, amount = 5_000, quantityMilli = 0)))
        }
        expectRefused("Pick a unit from the list") {
            transactions.save(withLines(ExpenseLine(item = "Rice", categoryId = veg, amount = 5_000, quantityMilli = 1_000, unit = "kg")))
        }
        expectRefused("Enter a quantity for the unit") {
            transactions.save(withLines(ExpenseLine(item = "Rice", categoryId = veg, amount = 5_000, unit = "KG")))
        }
        expectRefused("pcs needs a whole number") {
            transactions.save(withLines(ExpenseLine(item = "Eggs", categoryId = veg, amount = 5_000, quantityMilli = 2_500, unit = "PCS")))
        }
    }

    @Test
    fun `lines on an income are refused`() = runTest {
        val veg = cat("Vegetables")
        expectRefused("Only an expense can have items") {
            transactions.save(withLines(line("Tomato", veg, 5_000)).copy(type = TransactionType.INCOME))
        }
    }

    @Test
    fun `lines on a transfer are refused`() = runTest {
        val veg = cat("Vegetables")
        val bank = accounts.save(Account(name = "Bank", type = AccountType.SAVINGS))
        expectRefused("Only an expense can have items") {
            transactions.save(withLines(line("Tomato", veg, 5_000)).copy(type = TransactionType.TRANSFER, toAccountId = bank))
        }
    }

    @Test
    fun `lines on a refund are refused`() = runTest {
        val veg = cat("Vegetables")
        expectRefused("A refund can't have items") {
            transactions.save(withLines(line("Tomato", veg, 5_000)).copy(isRefund = true))
        }
    }

    @Test
    fun `lines on a repeating expense are refused`() = runTest {
        val veg = cat("Vegetables")
        val recurring = RecurringRepository(db, transactions, clock, repos.writer, monthLocks = repos.monthLocks)
        val ruleId = recurring.save(
            RecurringRule(
                type = TransactionType.EXPENSE, amount = 5_000, accountId = cashId(), categoryId = veg,
                frequency = Frequency.MONTHLY, startAt = LocalDateTime.of(2027, 1, 1, 9, 0),
            ),
        )
        expectRefused("A repeating entry can't have items") {
            transactions.save(withLines(line("Tomato", veg, 5_000)).copy(recurringId = ruleId))
        }
    }

    @Test
    fun `a refused edit leaves the stored lines unchanged`() = runTest {
        val veg = cat("Vegetables")
        val id = transactions.save(withLines(line("Tomato", veg, 4_000), line("Onion", veg, 1_000)))
        val before = transactions.get(id)!!

        try {
            transactions.save(before.copy(amount = 9_999))
            fail("expected IntegrityException")
        } catch (e: IntegrityException) { /* expected */ }

        assertEquals(before, transactions.get(id))
    }

    // --- Delete and Undo ---

    @Test
    fun `delete removes the lines and restore brings back the same ids, uids and amounts`() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val id = transactions.save(withLines(line("Tomato", veg, 4_050), line("Milk", dairy, 6_025)))
        val before = transactions.get(id)!!

        val removed = transactions.delete(id)!!
        assertEquals(before.lines, removed.lines)
        assertNull(transactions.get(id))
        assertTrue(db.expenseLineDao().getAll().isEmpty())

        transactions.restore(removed)

        val after = transactions.get(id)!!
        assertEquals(id, after.id)
        assertEquals(before.lines.map { it.id }, after.lines.map { it.id })
        assertEquals(before.lines.map { it.uid }, after.lines.map { it.uid })
        assertEquals(listOf(4_050L, 6_025L), after.lines.map { it.amount })
        assertEquals(10_075L, after.amount)
    }

    @Test
    fun `undo works even when a line group became inactive after the delete`() = runTest {
        val veg = cat("Vegetables")
        val id = transactions.save(withLines(line("Tomato", veg, 4_000)))
        val removed = transactions.delete(id)!!
        categories.setActive(veg, false)

        transactions.restore(removed)

        assertEquals(1, transactions.get(id)!!.lines.size)
    }

    // --- History ---

    @Test
    fun `the history snapshot of a transaction contains its lines`() = runTest {
        val veg = cat("Vegetables")
        val id = transactions.save(withLines(line("Tomato", veg, 4_050), line("Milk", cat("Dairy & Eggs"), 6_025)))
        val uid = transactions.uid(id)!!
        val storedLines = db.expenseLineDao().getForTransaction(id)

        val snapshot = db.entityVersionDao().latestApprovedForSpace("transaction", uid, false)!!.snapshot
        storedLines.forEach { assertTrue("uid missing: ${it.uid}", snapshot.contains(it.uid)) }
        assertTrue(snapshot.contains("\"amount\":4050"))
        assertTrue(snapshot.contains("\"amount\":6025"))
        assertTrue(snapshot.contains("Tomato"))
    }

    // --- Categories ---

    @Test
    fun `a group used only by a line cannot change to income`() = runTest {
        val dining = categories.observeCategories().first().first { it.name == "Dining" }
        transactions.save(withLines(line("Snack", dining.id, 1_000)))

        try {
            categories.save(dining.copy(kind = CategoryKind.INCOME, parentId = null))
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals("A category that has transactions cannot change between income and expense", e.message)
        }
        assertEquals(CategoryKind.EXPENSE, categories.observeCategories().first().first { it.name == "Dining" }.kind)
    }

    @Test
    fun `lines on an expense from a bill are refused`() = runTest {
        val veg = cat("Vegetables")
        val billId = bills.createDraft(null, cashId())
        expectRefused("An expense from a bill can't have items") {
            transactions.save(withLines(line("Rice", veg, 600), line("Dal", veg, 400)).copy(billId = billId))
        }
    }

    @Test
    fun `an entry in a closed month can't be moved to an open month`() = runTest {
        val veg = cat("Vegetables")
        val id = transactions.save(withLines(line("Rice", veg, 600), line("Dal", veg, 400)))
        repos.monthLocks.close(java.time.YearMonth.from(nov10))
        val stored = transactions.get(id)!!
        try {
            transactions.save(stored.copy(occurredAt = nov10.plusMonths(1)))
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals("This month is closed. Reopen the month to make changes.", e.message)
        }
        assertEquals(nov10, transactions.get(id)!!.occurredAt)
    }

    // --- Bills ---

    @Test
    fun `a bill draft created with a photo is scanned and one without is not`() = runTest {
        val withPhoto = bills.createDraft("photo-1.jpg", cashId())
        val without = bills.createDraft(null, cashId())
        assertTrue(bills.get(withPhoto)!!.scanned)
        assertFalse(bills.get(without)!!.scanned)
    }

    @Test
    fun `saving a bill never changes its scanned flag`() = runTest {
        val scannedId = bills.createDraft("photo-2.jpg", cashId())
        val manualId = bills.createDraft(null, cashId())
        // A caller that rebuilds the bill without the flag (as bill review did) must not reset it.
        bills.saveDraft(bills.get(scannedId)!!.copy(scanned = false), emptyList())
        bills.saveDraft(bills.get(manualId)!!.copy(scanned = true), emptyList())
        assertTrue(bills.get(scannedId)!!.scanned)
        assertFalse(bills.get(manualId)!!.scanned)
    }

    // --- Admin approval of a member's expense with lines ---

    @Test
    fun `a member's pending expense with lines is stored with its lines when the Admin approves it`() = runTest {
        var identity = WriteIdentity("member-1", "Member", FamilyRole.REVIEWER, AppMode.SHARED)
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        val writer = VersionedWriter(db, clock, provider, SharedSpaceProvider, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        val memberTx = TransactionRepository(db, clock, writer, family)
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")

        val result = memberTx.save(withLines(line("Tomato", veg, 4_050), line("Milk", dairy, 6_025)))
        assertEquals(0L, result)
        assertTrue(db.transactionDao().getAll().isEmpty())
        val pending = db.entityVersionDao().getAll().single { it.status == "PENDING" && it.entityType == "transaction" }

        identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
        val review = RoomAdminReviewRepository(
            db, clock, writer,
            BillRepository(db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), noRecognizer, writer, family),
        )
        review.approve("transaction:${pending.entityUid}", emptyMap())

        val stored = db.transactionDao().getAll().single()
        assertEquals(10_075L, stored.amount)
        assertNull(stored.categoryId)
        val rows = db.expenseLineDao().getForTransaction(stored.id)
        assertEquals(listOf("Tomato", "Milk"), rows.map { it.item })
        assertEquals(listOf(4_050L, 6_025L), rows.map { it.amount })
        assertEquals(listOf(veg, dairy), rows.map { it.categoryId })
        assertNotNull(TransactionRepository(db, clock, writer, family).get(stored.id))
    }

    @Test
    fun `Admin review shows a pending expense's lines as readable Items`() = runTest {
        var identity = WriteIdentity("member-1", "Member", FamilyRole.REVIEWER, AppMode.SHARED)
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        val writer = VersionedWriter(db, clock, provider, SharedSpaceProvider, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        val memberTx = TransactionRepository(db, clock, writer, family)
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        memberTx.save(withLines(line("Tomato", veg, 4_050), line("Milk", dairy, 6_025)))

        identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
        val review = RoomAdminReviewRepository(
            db, clock, writer,
            BillRepository(db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), noRecognizer, writer, family),
        )
        val items = review.observePending().first().single().changes.single { it.fieldKey == "lines" }

        assertEquals("Items", items.field)
        assertEquals("—", items.oldValue)
        assertEquals("Tomato · ₹40.50 · Vegetables\nMilk · ₹60.25 · Dairy & Eggs", items.newValue)
    }

    // --- Readers carry the lines ---

    private suspend fun saveTwoLineExpense(): Long {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        return transactions.save(withLines(line("Tomato", veg, 4_050), line("Milk", dairy, 6_025)))
    }

    private fun assertTwoLines(t: Transaction) {
        assertNull(t.categoryId)
        assertEquals(10_075L, t.amount)
        assertEquals(listOf("Tomato", "Milk"), t.lines.map { it.item })
        assertEquals(listOf(4_050L, 6_025L), t.lines.map { it.amount })
        assertTrue(t.lines.all { it.id != 0L })
    }

    @Test
    fun `observeAll observeRange and observeRecent return the expense with its lines`() = runTest {
        val id = saveTwoLineExpense()
        val storedIds = db.expenseLineDao().getForTransaction(id).map { it.id }

        val all = transactions.observeAll().first().single()
        assertEquals(id, all.id)
        assertTwoLines(all)
        assertEquals(storedIds, all.lines.map { it.id })

        val range = transactions.observeRange(DateRange.month(java.time.YearMonth.of(2026, 11))).first().single()
        assertTwoLines(range)
        assertEquals(storedIds, range.lines.map { it.id })

        val recent = transactions.observeRecent(10).first().single()
        assertTwoLines(recent)
        assertEquals(storedIds, recent.lines.map { it.id })
    }

    @Test
    fun `observeFiltered matches a line's group, its main group and a line group's name`() = runTest {
        saveTwoLineExpense()
        val veg = cat("Vegetables")
        val groceries = cat("Groceries")
        val dining = cat("Dining")

        val byLineGroup = transactions.observeFiltered(TransactionFilter(categoryId = veg)).first()
        assertEquals(1, byLineGroup.size)
        assertTwoLines(byLineGroup.single())

        val byMainGroup = transactions.observeFiltered(TransactionFilter(categoryId = groceries)).first()
        assertEquals(1, byMainGroup.size)
        assertTwoLines(byMainGroup.single())

        assertTrue(transactions.observeFiltered(TransactionFilter(categoryId = dining)).first().isEmpty())

        val byText = transactions.observeFiltered(TransactionFilter(query = "Vegetables")).first()
        assertEquals(1, byText.size)
        assertTwoLines(byText.single())
    }

    @Test
    fun `category usage counts each line's group as a use`() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        transactions.save(withLines(line("Tomato", veg, 4_000), line("Onion", veg, 1_000), line("Milk", dairy, 6_000)))

        val usage = categories.observeUsage().first()
        assertEquals(2, usage[veg]!!.uses)
        assertEquals(1, usage[dairy]!!.uses)
    }

    @Test
    fun `purchased lines include expense line items and leave out system-added lines`() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val id = transactions.save(
            withLines(line("Tomato", veg, 4_000), line("Milk", dairy, 6_000)).copy(payee = "Shop A"),
        )
        val txId = db.transactionDao().getByIdInSpace(id, false)!!.id
        // Inserted directly: the Missed item check adds this kind of line, not typing.
        db.expenseLineDao().insertAll(
            listOf(
                com.homebudget.app.data.db.ExpenseLineEntity(
                    transactionId = txId, position = 2, item = "Missed item", categoryId = veg, amount = 500, systemAdded = true,
                ),
            ),
        )

        val purchased = PurchaseRepository(db).observePurchasedLines().first()
        assertEquals(setOf("Tomato", "Milk"), purchased.map { it.description }.toSet())
        assertEquals(2, purchased.size)
        val tomato = purchased.first { it.description == "Tomato" }
        assertEquals(4_000L, tomato.amount)
        assertEquals("Shop A", tomato.merchant)
        assertEquals(nov10.toLocalDate(), tomato.date)
    }

    @Test
    fun `search finds an expense by an item name on its lines`() = runTest {
        val veg = cat("Vegetables")
        val id = transactions.save(withLines(line("Drumstick", veg, 4_000)))

        val found = transactions.observeFiltered(TransactionFilter(query = "drumst")).first()
        assertEquals(listOf(id), found.map { it.id })
        val anySpace = db.transactionDao().observeFiltered(null, null, null, null, null, "drumst", 0).first()
        assertEquals(listOf(id), anySpace.map { it.id })
        assertTrue(transactions.observeFiltered(TransactionFilter(query = "no such item")).first().isEmpty())
    }
}

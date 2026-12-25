package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.InMemoryPreferences
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.NotStockNameEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.inventory.AddStockResult
import com.homebudget.app.domain.inventory.NewStockItem
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.inventory.StockQuestionLine
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.shopping.PurchaseContext
import com.homebudget.app.domain.shopping.PurchaseSaveResult
import com.homebudget.app.domain.shopping.SavedCheck
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/** The stock and shopping list work inside the expense save, bill approval, Undo and moves. */
@RunWith(AndroidJUnit4::class)
class PurchaseSavePathTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var stock: RoomStockRepository
    private lateinit var shopping: RoomShoppingRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var bills: BillRepository
    private lateinit var monthLocks: RoomMonthLockRepository
    private lateinit var writer: VersionedWriter
    private lateinit var family: RoomExpenseFamilyRepository
    private var groceries = 0L
    private var other = 0L
    private var cash = 0L

    private var role = FamilyRole.ADMIN
    private var mode = AppMode.PERSONAL
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private var now = Instant.parse("2026-12-01T09:00:00Z")
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }
    private val day = LocalDateTime.of(2026, 12, 5, 10, 0)

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        settings = SettingsRepository(InMemoryPreferences())
        settings.setHouseholdStock(true)
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", role, mode)
        }
        writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        family = RoomExpenseFamilyRepository(db, clock, writer)
        stock = RoomStockRepository(db, clock, writer, space, TestTodayProvider(LocalDate.of(2026, 12, 10)), settings)
        shopping = RoomShoppingRepository(db, clock, writer, space)
        val steps = PurchaseStockSteps(db, stock, shopping, settings)
        transactions = TransactionRepository(db, clock, writer, family, space, steps)
        val noOcr = object : BillTextRecognizer {
            override suspend fun recognize(image: File): List<OcrLine> = emptyList()
        }
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, writer, family, space, steps)
        monthLocks = RoomMonthLockRepository(db, clock, writer)
        val categories = db.categoryDao().getAll()
        groceries = categories.first { it.name == "Groceries" }.id
        other = categories.first {
            it.kind == CategoryKind.EXPENSE && it.parentId == null && it.trackStock != true
        }.id
        cash = db.accountDao().getAll().first { it.name == "Cash" }.id
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---- helpers ----

    private fun line(
        name: String,
        milli: Long? = 1_000,
        link: StockLink = StockLink(null, false),
        category: Long = groceries,
    ) = ExpenseLine(
        item = name, categoryId = category, amount = 100, quantityMilli = milli,
        unit = if (milli == null) null else "KG", link = link,
    )

    private fun expense(vararg lines: ExpenseLine, at: LocalDateTime = day) = Transaction(
        type = TransactionType.EXPENSE, amount = lines.sumOf { it.amount }, accountId = cash,
        occurredAt = at, lines = lines.toList(),
    )

    private suspend fun savePurchase(
        tx: Transaction,
        uid: String = "new-entry",
        fromList: Map<String, String> = emptyMap(),
    ) = transactions.savePurchase(tx, purchase = PurchaseContext(uid, fromList))

    private suspend fun saved(tx: Transaction): Transaction = transactions.get(transactions.save(tx))!!

    private suspend fun addItem(name: String, milli: Long = 0): String =
        (stock.addItem(NewStockItem(name, StockUnit.KG, groceries, milli)) as AddStockResult.Added).uid

    private suspend fun toList(name: String, milli: Long?, stockUid: String? = null): String = shopping.save(
        ShoppingEntry(
            uid = "", name = name, quantityMilli = milli, unit = if (milli == null) null else StockUnit.KG,
            priority = ShoppingPriority.NEEDED, buyBy = null, stockItemUid = stockUid,
        ),
    )

    private suspend fun items(isPrivate: Boolean = false) =
        db.stockDao().getAllItems().filter { it.isPrivate == isPrivate }

    private suspend fun entries() = db.transactionDao().getAll()

    private suspend fun listed(uid: String) = db.shoppingDao().getByUid(uid)

    /** Stock is read after the purchases, which are dated after the day the items were added and counted. */
    private suspend fun recorded(uid: String) =
        stock.also { now = Instant.parse("2026-12-10T09:00:00Z") }.observeItem(uid).first()!!.recorded

    private suspend fun versions(type: String, uid: String, isPrivate: Boolean) =
        db.entityVersionDao().observeForEntityInSpace(type, uid, isPrivate).first()

    private suspend fun approvedBill(vararg items: BillItem): Long {
        val id = bills.createDraft(null, cash)
        bills.approve(bills.get(id)!!.copy(billDate = day), items.toList())
        return id
    }

    private fun billLine(
        position: Int,
        name: String,
        category: Long = groceries,
        included: Boolean = true,
        link: StockLink = StockLink(null, false),
    ) = BillItem(
        position = position, description = name, amount = 100, categoryId = category, included = included,
        quantityMilli = 1_000, unit = "KG", link = link,
    )

    private fun trigger(sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    private suspend fun assertRefused(block: suspend () -> Unit) {
        assertTrue(runCatching { block() }.isFailure)
    }

    private fun accounts() = AccountRepository(db, clock, writer, space, InMemoryDefaultAccountStore())

    private suspend fun account(name: String) =
        accounts().save(Account(name = name, type = AccountType.SAVINGS, openingBalance = 100_000))

    /** Saves [tx] under [uid]; the same values read as saved and each of [changes] as different. */
    private suspend fun assertCompared(
        uid: String,
        tx: Transaction,
        people: Set<String>,
        vararg changes: Pair<Transaction, Set<String>>,
    ) {
        val id = (transactions.savePurchase(tx, memberUids = people, purchase = PurchaseContext(uid, emptyMap()))
            as PurchaseSaveResult.Saved).id
        assertEquals(uid, SavedCheck.SameValues, transactions.savedCheck(uid, tx, people))
        changes.forEachIndexed { index, (other, otherPeople) ->
            assertEquals("$uid change $index", SavedCheck.Different(id), transactions.savedCheck(uid, other, otherPeople))
        }
    }

    // ---- save, already saved ----

    @Test
    fun savingAgainWritesNothingAndTellsSameFromDifferent() = runTest {
        val tx = expense(line("Rice"), line("rice"))
        val first = savePurchase(tx) as PurchaseSaveResult.Saved
        assertEquals(1, items().size)

        assertEquals(PurchaseSaveResult.AlreadySaved, savePurchase(tx))
        assertEquals(
            PurchaseSaveResult.SavedDifferently(first.id),
            savePurchase(tx.copy(note = "changed")),
        )
        assertEquals(1, entries().size)
        assertEquals(1, items().size)
        assertEquals(SavedCheck.SameValues, transactions.savedCheck("new-entry", tx, emptySet()))
        assertEquals(SavedCheck.Different(first.id), transactions.savedCheck("new-entry", null, emptySet()))
        assertEquals(SavedCheck.NotSaved, transactions.savedCheck("another", tx, emptySet()))

        spaceState.value = Space.PRIVATE
        assertEquals(PurchaseSaveResult.AlreadySaved, savePurchase(tx.copy(note = "changed")))
        assertEquals(SavedCheck.SameValues, transactions.savedCheck("new-entry", null, emptySet()))
    }

    @Test
    fun aPickedLinkIsComparedAndAnUnpickedOneIsNot() = runTest {
        val rice = addItem("Rice")
        val brown = addItem("Brown rice")
        val tx = expense(line("Rice", link = StockLink(brown, picked = true)))
        savePurchase(tx)

        assertEquals(SavedCheck.SameValues, transactions.savedCheck("new-entry", tx, emptySet()))
        val repicked = expense(line("Rice", link = StockLink(rice, picked = true)))
        assertTrue(transactions.savedCheck("new-entry", repicked, emptySet()) is SavedCheck.Different)
    }

    @Test
    fun savedCheckComparesEachValueOfEveryKindOfEntry() = runTest {
        val bank = account("Made-up bank")
        val wallet = account("Made-up wallet")
        val incomes = db.categoryDao().getAll().filter { it.kind == CategoryKind.INCOME && it.parentId == null }
        val later = day.plusDays(1)
        val nobody = emptySet<String>()

        val income = Transaction(
            type = TransactionType.INCOME, amount = 500, accountId = cash, categoryId = incomes[0].id,
            occurredAt = day, note = "Made-up note", payee = "Made-up payer",
        )
        assertCompared(
            "income", income, nobody,
            income.copy(amount = 501) to nobody,
            income.copy(accountId = bank) to nobody,
            income.copy(categoryId = incomes[1].id) to nobody,
            income.copy(occurredAt = later) to nobody,
            income.copy(note = "other") to nobody,
            income.copy(payee = "other") to nobody,
            income.copy(type = TransactionType.EXPENSE, categoryId = groceries) to nobody,
        )

        val transfer = Transaction(
            type = TransactionType.TRANSFER, amount = 600, accountId = cash, toAccountId = bank,
            occurredAt = day, note = "Made-up note",
        )
        assertCompared(
            "transfer", transfer, nobody,
            transfer.copy(amount = 601) to nobody,
            transfer.copy(accountId = wallet) to nobody,
            transfer.copy(toAccountId = wallet) to nobody,
            transfer.copy(occurredAt = later) to nobody,
            transfer.copy(note = "other") to nobody,
        )

        val refund = Transaction(
            type = TransactionType.EXPENSE, amount = 700, accountId = cash, categoryId = groceries,
            isRefund = true, occurredAt = day,
        )
        assertCompared(
            "refund", refund, nobody,
            refund.copy(isRefund = false) to nobody,
            refund.copy(amount = 701) to nobody,
            refund.copy(accountId = bank) to nobody,
            refund.copy(categoryId = other) to nobody,
            refund.copy(occurredAt = later) to nobody,
        )

        val first = family.addPerson("Made-up first")
        val second = family.addPerson("Made-up second")
        val methods = PaymentMethodRepository(db, clock, writer, space)
        val app = methods.save(PaymentMethod(name = "Made-up app", type = PaymentMethodType.UPI, accountIds = setOf(cash)))
        val card = methods.save(PaymentMethod(name = "Made-up card", type = PaymentMethodType.CARD, accountIds = setOf(cash)))
        val purposes = PurposeRepository(db, clock, writer, space)
        val trip = (purposes.create("Made-up trip") as PurposeCreate.Created).id
        val party = (purposes.create("Made-up party") as PurposeCreate.Created).id
        val shared = Transaction(
            type = TransactionType.EXPENSE, amount = 800, accountId = cash, categoryId = groceries,
            paymentMethodId = app, purposeId = trip, occurredAt = day,
        )
        val people = setOf(first)
        assertCompared(
            "for-people", shared, people,
            shared to nobody,
            shared to setOf(second),
            shared to setOf(first, second),
            shared.copy(paymentMethodId = card) to people,
            shared.copy(paymentMethodId = null) to people,
            shared.copy(purposeId = party) to people,
            shared.copy(purposeId = null) to people,
        )
    }

    @Test
    fun aLinkToAnItemOfTheOtherSpaceIsNotKept() = runTest {
        val sharedRice = addItem("Rice")
        spaceState.value = Space.PRIVATE
        val own = account("Made-up own wallet")
        val privateDal = addItem("Dal")

        val inPrivate = savePurchase(
            expense(line("Rice", link = StockLink(sharedRice, picked = true))).copy(accountId = own),
            uid = "private-entry",
        ) as PurchaseSaveResult.Saved

        val privateRice = items(isPrivate = true).single { it.name == "Rice" }.uid
        assertNotEquals(sharedRice, privateRice)
        assertEquals(StockLink(privateRice, false), transactions.get(inPrivate.id)!!.lines.single().link)
        assertEquals(1, items().size)

        spaceState.value = Space.SHARED
        val sharedDal = addItem("Dal")

        val inShared = savePurchase(
            expense(line("Dal", link = StockLink(privateDal, picked = true))),
            uid = "shared-entry",
        ) as PurchaseSaveResult.Saved

        assertEquals(StockLink(sharedDal, false), transactions.get(inShared.id)!!.lines.single().link)
        assertEquals(2, items().size)
        assertEquals(2, items(isPrivate = true).size)
    }

    // ---- switch off, list ----

    @Test
    fun withHouseholdStockOffTheListIsUpdatedAndNothingIsLinked() = runTest {
        val rice = addItem("Rice")
        val entry = toList("Rice", null, rice)
        settings.setHouseholdStock(false)
        val bought = line("Rice", link = StockLink(rice, picked = false))

        val result = savePurchase(expense(bought), fromList = mapOf(bought.uid to entry)) as PurchaseSaveResult.Saved

        assertEquals(1, result.list!!.removed.size)
        assertNull(listed(entry))
        assertEquals(StockLink(null, false), transactions.get(result.id)!!.lines.single().link)
        assertEquals(1, items().size)
    }

    @Test
    fun aReducedEntryIsAlsoOfferedForATypedLine() = runTest {
        val entry = toList("Rice", 5_000)
        val fromList = line("Rice", 3_000)
        val typed = line("Rice", 2_000)

        val result = savePurchase(expense(fromList, typed), fromList = mapOf(fromList.uid to entry))
            as PurchaseSaveResult.Saved

        assertEquals(2_000L, listed(entry)!!.quantityMilli)
        assertEquals(listOf(entry), result.offer!!.entries.map { it.uid })
    }

    // ---- rollback ----

    @Test
    fun aFailureAtTheListUpdateLeavesNothingBehind() = runTest {
        val entry = toList("Rice", null)
        val bought = line("Rice")
        trigger("CREATE TRIGGER forced BEFORE DELETE ON shopping_items BEGIN SELECT RAISE(ABORT, 'forced'); END")

        assertRefused { savePurchase(expense(bought), fromList = mapOf(bought.uid to entry)) }

        assertEquals(0, entries().size)
        assertEquals(0, items().size)
        assertEquals(entry, listed(entry)!!.uid)
    }

    @Test
    fun aClosedMonthRefusesTheSaveAndAnArchivedItemStaysArchived() = runTest {
        val rice = addItem("Rice")
        stock.archive(rice)
        now = Instant.parse("2027-01-02T09:00:00Z")
        monthLocks.close(YearMonth.of(2026, 12))

        assertRefused { savePurchase(expense(line("Rice"), line("Dal"))) }

        assertEquals(0, entries().size)
        assertEquals(false, items().single().active)
    }

    @Test
    fun buyingAnArchivedItemAgainPutsTheSameItemBack() = runTest {
        val rice = addItem("Rice", 2_000)
        stock.archive(rice)

        savePurchase(expense(line("Rice", 5_000)))

        assertEquals(rice, items().single().uid)
        assertTrue(items().single().active)
        assertEquals(1, db.stockDao().getAllEvents().size)
        assertEquals(7_000L, recorded(rice).milli)
    }

    @Test
    fun aMoneyRefundChangesNoStockAndReturnedDoes() = runTest {
        val rice = addItem("Rice")
        savePurchase(expense(line("Rice", 5_000)))
        transactions.save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 100, accountId = cash, categoryId = groceries,
                isRefund = true, occurredAt = day.plusDays(1),
            ),
        )
        assertEquals(5_000L, recorded(rice).milli)

        now = Instant.parse("2026-12-10T09:00:00Z")
        stock.recordReturned(rice, Quantity(5_000, StockUnit.KG))
        assertEquals(0L, recorded(rice).milli)
    }

    @Test
    fun aDuplicateOfAnExpenseWithArchivedItemsPutsThemBack() = runTest {
        val rice = addItem("Rice")
        val brown = addItem("Brown rice")
        val original = saved(expense(line("Rice"), line("Basmati", link = StockLink(brown, picked = true))))
        stock.archive(rice)
        stock.archive(brown)

        val copy = savePurchase(original.copy(id = 0, occurredAt = day.plusDays(1)), uid = "copy")
            as PurchaseSaveResult.Saved

        assertEquals(listOf(true, true), items().map { it.active })
        assertEquals(original.lines.map { it.link }, transactions.get(copy.id)!!.lines.map { it.link })
    }

    @Test
    fun aRepeatingEntryMakesNoStockItemAndChangesNoList() = runTest {
        val entry = toList("Rice", null)
        val recurring = RecurringRepository(db, transactions, clock, writer, space, monthLocks)
        val draft = RuleDraft(
            type = TransactionType.EXPENSE, amount = 100, accountId = cash, categoryId = groceries,
            payee = "Rice", frequency = Frequency.MONTHLY, firstDue = day,
        )
        val asked = recurring.saveRule(draft)
        recurring.saveRule(draft.copy(mode = ExecutionMode.AUTO))
        now = Instant.parse("2026-12-10T09:00:00Z")
        val raised = Transaction(
            type = TransactionType.EXPENSE, amount = 100, accountId = cash, categoryId = groceries,
            payee = "Rice", occurredAt = day,
        )

        recurring.saveForCycle(raised, asked, 0)
        assertEquals(1, recurring.postDue(LocalDate.of(2026, 12, 10)).posted)
        // A repeating entry can't have item lines, so none can reach the stock work that way.
        assertRefused { recurring.saveForCycle(expense(line("Rice")), asked, 1) }

        assertEquals(2, entries().size)
        assertEquals(0, items().size)
        assertEquals(entry, listed(entry)!!.uid)
    }

    // ---- edit, delete, Undo ----

    @Test
    fun anOldUnlinkedLineIsMatchedOnlyWhenItsNameOrGroupChanges() = runTest {
        settings.setHouseholdStock(false)
        val entry = saved(expense(line("Rice")))
        settings.setHouseholdStock(true)

        transactions.save(entry.copy(note = "later", occurredAt = day.plusDays(1)))
        assertEquals(0, items().size)

        val current = transactions.get(entry.id)!!
        transactions.save(current.copy(lines = listOf(current.lines.single().copy(item = "Sugar"))))
        assertEquals("Sugar", items().single().name)
    }

    @Test
    fun aLinkStaysOnEditAndThroughDeleteAndUndo() = runTest {
        val entry = saved(expense(line("Rice")))
        val link = entry.lines.single().link
        settings.setHouseholdStock(false)
        transactions.save(entry.copy(note = "later"))
        assertEquals(link, transactions.get(entry.id)!!.lines.single().link)

        val removed = transactions.delete(entry.id)!!
        assertEquals(link, removed.lines.single().link)
        transactions.restore(removed)
        assertEquals(link, transactions.get(entry.id)!!.lines.single().link)
    }

    @Test
    fun undoAfterTheItemIsGoneMatchesByName() = runTest {
        val entry = saved(expense(line("Rice")))
        val removed = transactions.delete(entry.id)!!
        db.stockDao().deleteItem(items().single().id)

        transactions.restore(removed)

        val item = items().single()
        assertNotEquals(removed.lines.single().link.itemUid, item.uid)
        assertEquals(StockLink(item.uid, false), transactions.get(entry.id)!!.lines.single().link)
    }

    // ---- waiting for approval ----

    @Test
    fun aSaveAndAMoveThatWaitForApprovalWriteNoStockAndNoList() = runTest {
        val approved = saved(expense(line("Dal", link = StockLink(null, picked = true))))
        val rice = addItem("Rice")
        stock.archive(rice)
        val entry = toList("Rice", null)
        mode = AppMode.SHARED
        role = FamilyRole.REVIEWER
        val bought = line("Rice")

        val result = savePurchase(expense(bought, line("Oil")), fromList = mapOf(bought.uid to entry))

        assertEquals(PurchaseSaveResult.Saved(0, null, null), result)
        assertEquals(1, items().size)
        assertEquals(false, items().single().active)
        assertEquals(entry, listed(entry)!!.uid)

        assertEquals(WriteResult.PENDING_APPROVAL, transactions.moveSpace(approved.id, toPrivate = true))
        assertEquals(0, items(isPrivate = true).size)

        // An entry with an ordinary linked line, saved by the Admin, then moved by a member.
        mode = AppMode.PERSONAL
        role = FamilyRole.ADMIN
        val linked = saved(expense(line("Salt")))
        val link = linked.lines.single().link
        assertNotNull(link.itemUid)
        mode = AppMode.SHARED
        role = FamilyRole.REVIEWER

        assertEquals(WriteResult.PENDING_APPROVAL, transactions.moveSpace(linked.id, toPrivate = true))

        assertEquals(0, items(isPrivate = true).size)
        assertEquals(link, transactions.get(linked.id)!!.lines.single().link)
        assertEquals(false, entries().single { it.id == linked.id }.isPrivate)
    }

    // ---- moves ----

    @Test
    fun aMoveMatchesInTheDestinationAndMovingBackFindsTheFirstItem() = runTest {
        val entry = saved(expense(line("Rice"), line("Soap", link = StockLink(null, picked = true))))
        val sharedUid = entry.lines.first().link.itemUid!!

        transactions.moveSpace(entry.id, toPrivate = true)

        spaceState.value = Space.PRIVATE
        val moved = transactions.get(entry.id)!!
        val privateUid = items(isPrivate = true).single().uid
        assertEquals(
            listOf(StockLink(privateUid, false), StockLink(null, true)),
            moved.lines.map { it.link },
        )
        assertEquals(listOf("ADD_FROM_MOVE"), versions("stock_item", privateUid, true).map { it.kind })
        assertEquals(0, versions("stock_item", privateUid, false).size)

        transactions.moveSpace(entry.id, toPrivate = false)

        spaceState.value = Space.SHARED
        assertEquals(sharedUid, transactions.get(entry.id)!!.lines.first().link.itemUid)
        assertEquals(1, items().size)
        assertEquals(1, versions("stock_item", sharedUid, false).size)
    }

    @Test
    fun aPickedItemIsMatchedByNameAfterAMoveAndAFailedMoveMakesNothing() = runTest {
        val brown = addItem("Brown rice")
        val entry = saved(expense(line("Rice", link = StockLink(brown, picked = true))))
        trigger("CREATE TRIGGER forced BEFORE UPDATE ON transactions BEGIN SELECT RAISE(ABORT, 'forced'); END")
        assertRefused { transactions.moveSpace(entry.id, toPrivate = true) }
        assertEquals(0, items(isPrivate = true).size)
        trigger("DROP TRIGGER forced")

        transactions.moveSpace(entry.id, toPrivate = true)

        spaceState.value = Space.PRIVATE
        val item = items(isPrivate = true).single()
        assertEquals("Rice", item.name)
        assertEquals(StockLink(item.uid, false), transactions.get(entry.id)!!.lines.single().link)
    }

    @Test
    fun aBillMovesItsLineLinksWithAVersionInTheDestinationOnly() = runTest {
        val billId = approvedBill(billLine(0, "Rice"))
        val line = db.billDao().getItems(billId).single()

        transactions.moveSpace(entries().single().id, toPrivate = true)

        val privateItem = items(isPrivate = true).single()
        assertEquals(privateItem.id, db.billDao().getItems(billId).single().stockItemId)
        assertTrue(versions("bill_item", line.uid, false).none { privateItem.uid in it.snapshot })
        assertTrue(versions("bill_item", line.uid, true).any { privateItem.uid in it.snapshot })
    }

    // ---- bills ----

    @Test
    fun onlyIncludedLinesOfAnApprovedBillCountOnTheExpenseDate() = runTest {
        val rice = addItem("Rice")
        val entry = toList("Rice", null)
        val id = bills.createDraft(null, cash)
        val lines = listOf(billLine(0, "Rice"), billLine(1, "Oil", included = false))
        bills.saveDraft(bills.get(id)!!.copy(billDate = day), lines)
        assertEquals(1, items().size)
        assertEquals(0, recorded(rice).sinceCount.size)

        val first = bills.approve(bills.get(id)!!.copy(billDate = day), bills.items(id))

        assertEquals(1, first.count)
        assertEquals(listOf(entry), first.offer!!.entries.map { it.uid })
        assertEquals(1, items().size)
        assertEquals(listOf(day), recorded(rice).sinceCount.map { it.at })

        val again = bills.approve(bills.get(id)!!, bills.items(id))
        assertNull(again.offer)
        assertEquals(1, recorded(rice).sinceCount.size)

        transactions.delete(entries().single().id)
        assertEquals(0, recorded(rice).sinceCount.size)
    }

    @Test
    fun aBillMovedToPrivateAndBackKeepsOneItemInEachSpace() = runTest {
        val billId = approvedBill(billLine(0, "Rice"))
        val link = bills.items(billId).single().link
        val entryId = entries().single().id

        transactions.moveSpace(entryId, toPrivate = true)

        spaceState.value = Space.PRIVATE
        val privateUid = items(isPrivate = true).single().uid
        assertEquals(StockLink(privateUid, false), bills.items(billId).single().link)

        transactions.moveSpace(entryId, toPrivate = false)

        spaceState.value = Space.SHARED
        assertEquals(link, bills.items(billId).single().link)
        assertEquals(1, items().size)
        assertEquals(1, items(isPrivate = true).size)
    }

    /** A draft bill with two lines and a list item one of them matches. */
    private suspend fun draftWithListedLine(): Pair<Long, String> {
        val entry = toList("Rice", null)
        val id = bills.createDraft(null, cash)
        bills.saveDraft(bills.get(id)!!.copy(billDate = day), listOf(billLine(0, "Rice"), billLine(1, "Dal")))
        return id to entry
    }

    private suspend fun assertStillADraft(billId: Long, listUid: String) {
        assertEquals(BillStatus.DRAFT, bills.get(billId)!!.status)
        assertEquals(List(2) { StockLink(null, false) }, bills.items(billId).map { it.link })
        assertEquals(0, items().size)
        assertEquals(0, entries().size)
        assertEquals(listUid, listed(listUid)!!.uid)
    }

    @Test
    fun anApprovalRefusedForAClosedMonthChangesNothing() = runTest {
        val (billId, entry) = draftWithListedLine()
        now = Instant.parse("2027-01-02T09:00:00Z")
        monthLocks.close(YearMonth.of(2026, 12))

        assertRefused { bills.approve(bills.get(billId)!!, bills.items(billId)) }

        assertStillADraft(billId, entry)
    }

    @Test
    fun aLateFailureOfAnApprovalChangesNothing() = runTest {
        val (billId, entry) = draftWithListedLine()
        // The learned item rules are written after the lines, the items and the expenses.
        trigger("CREATE TRIGGER forced BEFORE INSERT ON item_rules BEGIN SELECT RAISE(ABORT, 'forced'); END")

        assertRefused { bills.approve(bills.get(billId)!!, bills.items(billId)) }

        assertStillADraft(billId, entry)
    }

    @Test
    fun aDraftKeepsAPickedItemAndClearsAnUnknownOne() = runTest {
        val rice = addItem("Rice")
        val id = bills.createDraft(null, cash)

        bills.saveDraft(
            bills.get(id)!!,
            listOf(
                billLine(0, "Basmati", link = StockLink(rice, picked = true)),
                billLine(1, "Oil", link = StockLink("unknown", picked = true)),
            ),
        )

        assertEquals(
            listOf(StockLink(rice, true), StockLink(null, false)),
            bills.items(id).map { it.link },
        )
    }

    @Test
    fun changingPastLinesKeepsStockAsItWasAlsoAfterUndo() = runTest {
        val billId = approvedBill(billLine(0, "Rice"))
        val before = items()
        val link = bills.items(billId).single().link

        val change = bills.changePastCategories("Rice", other)

        assertEquals(1, change.changedEntries)
        assertEquals(before, items())
        assertEquals(link, bills.items(billId).single().link)
        assertEquals(listOf(day), recorded(link.itemUid!!).sinceCount.map { it.at })

        bills.undoPastCategoryChange(change.writeResult.bulkId)
        assertEquals(before, items())
        assertEquals(link, bills.items(billId).single().link)
    }

    @Test
    fun aBillWhosePurchaseWouldStartCountingAgainIsSkippedWhole() = runTest {
        val billId = approvedBill(billLine(0, "Rice"), billLine(1, "Soap", category = other))
        transactions.delete(entries().single { it.categoryId == groceries }.id)

        val change = bills.changePastCategories("Rice", other)

        assertEquals(1, change.skippedStockEntries)
        assertEquals(0, change.changedEntries)
        assertEquals(groceries, bills.items(billId).first().categoryId)
        assertEquals(1, entries().size)
    }

    @Test
    fun aBillWhosePurchaseWouldMoveToAnotherDayIsSkippedWhole() = runTest {
        val billId = approvedBill(billLine(0, "Rice"))
        val moved = day.plusDays(2)
        val entry = transactions.get(entries().single().id)!!
        transactions.save(entry.copy(occurredAt = moved))
        val link = bills.items(billId).single().link

        val change = bills.changePastCategories("Rice", other)

        assertEquals(1, change.skippedStockEntries)
        assertEquals(0, change.changedEntries)
        assertEquals(groceries, bills.items(billId).single().categoryId)
        assertEquals(listOf(moved), recorded(link.itemUid!!).sinceCount.map { it.at })
    }

    @Test
    fun approvingABillAgainKeepsItsLinksAndMakesNoSecondItem() = runTest {
        val billId = approvedBill(billLine(0, "Rice"))
        val before = items()
        val link = bills.items(billId).single().link

        val again = bills.approve(bills.get(billId)!!.copy(merchant = "Test Mart"), bills.items(billId))

        assertEquals(1, again.count)
        assertEquals(before, items())
        assertEquals(link, bills.items(billId).single().link)
        assertEquals(listOf(day), recorded(link.itemUid!!).sinceCount.map { it.at })
    }

    // ---- editing an approved bill ----

    private suspend fun edit(id: Long, lines: List<BillItem>, vararg ticked: Int) =
        bills.approve(bills.get(id)!!, lines, addToStock = ticked.toSet())

    private suspend fun asked(id: Long, lines: List<BillItem>) =
        bills.stockQuestion(bills.get(id)!!, lines).map { it.index }

    private suspend fun links(id: Long) = bills.items(id).map { it.link }

    private val unlinked = StockLink(null, false)

    /** An approved bill of Dal with Rice left out, and its lines with Rice included again. */
    private suspend fun billWithLeftOutRice(): Pair<Long, List<BillItem>> {
        val id = approvedBill(billLine(0, "Dal"), billLine(1, "Rice", included = false))
        return id to bills.items(id).map { it.copy(included = true) }
    }

    @Test
    fun aLeftOutLineIncludedAgainIsAskedAndStaysOutUnticked() = runTest {
        val rice = addItem("Rice")
        val (id, changed) = billWithLeftOutRice()
        val itemsBefore = items()
        val linesBefore = bills.items(id)

        assertEquals(
            listOf(StockQuestionLine(1, "Rice", 1_000, StockUnit.KG)),
            bills.stockQuestion(bills.get(id)!!, changed),
        )
        assertEquals(itemsBefore, items())
        assertEquals(linesBefore, bills.items(id))

        edit(id, changed)

        assertTrue(bills.items(id)[1].included)
        assertEquals(unlinked, links(id)[1])
        assertEquals(0, recorded(rice).sinceCount.size)
        assertEquals(emptyList<Int>(), asked(id, bills.items(id)))
    }

    @Test
    fun aTickedLineIsLinkedOnceAlsoWhenApprovedAgain() = runTest {
        val rice = addItem("Rice")
        val (id, changed) = billWithLeftOutRice()
        edit(id, changed, 1)
        val before = items()
        val linked = links(id)
        assertEquals(StockLink(rice, false), linked[1])

        assertEquals(emptyList<Int>(), asked(id, bills.items(id)))
        edit(id, bills.items(id), 1)

        assertEquals(before, items())
        assertEquals(linked, links(id))
        assertEquals(1, recorded(rice).sinceCount.size)
    }

    @Test
    fun ofSeveralNewLinesOnlyTheTickedOnesAreLinked() = runTest {
        val id = approvedBill(billLine(0, "Dal"))
        val changed = bills.items(id) + listOf(billLine(1, "Rice"), billLine(2, "Salt"), billLine(3, "Oil"))
        assertEquals(listOf(1, 2, 3), asked(id, changed))

        edit(id, changed, 2)

        assertEquals(setOf("Dal", "Salt"), items().map { it.name }.toSet())
        assertEquals(listOf(false, true, false), links(id).drop(1).map { it.itemUid != null })
    }

    @Test
    fun anUnlinkedLineThatIsRegroupedOrRenamedIsAskedNotLinked() = runTest {
        val id = approvedBill(billLine(0, "Soap", category = other))
        assertEquals(emptyList<Int>(), asked(id, bills.items(id)))
        val regrouped = bills.items(id).map { it.copy(categoryId = groceries) }
        assertEquals(listOf(0), asked(id, regrouped))
        edit(id, regrouped)
        assertEquals(listOf(unlinked), links(id))
        assertEquals(emptyList<Int>(), asked(id, bills.items(id)))

        val renamed = bills.items(id).map { it.copy(description = "Shampoo") }
        assertEquals(listOf(0), asked(id, renamed))
        edit(id, renamed)

        assertEquals(listOf(unlinked), links(id))
        assertEquals(0, items().size)
    }

    @Test
    fun aCountedLineThatIsRenamedFollowsWithoutAQuestionAndCountsOnce() = runTest {
        val id = approvedBill(billLine(0, "Rice"))
        val first = links(id).single().itemUid!!
        val renamed = bills.items(id).map { it.copy(description = "Sugar") }
        assertEquals(emptyList<Int>(), asked(id, renamed))

        edit(id, renamed)

        val sugar = items().single { it.name == "Sugar" }.uid
        assertEquals(listOf(StockLink(sugar, false)), links(id))
        assertEquals(0, recorded(first).sinceCount.size)
        assertEquals(1, recorded(sugar).sinceCount.size)
    }

    @Test
    fun aCountedLineLeftOutAndIncludedAgainIsAsked() = runTest {
        val id = approvedBill(billLine(0, "Rice"), billLine(1, "Dal"))
        val rice = links(id)[0].itemUid!!
        edit(id, bills.items(id).map { it.copy(included = it.position != 0) })
        val again = bills.items(id).map { it.copy(included = true) }
        assertEquals(listOf(0), asked(id, again))

        edit(id, again)

        assertEquals(unlinked, links(id)[0])
        assertEquals(0, recorded(rice).sinceCount.size)
    }

    @Test
    fun untrackedAndNotStockLinesAreNotAskedAndAHandPickedItemIsStored() = runTest {
        val brown = addItem("Brown rice")
        val child = db.categoryDao().getAll().first { it.parentId == groceries }.id
        db.stockDao().insertNotStockNames(listOf(NotStockNameEntity("ghee")))
        val id = approvedBill(billLine(0, "Dal"))
        val changed = bills.items(id) + listOf(
            billLine(1, "Soap", category = other),
            billLine(2, "Salt", category = child),
            billLine(3, "Ghee"),
            billLine(4, "Jar", link = StockLink(null, picked = true)),
            billLine(5, "Basmati", link = StockLink(brown, picked = true)),
        )
        assertEquals(listOf(2), asked(id, changed))

        edit(id, changed)

        assertEquals(
            listOf(unlinked, unlinked, unlinked, StockLink(null, true), StockLink(brown, true)),
            links(id).drop(1),
        )
    }

    @Test
    fun anUnlinkedLineGivenAnItemByHandCountsOnce() = runTest {
        val rice = addItem("Rice")
        val (id, changed) = billWithLeftOutRice()
        edit(id, changed)
        val picked = bills.items(id).map {
            if (it.position == 1) it.copy(link = StockLink(rice, picked = true)) else it
        }
        assertEquals(emptyList<Int>(), asked(id, picked))

        edit(id, picked)
        edit(id, bills.items(id))

        assertEquals(StockLink(rice, true), links(id)[1])
        assertEquals(1, recorded(rice).sinceCount.size)
    }

    @Test
    fun aPurchaseBeforeTheItemsLastCountIsNotAsked() = runTest {
        now = Instant.parse("2026-12-08T09:00:00Z")
        addItem("Rice")
        val (id, changed) = billWithLeftOutRice()
        assertEquals(emptyList<Int>(), asked(id, changed))

        edit(id, changed, 1)

        assertEquals(unlinked, links(id)[1])
    }

    @Test
    fun withHouseholdStockOffOrNothingNewNothingIsAsked() = runTest {
        val (id, changed) = billWithLeftOutRice()
        assertEquals(emptyList<Int>(), asked(id, bills.items(id)))
        settings.setHouseholdStock(false)
        assertEquals(emptyList<Int>(), asked(id, changed))

        edit(id, changed, 1)

        assertEquals(unlinked, links(id)[1])
    }

    @Test
    fun aLateFailureOfABillEditChangesNothing() = runTest {
        val (id, changed) = billWithLeftOutRice()
        suspend fun all() = listOf(
            bills.get(id), bills.items(id), items(), entries(), db.entityVersionDao().getAll(),
        )
        val before = all()
        trigger("CREATE TRIGGER forced BEFORE INSERT ON item_rules BEGIN SELECT RAISE(ABORT, 'forced'); END")

        assertRefused { edit(id, changed, 1) }

        assertEquals(before, all())
    }

    @Test
    fun aClosedMonthRefusesABillEditAndChangesNothing() = runTest {
        val (id, changed) = billWithLeftOutRice()
        now = Instant.parse("2027-01-02T09:00:00Z")
        monthLocks.close(YearMonth.of(2026, 12))
        val before = Triple(bills.get(id), bills.items(id), items())

        assertRefused { edit(id, changed, 1) }

        assertEquals(before, Triple(bills.get(id), bills.items(id), items()))
    }

    @Test
    fun anUntickedLineStaysOutAfterAMoveAndBack() = runTest {
        val id = approvedBill(billLine(0, "Rice"), billLine(1, "Dal", included = false))
        val link = links(id)[0]
        edit(id, bills.items(id).map { it.copy(included = true) })
        val entryId = entries().single().id

        transactions.moveSpace(entryId, toPrivate = true)
        spaceState.value = Space.PRIVATE
        assertEquals(unlinked, links(id)[1])
        transactions.moveSpace(entryId, toPrivate = false)
        spaceState.value = Space.SHARED

        assertEquals(listOf(link, unlinked), links(id))
        assertEquals(listOf("Rice"), items().map { it.name })
        assertEquals(listOf("Rice"), items(isPrivate = true).map { it.name })
        assertEquals(1, recorded(link.itemUid!!).sinceCount.size)
    }

    @Test
    fun aMembersBillEditAsksAndLinksNothing() = runTest {
        val (id, changed) = billWithLeftOutRice()
        val before = items()
        mode = AppMode.SHARED
        role = FamilyRole.REVIEWER
        assertEquals(emptyList<Int>(), asked(id, changed))

        edit(id, changed, 1)

        assertEquals(before, items())
        assertEquals(unlinked, links(id)[1])
    }

    @Test
    fun aDeletedBillExpenseIsAskedAboutBeforeItsLinesCountAgain() = runTest {
        suspend fun billWithoutItsRiceExpense(): Pair<Long, String> {
            val id = approvedBill(billLine(0, "Rice"), billLine(1, "Soap", category = other))
            transactions.delete(entries().single { it.billId == id && it.categoryId == groceries }.id)
            return id to links(id)[0].itemUid!!
        }
        val (left, rice) = billWithoutItsRiceExpense()
        assertEquals(0, recorded(rice).sinceCount.size)
        assertEquals(listOf(0), asked(left, bills.items(left)))

        edit(left, bills.items(left))

        assertEquals(unlinked, links(left)[0])
        assertEquals(0, recorded(rice).sinceCount.size)
        assertEquals(emptyList<Int>(), asked(left, bills.items(left)))

        val (added, sameRice) = billWithoutItsRiceExpense()
        assertEquals(rice, sameRice)
        edit(added, bills.items(added), 0)
        edit(added, bills.items(added))

        assertEquals(StockLink(rice, false), links(added)[0])
        assertEquals(1, recorded(rice).sinceCount.size)
    }

    @Test
    fun aBillExpenseMovedToAnotherGroupIsAskedAboutBeforeItsLineCountsAgain() = runTest {
        val id = approvedBill(billLine(0, "Rice"))
        val rice = links(id).single().itemUid!!
        val entry = transactions.get(entries().single().id)!!
        transactions.save(entry.copy(categoryId = other))
        assertEquals(0, recorded(rice).sinceCount.size)
        assertEquals(listOf(0), asked(id, bills.items(id)))

        edit(id, bills.items(id))

        assertEquals(listOf(unlinked), links(id))
        assertEquals(0, recorded(rice).sinceCount.size)
    }

    @Test
    fun ofTwoNewLinesWithOneNameOnlyTheTickedOneIsLinkedAfterAnEarlierLineIsRemoved() = runTest {
        val id = approvedBill(billLine(0, "Dal"), billLine(1, "Oil"))
        val oil = links(id)[1]
        val changed = (bills.items(id).drop(1) + listOf(billLine(1, "Rice"), billLine(2, "Rice")))
            .mapIndexed { index, item -> item.copy(position = index) }
        assertEquals(listOf(1, 2), asked(id, changed))

        edit(id, changed, 2)

        val rice = items().single { it.name == "Rice" }.uid
        assertEquals(listOf(oil, unlinked, StockLink(rice, false)), links(id))
        assertEquals(1, recorded(rice).sinceCount.size)
    }

    @Test
    fun aCorrectedQuantityAndARemovedLineChangeTheRecordedAmount() = runTest {
        val rice = addItem("Rice")
        val id = approvedBill(billLine(0, "Rice").copy(quantityMilli = 5_000), billLine(1, "Dal"))
        assertEquals(5_000L, recorded(rice).milli)

        val corrected = bills.items(id).map { if (it.position == 0) it.copy(quantityMilli = 2_000) else it }
        assertEquals(emptyList<Int>(), asked(id, corrected))
        edit(id, corrected)
        assertEquals(2_000L, recorded(rice).milli)

        edit(id, bills.items(id).drop(1))
        assertEquals(0L, recorded(rice).milli)
    }

    @Test
    fun savedLinesTellWhichLinesOfAnApprovedBillStillHaveAnExpense() = runTest {
        val draft = bills.createDraft(null, cash)
        bills.saveDraft(bills.get(draft)!!, listOf(billLine(0, "Rice")))
        assertEquals(emptyMap<Long, SavedLine>(), bills.savedLines(draft))
        assertEquals(emptyMap<Long, SavedLine>(), bills.savedLines(9_999))

        val id = approvedBill(
            billLine(0, "Rice"), billLine(1, "Soap", category = other), billLine(2, "Dal", included = false),
        )
        val stored = bills.items(id)
        val rice = SavedLine("Rice", groceries, stored[0].link)
        val soap = SavedLine("Soap", other, unlinked)
        val dal = SavedLine("Dal", groceries, unlinked, included = false)
        assertEquals(listOf(rice, soap, dal), stored.map { bills.savedLines(id)[it.id] })

        transactions.delete(entries().single { it.categoryId == groceries }.id)

        assertEquals(
            listOf(rice.copy(hasExpense = false), soap, dal.copy(hasExpense = false)),
            stored.map { bills.savedLines(id)[it.id] },
        )
        spaceState.value = Space.PRIVATE
        assertEquals(emptyMap<Long, SavedLine>(), bills.savedLines(id))
    }
}

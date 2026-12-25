package com.homebudget.app.data.backup

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.InMemoryPreferences
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.CategoryEntity
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FamilyPersonEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.ItemAliasEntity
import com.homebudget.app.data.db.MemberEntity
import com.homebudget.app.data.db.NotStockNameEntity
import com.homebudget.app.data.db.PaymentMethodAccountEntity
import com.homebudget.app.data.db.PaymentMethodEntity
import com.homebudget.app.data.db.PurposeEntity
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.ReminderOccurrenceEntity
import com.homebudget.app.data.db.RewardProgramEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.ShoppingItemEntity
import com.homebudget.app.data.db.StockEventEntity
import com.homebudget.app.data.db.StockUseEntity
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.db.VoucherEntity
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupCodec
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupFile
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.backup.BackupTooLargeException
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.inventory.StockEventKind
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.shopping.ShoppingPriority
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The v8 data in backups (format 11), over an in-memory database. All data is made up. */
@RunWith(AndroidJUnit4::class)
class BackupV11RoundTripTest {

    private class MemoryStorage : BackupStorage {
        val files = HashMap<String, ByteArray>()
        override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
        override suspend fun read(source: String): ByteArray = files.getValue(source)
        override suspend fun delete(target: String) { files.remove(target) }
    }

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var images: BillImageStore
    private lateinit var settings: SettingsRepository
    private val storage = MemoryStorage()
    private val clock = clockAt("2026-11-20T10:00:00Z")
    private lateinit var repos: TestRepositories
    private lateinit var backup: BackupRepository

    private fun clockAt(instant: String): Clock = Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)

    private fun backupAt(at: Clock) = TestRepositories(db, at).backup(storage, settings, images)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        images = BillImageStore(context)
        settings = SettingsRepository(InMemoryPreferences())
        repos = TestRepositories(db, clock)
        backup = repos.backup(storage, settings, images)
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---------------------------------------------------------------- fixture

    private fun day(month: Int, dayOfMonth: Int): Long =
        FloatingTime.toStored(LocalDate.of(2026, month, dayOfMonth).atStartOfDay())

    private fun minute(dayOfNovember: Int, hour: Int, min: Int): Long =
        FloatingTime.toStored(LocalDateTime.of(2026, 11, dayOfNovember, hour, min))

    private fun account(id: Long, name: String, type: AccountType, private: Boolean = false) = AccountEntity(
        id = id, name = name, type = type, openingBalance = 100_000, includeInTotal = true, archived = false,
        sortOrder = id.toInt(), createdAt = 1, updatedAt = 2, uid = "account-$id", isPrivate = private,
    )

    private fun category(id: Long, name: String, parent: Long?, track: Boolean?) = CategoryEntity(
        id = id, name = name, kind = CategoryKind.EXPENSE, iconKey = "misc", colorArgb = 4281236786L,
        sortOrder = id.toInt(), active = true, createdAt = 1, updatedAt = 2, parentId = parent, uid = "category-$id",
        trackStock = track,
    )

    private fun method(id: Long, name: String, type: PaymentMethodType, active: Boolean = true, private: Boolean = false) =
        PaymentMethodEntity(
            id = id, uid = "method-$id", name = name, type = type, active = active, sortOrder = id.toInt(),
            isPrivate = private, createdAt = 1, updatedAt = 2,
        )

    private fun purpose(id: Long, name: String, active: Boolean = true, private: Boolean = false) =
        PurposeEntity(id = id, uid = "purpose-$id", name = name, active = active, isPrivate = private, createdAt = 1, updatedAt = 2)

    private fun expense(
        id: Long, amount: Long, account: Long = 1, category: Long? = 1, private: Boolean = false, refund: Boolean = false,
        method: Long? = null, purpose: Long? = null,
    ) = TransactionEntity(
        id = id, type = TransactionType.EXPENSE, amount = amount, accountId = account, toAccountId = null,
        categoryId = category, isRefund = refund, occurredAt = minute(id.toInt(), 12, 0), note = "", payee = "",
        createdAt = 1, updatedAt = 2, uid = "tx-$id", isPrivate = private, paymentMethodId = method, purposeId = purpose,
    )

    private fun line(id: Long, tx: Long, amount: Long, item: Long?, picked: Boolean, pack: Boolean = false) = ExpenseLineEntity(
        id = id, transactionId = tx, position = id.toInt(), item = "Item $id", categoryId = 2, amount = amount,
        uid = "line-$id", stockItemId = item, stockPicked = picked, packMilli = if (pack) 500_000 else null,
        packUnit = if (pack) StockUnit.G else null,
    )

    private fun billItem(id: Long, bill: Long, item: Long?, picked: Boolean, pack: Boolean = false) = BillItemEntity(
        id = id, billId = bill, position = id.toInt(), description = "Item $id", amount = 2_500, categoryId = 2,
        included = true, uid = "bill-item-$id", stockItemId = item, stockPicked = picked,
        packMilli = if (pack) 500_000 else null, packUnit = if (pack) StockUnit.G else null,
    )

    private fun rule(id: Long, private: Boolean = false, deletedAt: Long? = null, endCycle: Int? = null) = RecurringRuleEntity(
        id = id, uid = "rule-$id", isPrivate = private, createdAt = 1, updatedAt = 2, deletedAt = deletedAt, endCycle = endCycle,
    )

    private fun cardVersion(id: Long, rule: Long, paymentType: CardPaymentType?, reminderDays: Int?, start: Long = day(10, 25)) =
        RecurringRuleVersionEntity(
            id = id, uid = "version-$id", ruleId = rule, effectiveFromCycle = 0, anchorCycle = 0,
            type = TransactionType.TRANSFER, amountMode = AmountMode.VARIABLE, amount = null, accountId = 2, toAccountId = 3,
            categoryId = null, isRefund = false, note = "", payee = "", frequency = Frequency.MONTHLY, interval = 1,
            startAt = start, billOffsetDays = null, createdAt = 1, cardPaymentType = paymentType, reminderDays = reminderDays,
        )

    private fun reminder(
        id: Long, cycle: Int, state: String, fireOn: Long, ruleId: Long = 1, kind: String = "DUE_DATE",
        deliveredOn: Long? = null, at: Long = 5,
    ) = ReminderOccurrenceEntity(
        id = id, uid = "reminder-$id", ruleId = ruleId, cycle = cycle, kind = kind, state = state, fireOn = fireOn,
        deliveredOn = deliveredOn, createdAt = at, updatedAt = at,
    )

    private fun history(id: Long, type: String, uid: String, version: Int, status: String = "APPROVED", kind: String = "EDIT") =
        EntityVersionEntity(
            id = id, entityType = type, entityUid = uid, version = version, status = status,
            baseVersion = (version - 1).coerceAtLeast(0), kind = kind, deleted = false, snapshot = """{"uid":"$uid"}""",
            snapshotFormat = 1, authorId = "member-admin", authorName = "Fake Admin", createdAt = 10, eventUid = "event-$id",
        )

    /** Removes the seeded rows; the fixtures below bring their own. */
    private suspend fun emptyDatabase() {
        db.withTransaction { DataMaintenanceRepository.deleteAllRows(db) }
    }

    private suspend fun insertAccountsAndCategories() {
        db.accountDao().insertAll(
            listOf(
                account(1, "Fake Cash", AccountType.CASH),
                account(2, "Fake Bank", AccountType.SAVINGS),
                account(3, "Fake Card", AccountType.CREDIT_CARD).copy(openingBalance = -30_000),
                account(4, "Fake Own Wallet", AccountType.CASH, private = true),
            ),
        )
        db.categoryDao().insertAll(
            listOf(category(1, "Groceries", null, true), category(2, "Vegetables", 1, false), category(3, "Rent", null, null)),
        )
    }

    /** Every new table has rows, in both spaces. */
    private suspend fun fill() {
        emptyDatabase()
        insertAccountsAndCategories()

        db.paymentMethodDao().insertAll(
            listOf(
                method(1, "Phone app", PaymentMethodType.UPI),
                method(2, "Bank card", PaymentMethodType.CARD),
                method(3, "Unlinked", PaymentMethodType.OTHER),
                method(4, "Old transfer", PaymentMethodType.NET_BANKING, active = false),
                method(5, "Own notes", PaymentMethodType.CASH, private = true),
            ),
        )
        db.paymentMethodDao().insertLinks(
            listOf(
                PaymentMethodAccountEntity(1, methodId = 1, accountId = 1, isDefault = true),
                PaymentMethodAccountEntity(2, methodId = 1, accountId = 2, isDefault = true),
                PaymentMethodAccountEntity(3, methodId = 2, accountId = 1, isDefault = false),
                PaymentMethodAccountEntity(4, methodId = 2, accountId = 3, isDefault = true),
                PaymentMethodAccountEntity(5, methodId = 5, accountId = 4, isDefault = true),
            ),
        )
        db.purposeDao().insertAll(
            listOf(purpose(1, "Trip"), purpose(2, "Trip", private = true), purpose(3, "Old plan", active = false)),
        )

        db.voucherDao().insertAll(
            listOf(
                VoucherEntity(
                    id = 1, uid = "voucher-1", name = "Fake Voucher", merchant = "Fake Mart", valueMinor = 50_000,
                    validFrom = day(11, 1), expiresOn = day(12, 31), createdAt = 1, updatedAt = 2,
                ),
                VoucherEntity(
                    id = 2, uid = "voucher-2", name = "Fake Voucher", state = VoucherState.USED, usedOn = day(11, 10),
                    archived = true, note = "Made up", isPrivate = true, createdAt = 1, updatedAt = 2,
                ),
            ),
        )
        db.rewardProgramDao().insertAll(
            listOf(
                RewardProgramEntity(
                    id = 1, uid = "program-1", name = "Fake Points", points = 1_200, pointsAsOf = day(11, 1),
                    expiresOn = day(12, 31), createdAt = 1, updatedAt = 2,
                ),
                RewardProgramEntity(
                    id = 2, uid = "program-2", name = "Fake Points", active = false, isPrivate = true,
                    createdAt = 1, updatedAt = 2,
                ),
            ),
        )

        val rice = InventoryItemEntity(
            id = 1, uid = "item-1", name = "Rice", nameKey = "rice", unit = StockUnit.KG, categoryId = 2,
            lowStockMilli = 2_000, keepDays = 30, note = "Dry shelf", verified = true, createdAt = 1, updatedAt = 2,
        )
        db.stockDao().insertItems(
            listOf(
                rice,
                rice.copy(id = 2, uid = "item-2", name = "Basmati", nameKey = "basmati", active = false, mergedInto = 1),
                rice.copy(id = 3, uid = "item-3", isPrivate = true, packMilli = 500_000, packUnit = StockUnit.G),
            ),
        )
        db.stockDao().insertUse(
            listOf(
                StockUseEntity(1, itemId = 1, fromDate = day(11, 1), quantityMilli = 500_000, unit = StockUnit.G, days = 1),
                StockUseEntity(2, itemId = 3, fromDate = day(11, 1), quantityMilli = 0, unit = StockUnit.G, days = 1, isPrivate = true),
            ),
        )
        db.stockDao().insertAliases(
            listOf(ItemAliasEntity(1, "chawal", itemId = 1), ItemAliasEntity(2, "chawal", itemId = 3, isPrivate = true)),
        )
        db.stockDao().insertNotStockNames(listOf(NotStockNameEntity("soap"), NotStockNameEntity("soap", isPrivate = true)))
        db.stockDao().insertEvents(
            listOf(
                StockEventEntity(1, "event-uid-1", 1, StockEventKind.COUNT, 10_000, StockUnit.KG, minute(10, 8, 30)),
                StockEventEntity(2, "event-uid-2", 1, StockEventKind.WASTED, 500, StockUnit.KG, minute(10, 8, 30)),
                StockEventEntity(3, "event-uid-3", 3, StockEventKind.COUNT, 0, StockUnit.KG, minute(11, 9, 0), isPrivate = true),
            ),
        )
        db.shoppingDao().insertAll(
            listOf(
                ShoppingItemEntity(
                    id = 1, uid = "entry-1", name = "Rice", quantityMilli = 5_000, unit = StockUnit.KG,
                    priority = ShoppingPriority.MUST_BUY, categoryId = 2, buyBy = day(12, 21), stockItemId = 1,
                    createdAt = 1, updatedAt = 2,
                ),
                ShoppingItemEntity(
                    id = 2, uid = "entry-2", name = "Rice", priority = ShoppingPriority.NEEDED, stockItemId = 3,
                    isPrivate = true, createdAt = 1, updatedAt = 2,
                ),
                ShoppingItemEntity(id = 3, uid = "entry-3", name = "Candles", priority = ShoppingPriority.NICE_TO_HAVE, createdAt = 1, updatedAt = 2),
            ),
        )

        val bill = BillEntity(
            id = 1, merchant = "Fake Mart", billDate = minute(2, 18, 30), total = 5_000, accountId = 1, imageFile = null,
            ocrText = null, status = BillStatus.DRAFT, createdAt = 1, updatedAt = 2, uid = "bill-1",
            paymentMethodId = 1, purposeId = 1,
        )
        db.billDao().insertAll(
            listOf(bill, bill.copy(id = 2, uid = "bill-2", accountId = 4, isPrivate = true, paymentMethodId = 5, purposeId = 2)),
        )
        db.billDao().insertItems(
            listOf(billItem(1, 1, item = 1, picked = true, pack = true), billItem(2, 1, item = null, picked = true)),
        )

        db.recurringDao().insertAll(listOf(rule(1), rule(2), rule(3, private = true)))
        db.recurringDao().insertVersions(
            listOf(
                cardVersion(1, 1, CardPaymentType.STATEMENT_DUE, reminderDays = 3),
                cardVersion(2, 2, CardPaymentType.FULL_OUTSTANDING, reminderDays = null),
                cardVersion(3, 3, null, reminderDays = 0).copy(
                    type = TransactionType.EXPENSE, amountMode = AmountMode.FIXED, amount = 900, accountId = 4,
                    toAccountId = null, categoryId = 3,
                ),
            ),
        )
        db.reminderDao().insertAll(
            listOf(
                reminder(1, 0, "DELIVERED", day(10, 22), deliveredOn = day(10, 22)),
                reminder(2, 1, "SNOOZED", day(12, 1), deliveredOn = day(11, 19)),
                reminder(3, 2, "CANCELLED", day(12, 22)),
                reminder(4, 3, "SKIPPED_ON_RESTORE", day(11, 1)),
                reminder(5, 0, "DELIVERED", day(10, 25), ruleId = 3, kind = "BILL_DATE", deliveredOn = day(10, 25)),
            ),
        )

        db.transactionDao().insertAll(
            listOf(
                expense(1, 20_000, category = null, method = 1, purpose = 1),
                expense(2, 700, method = 4, purpose = 3),
                expense(3, 300, refund = true, purpose = 1),
                expense(4, 1_500, account = 4, category = null, private = true, method = 5, purpose = 2),
                expense(5, 400).copy(type = TransactionType.TRANSFER, toAccountId = 2, categoryId = null),
            ),
        )
        db.expenseLineDao().insertAll(
            listOf(
                line(1, 1, 12_000, item = 1, picked = true, pack = true),
                line(2, 1, 8_000, item = null, picked = true),
                line(3, 4, 1_500, item = 3, picked = false),
            ),
        )
        db.familyAllocationDao().insertPeople(
            listOf(
                FamilyPersonEntity(1, "Fake Person A", true, 1, 2, "person-a", sortOrder = 1),
                FamilyPersonEntity(2, "Fake Person B", false, 1, 2, "person-b", sortOrder = 0),
            ),
        )
        db.entityVersionDao().insertAll(listOf(history(1, "transaction", "tx-1", 1, kind = "ADD_FROM_MOVE")))
    }

    private suspend fun dump(): Map<String, List<Any>> = mapOf(
        "accounts" to db.accountDao().getAll().sortedBy { it.id },
        "categories" to db.categoryDao().getAll().sortedBy { it.id },
        "transactions" to db.transactionDao().getAll().sortedBy { it.id },
        "expenseLines" to db.expenseLineDao().getAll().sortedBy { it.id },
        "bills" to db.billDao().getAll().sortedBy { it.id },
        "billItems" to db.billDao().getAllItems().sortedBy { it.id },
        "rules" to db.recurringDao().getAll().sortedBy { it.id },
        "ruleVersions" to db.recurringDao().getAllVersions().sortedBy { it.id },
        "people" to db.familyAllocationDao().getAllPeopleForBackup().sortedBy { it.id },
        "versions" to db.entityVersionDao().getAll().sortedBy { it.id },
    ) + newTables()

    private suspend fun newTables(): Map<String, List<Any>> = mapOf(
        "vouchers" to db.voucherDao().getAll().sortedBy { it.id },
        "rewardPrograms" to db.rewardProgramDao().getAll().sortedBy { it.id },
        "stockItems" to db.stockDao().getAllItems().sortedBy { it.id },
        "stockUse" to db.stockDao().getAllUse().sortedBy { it.id },
        "aliases" to db.stockDao().getAllAliases().sortedBy { it.id },
        "notStock" to db.stockDao().getAllNotStockNames().sortedBy { "${it.isPrivate}${it.key}" },
        "stockEvents" to db.stockDao().getAllEvents().sortedBy { it.id },
        "shopping" to db.shoppingDao().getAll().sortedBy { it.id },
        "methods" to db.paymentMethodDao().getAll().sortedBy { it.id },
        "methodLinks" to db.paymentMethodDao().getAllLinks().sortedBy { it.id },
        "purposes" to db.purposeDao().getAll().sortedBy { it.id },
        "reminders" to db.reminderDao().getAll().sortedBy { it.id },
    )

    private fun assertSameDump(expected: Map<String, List<Any>>, actual: Map<String, List<Any>>) {
        assertEquals(expected.keys, actual.keys)
        expected.forEach { (table, rows) -> assertEquals("table $table", rows, actual.getValue(table)) }
    }

    private suspend fun export(name: String, from: BackupRepository = backup): BackupFile {
        val result = from.exportTo(name)
        assertTrue(result.toString(), result is ExportResult.Saved)
        val decoded = from.inspect(name)
        assertTrue(decoded.toString(), decoded is BackupDecodeResult.Valid)
        return (decoded as BackupDecodeResult.Valid).file
    }

    // ---------------------------------------------------------------- round trip

    @Test
    fun everyNewTableInBothSpacesSurvivesExportClearAndRestore() = runTest {
        fill()
        val before = dump()
        before.forEach { (table, rows) -> assertTrue(table, rows.isNotEmpty()) }
        val file = export("v11")
        assertEquals(11, file.formatVersion)
        val stored = storage.files.getValue("v11")
        assertEquals("the file is a ZIP", listOf('P'.code.toByte(), 'K'.code.toByte()), stored.take(2))

        repos.maintenance(images).clearAllData()
        newTables().forEach { (table, rows) -> assertTrue(table, rows.isEmpty()) }
        assertEquals(listOf("Groceries"), db.categoryDao().getAll().filter { it.trackStock == true }.map { it.name })

        backup.restore(file)
        assertSameDump(before, dump())
        assertEquals(file, backup.createSnapshot())
        assertEquals(listOf(1L, 2L), db.stockDao().getAllEvents().filter { it.itemId == 1L }.map { it.id }.sorted())
        assertEquals(listOf("ADD_FROM_MOVE"), db.entityVersionDao().getAll().map { it.kind })

        backup.restore(file)
        assertSameDump(before, dump())
    }

    @Test
    fun recordsOfADeletedRuleStayInTheBackupAlsoAfterTheClockWasSetBack() = runTest {
        emptyDatabase()
        insertAccountsAndCategories()
        // Cycle 0 is 22 June 2026, so cycle 5 is 22 November, two days after "today"; the rule then ends there.
        val deletedAt = clock.millis()
        db.recurringDao().insertAll(listOf(rule(1, deletedAt = deletedAt, endCycle = 5)))
        db.recurringDao().insertVersions(listOf(cardVersion(1, 1, null, reminderDays = 3, start = day(6, 22))))
        db.reminderDao().insertAll(
            listOf(
                reminder(1, 5, "DELIVERED", day(11, 19), deliveredOn = day(11, 19), at = deletedAt),
                reminder(2, 5, "CANCELLED", day(11, 19), kind = "BILL_DATE", at = deletedAt),
                reminder(3, 6, "SNOOZED", day(12, 19), at = deletedAt),
                reminder(4, 7, "SKIPPED_ON_RESTORE", day(1, 19), at = deletedAt),
            ),
        )
        val records = db.reminderDao().getAll().sortedBy { it.id }

        val file = export("deleted-rule")
        backup.restore(file)
        assertEquals(records, db.reminderDao().getAll().sortedBy { it.id })

        val earlier = backupAt(clockAt("2026-01-01T10:00:00Z"))
        val again = export("clock-set-back", earlier)
        earlier.restore(again)
        assertEquals(records, db.reminderDao().getAll().sortedBy { it.id })
    }

    // ---------------------------------------------------------------- snoozed reminders on restore

    /** Restores at [instant] three snoozed records, for 19, 20 and 21 November 2026; gives their states in that order. */
    private suspend fun statesAfterRestoreAt(instant: String, zone: ZoneOffset = ZoneOffset.UTC): List<String> {
        emptyDatabase()
        insertAccountsAndCategories()
        db.recurringDao().insertAll(listOf(rule(1)))
        db.recurringDao().insertVersions(listOf(cardVersion(1, 1, null, reminderDays = 3)))
        db.reminderDao().insertAll(
            listOf(
                reminder(1, 0, "SNOOZED", day(11, 19)),
                reminder(2, 1, "SNOOZED", day(11, 20)),
                reminder(3, 2, "SNOOZED", day(11, 21)),
            ),
        )
        val file = export("snoozed")
        val at = Clock.fixed(Instant.parse(instant), zone)
        backupAt(at).restore(file)
        assertEquals(at.millis().toString(), db.syncStateDao().get(REMINDERS_NOT_BEFORE_KEY)?.value)
        return db.reminderDao().getAll().sortedBy { it.id }.map { it.state }
    }

    @Test
    fun restoredAtTenTheSnoozedRemindersOfYesterdayAndTodayAreSkipped() = runTest {
        assertEquals(
            listOf("SKIPPED_ON_RESTORE", "SKIPPED_ON_RESTORE", "SNOOZED"),
            statesAfterRestoreAt("2026-11-20T10:00:00Z"),
        )
    }

    @Test
    fun restoredAtExactlyNineTodaysSnoozedReminderIsSkipped() = runTest {
        assertEquals(
            listOf("SKIPPED_ON_RESTORE", "SKIPPED_ON_RESTORE", "SNOOZED"),
            statesAfterRestoreAt("2026-11-20T09:00:00Z"),
        )
    }

    @Test
    fun restoredAtEightTodaysAndTomorrowsSnoozedRemindersStay() = runTest {
        assertEquals(listOf("SKIPPED_ON_RESTORE", "SNOOZED", "SNOOZED"), statesAfterRestoreAt("2026-11-20T08:00:00Z"))
    }

    @Test
    fun nineOClockIsTakenInThePhonesZone() = runTest {
        // 15:00 UTC is 08:00 at seven hours behind.
        assertEquals(
            listOf("SKIPPED_ON_RESTORE", "SNOOZED", "SNOOZED"),
            statesAfterRestoreAt("2026-11-20T15:00:00Z", ZoneOffset.ofHours(-7)),
        )
    }

    @Test
    fun nineOClockInThePhonesZoneSkipsTodaysSnoozedReminder() = runTest {
        assertEquals(
            listOf("SKIPPED_ON_RESTORE", "SKIPPED_ON_RESTORE", "SNOOZED"),
            statesAfterRestoreAt("2026-11-20T16:00:00Z", ZoneOffset.ofHours(-7)),
        )
    }

    /** Each reading is a minute later than the one before. */
    private class SteppingClock(private var next: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = next.also { next = it.plusSeconds(60) }
    }

    @Test
    fun oneRestoreReadsOneTimeForTheMarkerAndTheReminders() = runTest {
        emptyDatabase()
        insertAccountsAndCategories()
        db.recurringDao().insertAll(listOf(rule(1)))
        db.recurringDao().insertVersions(listOf(cardVersion(1, 1, null, reminderDays = 3)))
        db.reminderDao().insertAll(listOf(reminder(1, 1, "SNOOZED", day(11, 20))))
        val file = export("one-time")
        val start = Instant.parse("2026-11-20T08:59:00Z")

        backupAt(SteppingClock(start)).restore(file)

        assertEquals(start.toEpochMilli().toString(), db.syncStateDao().get(REMINDERS_NOT_BEFORE_KEY)?.value)
        assertEquals(listOf("SNOOZED"), db.reminderDao().getAll().map { it.state })
    }

    // ---------------------------------------------------------------- size limit

    @Test
    fun anExportOverTheUnpackedLimitIsTooLargeAndWritesNothing() = runTest {
        fill()
        backup.maxUnpackedBytes = 64

        val result = backup.exportTo("too-large")

        assertTrue(result.toString(), result is ExportResult.TooLarge)
        assertTrue((result as ExportResult.TooLarge).sizeBytes > 64)
        assertTrue(storage.files.isEmpty())
    }

    @Test
    fun encodingOverASmallLimitIsTooLargeAndNothingIsWritten() = runTest {
        fill()
        val snapshot = backup.createSnapshot()
        listOf<() -> Unit>(
            { BackupCodec.encode(snapshot, maxBytes = 64) },
            { BackupCodec.encode(snapshot, maxUnpackedBytes = 64) },
        ).forEach { encode ->
            try {
                encode()
                fail("expected BackupTooLargeException")
            } catch (e: BackupTooLargeException) {
                assertTrue(e.sizeBytes > 64)
            }
        }
        assertTrue(storage.files.isEmpty())
    }

    // ---------------------------------------------------------------- Family Admin restore

    private suspend fun becomeFamilyAdmin() {
        db.memberDao().insert(MemberEntity("member-admin", "admin@example.invalid", "Fake Admin", "ADMIN", true, 1, "0.6.0", 1))
        settings.setAppMode(AppMode.SHARED)
        settings.setCurrentMemberId("member-admin")
    }

    @Test
    fun aFamilyAdminRestoreNumbersEachRecordFromItsLatestApprovedVersion() = runTest {
        emptyDatabase()
        insertAccountsAndCategories()
        db.transactionDao().insertAll(listOf(expense(1, 100), expense(2, 200), expense(3, 300)))
        becomeFamilyAdmin()
        db.entityVersionDao().insertAll(
            listOf(
                history(1, "account", "account-1", 1, kind = "ADD"),
                history(2, "account", "account-1", 2),
                history(3, "account", "account-1", 3, status = "PENDING"),
                history(4, "category", "category-1", 1, kind = "ADD"),
                history(5, "category", "category-1", 5, kind = "MERGED_REQUEST"),
                history(6, "transaction", "tx-1", 4),
                history(7, "transaction", "tx-1", 7, status = "REJECTED"),
                history(8, "transaction", "tx-2", 1, status = "PENDING", kind = "ADD"),
                // The same uid under another type says nothing about the transaction.
                history(9, "bill", "tx-3", 9),
            ),
        )
        val file = export("family")

        backup.restore(file)

        val restored = db.entityVersionDao().getAll().filter { it.kind == "RESTORE" }
        fun numbers(type: String, uid: String) =
            restored.single { it.entityType == type && it.entityUid == uid }.let { it.version to it.baseVersion }
        assertEquals(3 to 2, numbers("account", "account-1"))
        assertEquals(2 to 1, numbers("category", "category-1"))
        assertEquals(5 to 4, numbers("transaction", "tx-1"))
        assertEquals(1 to 0, numbers("transaction", "tx-2"))
        assertEquals(1 to 0, numbers("transaction", "tx-3"))
        assertEquals(1 to 0, numbers("account", "account-2"))
        assertTrue(restored.all { it.authorId == "member-admin" && it.authorName == "Fake Admin" && it.createdAt == clock.millis() })
        // The file's own versions are kept beside the new ones.
        assertEquals((1L..9L).toList(), db.entityVersionDao().getAll().filter { it.kind != "RESTORE" }.map { it.id }.sorted())
    }

    @Test
    fun aFamilyAdminRestoreOfThousandsOfVersionsFinishes() = runTest {
        emptyDatabase()
        insertAccountsAndCategories()
        val records = 500
        val perRecord = 8
        db.transactionDao().insertAll((1..records).map { expense(1, 100).copy(id = it.toLong(), uid = "tx-$it") })
        becomeFamilyAdmin()
        db.entityVersionDao().insertAll(
            (0 until records * perRecord).map { n ->
                history(n + 1L, "transaction", "tx-${n / perRecord + 1}", n % perRecord + 1)
            },
        )
        val file = export("large")

        val started = System.nanoTime()
        backup.restore(file)
        println("Family Admin restore of ${records * perRecord} versions took ${(System.nanoTime() - started) / 1_000_000} ms")

        val restored = db.entityVersionDao().getAll().filter { it.kind == "RESTORE" && it.entityType == "transaction" }
        assertEquals(records, restored.size)
        assertTrue(restored.all { it.version == 9 && it.baseVersion == 8 })
    }
}

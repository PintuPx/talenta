package com.homebudget.app

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.LegacyRule
import com.homebudget.app.domain.recurring.LegacyRuleMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Validates every exported schema version migrates to the current one with the registered migrations.
 * Requires a device/emulator (instrumented). When adding schema version N, add a test that creates
 * version N-1, inserts representative rows, migrates, and verifies data (balances must be unchanged).
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val dbName = "migration-test"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun allMigrationsReachCurrentSchema() {
        helper.createDatabase(dbName, 1).apply {
            execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at) VALUES (1,'Cash','CASH',1000,1,0,0,0,0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at) VALUES (1,'Food','EXPENSE','groceries',4281236786,0,1,0,0)")
            execSQL("INSERT INTO transactions (id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, created_at, updated_at) VALUES (1,'EXPENSE',250,1,NULL,1,0,1763000000,'lunch','Shop',0,0)")
            close()
        }
        helper.runMigrationsAndValidate(dbName, AppDatabase.VERSION, true, *AppDatabase.MIGRATIONS)

        val db = Room.databaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()
        db.openHelper.writableDatabase.query("SELECT opening_balance FROM accounts WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(1000L, it.getLong(0))
        }
        db.openHelper.writableDatabase.query("SELECT amount, is_private, uid FROM transactions WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(250L, it.getLong(0))
            assertEquals(0, it.getInt(1))
            assertTrue(it.getString(2).isNotBlank())
        }
        db.openHelper.writableDatabase.query(
            "SELECT version FROM entity_versions WHERE entity_type = 'transaction' AND entity_uid = " +
                "(SELECT uid FROM transactions WHERE id = 1)",
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals(1, it.getInt(0))
        }
        db.close()
    }

    @Test
    fun migrate3To4PreservesRowsAndCreatesUidBasedInitialHistory() {
        val name = "migration-3-4-data"
        helper.createDatabase(name, 3).apply {
            execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at) VALUES (1,'Cash','CASH',1000,1,0,0,0,0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id) VALUES (1,'Food','EXPENSE','groceries',4281236786,0,1,0,0,NULL)")
            execSQL("INSERT INTO bills (id, merchant, bill_date, total, account_id, image_file, ocr_text, status, created_at, updated_at) VALUES (1,'Shop',1763000000,250,1,NULL,NULL,'POSTED',0,0)")
            execSQL("INSERT INTO transactions (id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, created_at, updated_at, bill_id, recurring_id) VALUES (1,'EXPENSE',250,1,NULL,1,0,1763000000,'food','Shop',0,0,1,NULL)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 4, true, AppDatabase.MIGRATION_3_4)
        val accountUid = db.query("SELECT uid FROM accounts WHERE id = 1").use {
            it.moveToFirst()
            it.getString(0)
        }
        val categoryUid = db.query("SELECT uid FROM categories WHERE id = 1").use {
            it.moveToFirst()
            it.getString(0)
        }
        val transactionUid = db.query("SELECT uid, is_private FROM transactions WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(it.getColumnIndexOrThrow("is_private")))
            it.getString(it.getColumnIndexOrThrow("uid"))
        }
        db.query("SELECT account_id, category_id, bill_id FROM transactions WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(1L, it.getLong(0))
            assertEquals(1L, it.getLong(1))
            assertEquals(1L, it.getLong(2))
        }
        db.query("SELECT snapshot FROM entity_versions WHERE entity_type = 'transaction' AND entity_uid = ?", arrayOf(transactionUid)).use {
            it.moveToFirst()
            val snapshot = it.getString(0)
            assertTrue(snapshot.contains(accountUid))
            assertTrue(snapshot.contains(categoryUid))
        }
        db.query("SELECT COUNT(*) FROM entity_versions WHERE version = 1 AND status = 'APPROVED'").use {
            it.moveToFirst()
            assertTrue(it.getInt(0) >= 4)
        }
        db.close()
    }

    @Test
    fun migrate4To5PreservesRecurringRuleAndDefaultsAmountChangesOff() {
        val name = "migration-4-5-data"
        helper.createDatabase(name, 4).apply {
            execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at, uid, is_private) VALUES (1,'Cash','CASH',1000,1,0,0,0,0,'cash-uid',0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id, uid) VALUES (1,'Food','EXPENSE','groceries',4281236786,0,1,0,0,NULL,'food-uid')")
            execSQL("INSERT INTO recurring_rules (id, type, amount, account_id, to_account_id, category_id, is_refund, note, payee, frequency, repeat_interval, start_at, posted_count, active, created_at, updated_at, uid, is_private) VALUES (1,'EXPENSE',500,1,NULL,1,0,'','Rent','MONTHLY',1,1763000000,0,1,0,0,'rent-uid',0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 5, true, AppDatabase.MIGRATION_4_5)
        db.query("SELECT amount, uid, is_private, amount_changes FROM recurring_rules WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(500L, it.getLong(0))
            assertEquals("rent-uid", it.getString(1))
            assertEquals(0, it.getInt(2))
            assertEquals(0, it.getInt(3))
        }
        db.close()
    }

    /** v5 -> v6 keeps every row, adds an empty expense_lines table and marks bills with a photo as scanned. */
    @Test
    fun migrate5To6KeepsRowsAddsExpenseLinesAndMarksPhotoBillsScanned() {
        val name = "migration-5-6-data"
        helper.createDatabase(name, 5).apply {
            execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at, uid, is_private) VALUES (1,'Cash','CASH',1000,1,0,0,0,0,'cash-uid',0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id, uid) VALUES (1,'Food','EXPENSE','groceries',4281236786,0,1,0,0,NULL,'food-uid')")
            execSQL("INSERT INTO bills (id, merchant, bill_date, total, account_id, image_file, ocr_text, status, created_at, updated_at, uid, is_private) VALUES (1,'Shop',1763000000,250,1,'photo-1.jpg',NULL,'POSTED',0,0,'bill-photo-uid',0)")
            execSQL("INSERT INTO bills (id, merchant, bill_date, total, account_id, image_file, ocr_text, status, created_at, updated_at, uid, is_private) VALUES (2,'Kiosk',1763000000,100,1,NULL,NULL,'DRAFT',0,0,'bill-plain-uid',0)")
            execSQL("INSERT INTO transactions (id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, created_at, updated_at, bill_id, recurring_id, uid, is_private) VALUES (1,'EXPENSE',250,1,NULL,1,0,1763000000,'food','Shop',0,0,1,NULL,'tx-uid',0)")
            execSQL("INSERT INTO bill_items (id, bill_id, position, description, amount, category_id, included, uid) VALUES (1,1,0,'Rice',250,1,1,'item-uid')")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 6, true, AppDatabase.MIGRATION_5_6)

        db.query("SELECT amount, category_id, bill_id, uid FROM transactions WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            assertEquals(250L, it.getLong(0))
            assertEquals(1L, it.getLong(1))
            assertEquals(1L, it.getLong(2))
            assertEquals("tx-uid", it.getString(3))
        }
        db.query("SELECT COUNT(*) FROM expense_lines").use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
        db.query("SELECT image_file, scanned, receipt_number, keep_until, uid FROM bills ORDER BY id").use {
            assertEquals(2, it.count)
            assertTrue(it.moveToFirst())
            assertEquals("photo-1.jpg", it.getString(0))
            assertEquals(1, it.getInt(1))
            assertTrue(it.isNull(2))
            assertTrue(it.isNull(3))
            assertEquals("bill-photo-uid", it.getString(4))
            assertTrue(it.moveToNext())
            assertTrue(it.isNull(0))
            assertEquals(0, it.getInt(1))
            assertTrue(it.isNull(2))
            assertTrue(it.isNull(3))
            assertEquals("bill-plain-uid", it.getString(4))
        }
        db.query("SELECT description, amount, uid, quantity_milli, unit, system_added FROM bill_items WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            assertEquals("Rice", it.getString(0))
            assertEquals(250L, it.getLong(1))
            assertEquals("item-uid", it.getString(2))
            assertTrue(it.isNull(3))
            assertTrue(it.isNull(4))
            assertEquals(0, it.getInt(5))
        }
        // The new table works: a line can be inserted for the expense.
        db.execSQL("INSERT INTO expense_lines (id, transaction_id, position, item, category_id, amount, uid) VALUES (1,1,0,'Rice',1,250,'line-uid')")
        db.query("SELECT COUNT(*) FROM expense_lines").use {
            assertTrue(it.moveToFirst())
            assertEquals(1, it.getInt(0))
        }
        db.close()
    }

    /** Inserts v3-shaped rows (3.json): account, expense category, one recurring rule, one transaction linked to it. */
    private fun createV3WithRecurringRule(name: String) {
        helper.createDatabase(name, 3).apply {
            execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at) VALUES (1,'Test Cash','CASH',5000000,1,0,0,0,0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id) VALUES (1,'Housing','EXPENSE','groceries',4281236786,0,1,0,0,NULL)")
            execSQL("INSERT INTO recurring_rules (id, type, amount, account_id, to_account_id, category_id, is_refund, note, payee, frequency, repeat_interval, start_at, posted_count, active, created_at, updated_at) VALUES (1,'EXPENSE',1500000,1,NULL,1,0,'monthly rent','Test Rent','MONTHLY',1,1763000000,3,1,0,0)")
            execSQL("INSERT INTO transactions (id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, created_at, updated_at, bill_id, recurring_id) VALUES (1,'EXPENSE',1500000,1,NULL,1,0,1763000000,'monthly rent','Test Rent',0,0,NULL,1)")
            close()
        }
    }

    /** Regression: v3 -> v4 used to crash on any recurring_rules row (read amount_changes before it existed). */
    @Test
    fun migrate3To4WithRecurringRuleCreatesInitialHistory() {
        val name = "migration-3-4-recurring"
        createV3WithRecurringRule(name)
        val db = helper.runMigrationsAndValidate(name, 4, true, AppDatabase.MIGRATION_3_4)

        val accountUid = db.query("SELECT uid FROM accounts WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            it.getString(0)
        }
        assertTrue(accountUid.isNotBlank())

        val ruleUid = db.query(
            "SELECT amount, payee, frequency, posted_count, is_private, uid FROM recurring_rules WHERE id = 1",
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals(1500000L, it.getLong(0))
            assertEquals("Test Rent", it.getString(1))
            assertEquals("MONTHLY", it.getString(2))
            assertEquals(3, it.getInt(3))
            assertEquals(0, it.getInt(4))
            assertTrue(it.getString(5).isNotBlank())
            it.getString(5)
        }

        db.query(
            "SELECT version, status, snapshot FROM entity_versions WHERE entity_type = 'recurring_rule' AND entity_uid = ?",
            arrayOf(ruleUid),
        ).use {
            assertEquals(1, it.count)
            assertTrue(it.moveToFirst())
            assertEquals(1, it.getInt(0))
            assertEquals("APPROVED", it.getString(1))
            val snapshot = org.json.JSONObject(it.getString(2))
            assertEquals(false, snapshot.getBoolean("amountChanges"))
            assertEquals(accountUid, snapshot.getString("accountUid"))
            assertEquals(1500000L, snapshot.getLong("amount"))
        }

        db.query("SELECT recurring_id FROM transactions WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            assertEquals(1L, it.getLong(0))
        }
        db.close()
    }

    /** Same v3 data carried through both migrations: the rule survives and amount_changes defaults to off. */
    @Test
    fun migrate3To5WithRecurringRuleKeepsDataAndDefaultsAmountChangesOff() {
        val name = "migration-3-5-recurring"
        createV3WithRecurringRule(name)
        val db = helper.runMigrationsAndValidate(name, 5, true, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)

        db.query("SELECT amount, payee, frequency, posted_count, is_private, amount_changes, uid FROM recurring_rules WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            assertEquals(1500000L, it.getLong(0))
            assertEquals("Test Rent", it.getString(1))
            assertEquals("MONTHLY", it.getString(2))
            assertEquals(3, it.getInt(3))
            assertEquals(0, it.getInt(4))
            assertEquals(0, it.getInt(5))
            assertTrue(it.getString(6).isNotBlank())
        }
        db.query("SELECT recurring_id, amount FROM transactions WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            assertEquals(1L, it.getLong(0))
            assertEquals(1500000L, it.getLong(1))
        }
        db.close()
    }

    /** v1 -> v2 keeps every Phase 1 row and balance, and adds grocery groups under an existing Groceries. */
    @Test
    fun migrate1To2KeepsDataAndAddsGroceryGroups() {
        val name = "migration-1-2"
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at) VALUES (1,'Cash','CASH',1000,1,0,0,0,0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at) VALUES (1,'Groceries','EXPENSE','groceries',4281236786,0,1,0,0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at) VALUES (2,'Salary','INCOME','salary',4281236786,0,1,0,0)")
            execSQL("INSERT INTO transactions (id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, created_at, updated_at) VALUES (1,'EXPENSE',250,1,NULL,1,0,1763000000,'veg','',0,0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 2, true, AppDatabase.MIGRATION_1_2)

        db.query("SELECT amount, category_id, bill_id FROM transactions WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(250L, it.getLong(0))
            assertEquals(1L, it.getLong(1))
            assertEquals(true, it.isNull(2))
        }
        db.query("SELECT COUNT(*) FROM categories WHERE parent_id = 1").use {
            it.moveToFirst()
            assertEquals(10, it.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM categories WHERE parent_id IS NULL").use {
            it.moveToFirst()
            assertEquals(2, it.getInt(0))
        }
        db.close()
    }

    /** v2 -> v3 keeps every row (including bills) and adds an empty recurring_rules table. */
    @Test
    fun migrate2To3KeepsDataAndAddsRecurringRules() {
        val name = "migration-2-3"
        helper.createDatabase(name, 2).apply {
            execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at) VALUES (1,'Cash','CASH',1000,1,0,0,0,0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id) VALUES (1,'Groceries','EXPENSE','groceries',4281236786,0,1,0,0,NULL)")
            execSQL("INSERT INTO bills (id, merchant, bill_date, total, account_id, image_file, ocr_text, status, created_at, updated_at) VALUES (1,'Shop',1763000000,250,1,NULL,NULL,'POSTED',0,0)")
            execSQL("INSERT INTO transactions (id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, created_at, updated_at, bill_id) VALUES (1,'EXPENSE',250,1,NULL,1,0,1763000000,'veg','',0,0,1)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 3, true, AppDatabase.MIGRATION_2_3)

        db.query("SELECT amount, bill_id, recurring_id FROM transactions WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(250L, it.getLong(0))
            assertEquals(1L, it.getLong(1))
            assertEquals(true, it.isNull(2))
        }
        db.query("SELECT COUNT(*) FROM recurring_rules").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
        // The new foreign key works: a rule can be inserted and linked.
        db.execSQL("INSERT INTO recurring_rules (id, type, amount, account_id, to_account_id, category_id, is_refund, note, payee, frequency, repeat_interval, start_at, posted_count, active, created_at, updated_at) VALUES (1,'EXPENSE',500,1,NULL,1,0,'','Rent','MONTHLY',1,1763000000,0,1,0,0)")
        db.execSQL("UPDATE transactions SET recurring_id = 1 WHERE id = 1")
        db.close()
    }

    // ---------------------------------------------------------------- v6 -> v7 (0.5.0)

    private fun floating(t: LocalDateTime): Long = t.toEpochSecond(ZoneOffset.UTC)

    // Made-up v6 data: a fixed monthly rule on the 31st (5 posted), a changing-amount private weekly rule (0 posted),
    // a paused rule (3 posted), and one rule with no linked entry; two entries linked to rules, one not linked.
    private val m67Rule1Start = LocalDateTime.of(2026, 1, 31, 9, 0)
    private val m67Rule2Start = LocalDateTime.of(2026, 3, 2, 8, 30)
    private val m67Rule3Start = LocalDateTime.of(2026, 2, 10, 18, 0)

    private fun createV6Fixture(name: String): SupportSQLiteDatabase = helper.createDatabase(name, 6).apply {
        execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at, uid, is_private) VALUES (1,'Cash','CASH',1000,1,0,0,0,0,'cash-uid',0)")
        execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at, uid, is_private) VALUES (2,'Card','CREDIT_CARD',-300,1,0,1,0,0,'card-uid',0)")
        execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id, uid) VALUES (1,'Rent','EXPENSE','home',4281236786,0,1,0,0,NULL,'rent-cat-uid')")
        val cols = "id, type, amount, account_id, to_account_id, category_id, is_refund, note, payee, frequency, repeat_interval, " +
            "start_at, posted_count, active, created_at, updated_at, uid, is_private, amount_changes"
        execSQL("INSERT INTO recurring_rules ($cols) VALUES (1,'EXPENSE',50000,1,NULL,1,0,'flat','Landlord','MONTHLY',1,${floating(m67Rule1Start)},5,1,10,20,'rule-1-uid',0,0)")
        execSQL("INSERT INTO recurring_rules ($cols) VALUES (2,'EXPENSE',1200,2,NULL,1,0,'','Gym','WEEKLY',2,${floating(m67Rule2Start)},0,1,11,21,'rule-2-uid',1,1)")
        execSQL("INSERT INTO recurring_rules ($cols) VALUES (3,'TRANSFER',700,1,2,NULL,0,'','','YEARLY',1,${floating(m67Rule3Start)},3,0,12,1234567,'rule-3-uid',0,0)")
        val tcols = "id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, created_at, updated_at, bill_id, recurring_id, uid, is_private"
        execSQL("INSERT INTO transactions ($tcols) VALUES (1,'EXPENSE',50000,1,NULL,1,0,1763000000,'','Landlord',0,0,NULL,1,'tx-1-uid',0)")
        execSQL("INSERT INTO transactions ($tcols) VALUES (2,'TRANSFER',700,1,2,NULL,0,1763000100,'','',0,0,NULL,3,'tx-2-uid',0)")
        execSQL("INSERT INTO transactions ($tcols) VALUES (3,'EXPENSE',250,1,NULL,1,0,1763000200,'lunch','Shop',0,0,NULL,NULL,'tx-3-uid',0)")
    }

    private fun SupportSQLiteDatabase.longs(sql: String): List<Long> =
        query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    private fun SupportSQLiteDatabase.strings(sql: String): List<String> =
        query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    /** Everything the v6 -> v7 migration must give, whichever way foreign keys were set. */
    private fun verifyV7Fixture(db: SupportSQLiteDatabase) {
        // Headers: ids, uids, space and audit kept; Ask me first; tracked from the posted count; not deleted.
        db.query(
            "SELECT id, uid, is_private, created_at, updated_at, execution_mode, tracked_from_cycle, deleted_at, end_cycle " +
                "FROM recurring_rules ORDER BY id",
        ).use { c ->
            val expected = listOf(
                listOf(1L, "rule-1-uid", 0L, 10L, 20L, "ASK", 5L),
                listOf(2L, "rule-2-uid", 1L, 11L, 21L, "ASK", 0L),
                listOf(3L, "rule-3-uid", 0L, 12L, 1234567L, "ASK", 3L),
            )
            assertEquals(3, c.count)
            expected.forEach { row ->
                assertTrue(c.moveToNext())
                assertEquals(row[0], c.getLong(0))
                assertEquals(row[1], c.getString(1))
                assertEquals(row[2], c.getLong(2))
                assertEquals(row[3], c.getLong(3))
                assertEquals(row[4], c.getLong(4))
                assertEquals(row[5], c.getString(5))
                assertEquals(row[6], c.getLong(6))
                assertTrue(c.isNull(7))
                assertTrue(c.isNull(8))
            }
        }

        // The same result as the pure LegacyRuleMapping (one fixture compared: rule 2, changing amounts, and rule 3, paused).
        fun legacy(rule: LegacyRule) = LegacyRuleMapping.map(rule)
        val mapped1 = legacy(
            LegacyRule(
                TransactionType.EXPENSE, 50000, 1, null, 1, false, "flat", "Landlord", Frequency.MONTHLY, 1,
                m67Rule1Start, 5, true, false, 20,
            ),
        )
        val mapped2 = legacy(
            LegacyRule(
                TransactionType.EXPENSE, 1200, 2, null, 1, false, "", "Gym", Frequency.WEEKLY, 2,
                m67Rule2Start, 0, true, true, 21,
            ),
        )
        val mapped3 = legacy(
            LegacyRule(
                TransactionType.TRANSFER, 700, 1, 2, null, false, "", "", Frequency.YEARLY, 1,
                m67Rule3Start, 3, false, false, 1234567,
            ),
        )
        listOf(1L to mapped1, 2L to mapped2, 3L to mapped3).forEach { (ruleId, mapped) ->
            db.query(
                "SELECT effective_from_cycle, anchor_cycle, type, amount_mode, amount, account_id, to_account_id, category_id, " +
                    "is_refund, note, payee, frequency, repeat_interval, start_at, bill_offset_days FROM recurring_rule_versions " +
                    "WHERE rule_id = ?",
                arrayOf<Any>(ruleId),
            ).use { c ->
                assertEquals("one version per rule", 1, c.count)
                assertTrue(c.moveToFirst())
                val v = mapped.version
                assertEquals(0, c.getInt(0)); assertEquals(v.effectiveFrom, c.getInt(0))
                assertEquals("anchor_cycle is 0 (G1)", 0, c.getInt(1)); assertEquals(v.anchorCycle, c.getInt(1))
                assertEquals(v.type.name, c.getString(2))
                assertEquals(v.amountMode.name, c.getString(3))
                assertEquals(v.amount, c.getLong(4))
                assertEquals(v.accountId, c.getLong(5))
                assertEquals(v.toAccountId, if (c.isNull(6)) null else c.getLong(6))
                assertEquals(v.categoryId, if (c.isNull(7)) null else c.getLong(7))
                assertEquals(v.isRefund, c.getInt(8) != 0)
                assertEquals(v.note, c.getString(9))
                assertEquals(v.payee, c.getString(10))
                assertEquals(v.frequency.name, c.getString(11))
                assertEquals(v.interval, c.getInt(12))
                assertEquals(floating(v.startAt), c.getLong(13))
                assertTrue("no bill date", c.isNull(14)); assertEquals(null, v.billOffsetDays)
            }
        }
        assertEquals(ExecutionMode.ASK, mapped1.mode)
        assertEquals(AmountMode.VARIABLE, mapped2.version.amountMode)
        assertEquals(1200L, mapped2.version.amount)

        // Pauses: only the paused rule, open, from its next cycle, paused at its last update.
        db.query("SELECT rule_id, from_cycle, to_cycle, paused_at, resumed_at FROM recurring_pauses").use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            val pause = mapped3.pause!!
            assertEquals(3L, c.getLong(0))
            assertEquals(3, c.getInt(1)); assertEquals(pause.fromCycle, c.getInt(1))
            assertTrue(c.isNull(2)); assertEquals(null, pause.toCycle)
            assertEquals(1234567L, c.getLong(3)); assertEquals(pause.pausedAt, c.getLong(3))
            assertTrue(c.isNull(4))
        }
        assertEquals(null, mapped1.pause)
        assertEquals(null, mapped2.pause)

        // Links are kept; no cycle on old entries; the unlinked entry stays unlinked.
        db.query("SELECT id, recurring_id, recurring_cycle FROM transactions ORDER BY id").use { c ->
            assertEquals(3, c.count)
            assertTrue(c.moveToNext()); assertEquals(1L, c.getLong(1)); assertTrue(c.isNull(2))
            assertTrue(c.moveToNext()); assertEquals(3L, c.getLong(1)); assertTrue(c.isNull(2))
            assertTrue(c.moveToNext()); assertTrue(c.isNull(1)); assertTrue(c.isNull(2))
        }

        // New tables start empty; card columns are null on existing accounts.
        listOf("recurring_cycles", "recurring_rule_members").forEach { table ->
            assertEquals(table, listOf(0L), db.longs("SELECT COUNT(*) FROM $table"))
        }
        db.query("SELECT credit_limit, balance_date, statement_day, payment_due_days, default_payment_account_uid FROM accounts").use { c ->
            while (c.moveToNext()) (0..4).forEach { assertTrue(c.isNull(it)) }
        }

        // Indices of schema 7.
        val indices = db.strings("SELECT name FROM sqlite_master WHERE type = 'index'").toSet()
        listOf(
            "index_transactions_recurring_id_recurring_cycle",
            "index_recurring_rules_uid",
            "index_recurring_rule_versions_rule_id_effective_from_cycle",
            "index_recurring_rule_versions_account_id",
            "index_recurring_rule_versions_to_account_id",
            "index_recurring_rule_versions_category_id",
            "index_recurring_rule_versions_uid",
            "index_recurring_cycles_rule_id_cycle",
            "index_recurring_cycles_uid",
            "index_recurring_pauses_rule_id",
            "index_recurring_pauses_uid",
            "index_recurring_rule_members_uid",
            "index_recurring_rule_members_rule_uid_person_uid",
            "index_recurring_rule_members_person_uid",
            "index_recurring_rule_members_is_private",
        ).forEach { assertTrue("missing index $it", it in indices) }

        // No leftovers and no broken links.
        assertEquals(emptyList<String>(), db.strings("SELECT name FROM sqlite_temp_master WHERE name LIKE 'm67_%'"))
        assertEquals(emptyList<String>(), db.strings("SELECT name FROM sqlite_master WHERE name = 'recurring_rules_new'"))
        db.query("PRAGMA foreign_key_check").use { assertEquals("foreign_key_check must be empty", 0, it.count) }

        // The unique (recurring_id, recurring_cycle) index works: a second entry for the same cycle is refused.
        db.execSQL("UPDATE transactions SET recurring_cycle = 5 WHERE id = 1")
        val duplicate = runCatching {
            db.execSQL("UPDATE transactions SET recurring_id = 1, recurring_cycle = 5 WHERE id = 3")
        }
        assertTrue("one transaction per cycle", duplicate.isFailure)
    }

    /** v6 -> v7 as Room runs it on a device: foreign keys off during the migration; the result matches schema 7. */
    @Test
    fun migrate6To7BuildsVersionsPausesAndKeepsLinksWithForeignKeysOff() {
        val name = "migration-6-7-fk-off"
        createV6Fixture(name).close()
        val db = helper.runMigrationsAndValidate(name, 7, true, AppDatabase.MIGRATION_6_7)
        verifyV7Fixture(db)
        db.close()
    }

    /**
     * The same migration with `PRAGMA foreign_keys=ON` set before it runs: dropping the old rules table must not
     * remove the links or cascade into the new rows. The schema itself is validated by the foreign-keys-off test.
     */
    @Test
    fun migrate6To7GivesTheSameResultWithForeignKeysOn() {
        val name = "migration-6-7-fk-on"
        val db = createV6Fixture(name)
        db.execSQL("PRAGMA foreign_keys=ON")
        assertEquals(listOf(1L), db.longs("PRAGMA foreign_keys"))
        db.beginTransaction()
        try {
            AppDatabase.MIGRATION_6_7.migrate(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        verifyV7Fixture(db)
        db.close()
    }

    /** A v6 database with no repeating rules migrates to empty v7 tables and keeps its entries. */
    @Test
    fun migrate6To7WithoutRulesKeepsEntries() {
        val name = "migration-6-7-no-rules"
        helper.createDatabase(name, 6).apply {
            execSQL("INSERT INTO accounts (id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at, uid, is_private) VALUES (1,'Cash','CASH',1000,1,0,0,0,0,'cash-uid',0)")
            execSQL("INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id, uid) VALUES (1,'Food','EXPENSE','groceries',4281236786,0,1,0,0,NULL,'food-uid')")
            execSQL("INSERT INTO transactions (id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, created_at, updated_at, bill_id, recurring_id, uid, is_private) VALUES (1,'EXPENSE',250,1,NULL,1,0,1763000000,'','Shop',0,0,NULL,NULL,'tx-uid',0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 7, true, AppDatabase.MIGRATION_6_7)
        assertEquals(listOf(0L), db.longs("SELECT COUNT(*) FROM recurring_rules"))
        assertEquals(listOf(0L), db.longs("SELECT COUNT(*) FROM recurring_rule_versions"))
        assertEquals(listOf(250L), db.longs("SELECT amount FROM transactions WHERE id = 1"))
        db.close()
    }

    // ---------------------------------------------------------------- v7 -> v8 (0.6.0)

    /**
     * Made-up v7 data, at least one row in every table. Account 1 opens with 2,000.00 and has expenses of 500.00 and
     * 300.00, a refund of 300.00, an expense of 200.00 with two lines and a transfer of 100.00 to account 2:
     * 2,000.00 - 500.00 - 300.00 + 300.00 - 200.00 - 100.00 = 1,200.00. Nothing else uses account 1.
     */
    private fun createV7Fixture(name: String) {
        helper.createDatabase(name, 7).apply {
            val account = "id, name, type, opening_balance, include_in_total, archived, sort_order, created_at, updated_at, uid, is_private"
            execSQL("INSERT INTO accounts ($account) VALUES (1,'Cash','CASH',200000,1,0,0,0,0,'cash-uid',0)")
            execSQL("INSERT INTO accounts ($account) VALUES (2,'Bank','BANK',500000,1,0,1,0,0,'bank-uid',0)")
            execSQL("INSERT INTO accounts ($account) VALUES (3,'Card','CREDIT_CARD',-30000,1,0,2,0,0,'card-uid',0)")
            execSQL("INSERT INTO accounts ($account) VALUES (4,'Own','CASH',1000,1,0,3,0,0,'own-uid',1)")
            val category = "id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id, uid"
            execSQL("INSERT INTO categories ($category) VALUES (1,'Food','EXPENSE','groceries',4281236786,0,1,0,0,NULL,'food-uid')")
            val bill = "id, merchant, bill_date, total, account_id, image_file, ocr_text, status, created_at, updated_at, uid, is_private, scanned"
            execSQL("INSERT INTO bills ($bill) VALUES (1,'Shop',1763000000,5000,2,NULL,NULL,'POSTED',0,0,'bill-posted-uid',0,0)")
            execSQL("INSERT INTO bills ($bill) VALUES (2,'Kiosk',1763000000,700,2,NULL,NULL,'DRAFT',0,0,'bill-draft-uid',1,0)")
            execSQL("INSERT INTO bill_items (id, bill_id, position, description, amount, category_id, included, uid) VALUES (1,1,0,'Rice',5000,1,1,'bill-item-uid')")

            execSQL("INSERT INTO recurring_rules (id, uid, is_private, created_at, updated_at, execution_mode, tracked_from_cycle) VALUES (1,'card-rule-uid',0,1,2,'ASK',0)")
            execSQL("INSERT INTO recurring_rules (id, uid, is_private, created_at, updated_at, execution_mode, tracked_from_cycle) VALUES (2,'paused-rule-uid',1,1,2,'AUTO',1)")
            val version = "id, uid, rule_id, effective_from_cycle, anchor_cycle, type, amount_mode, amount, account_id, to_account_id, " +
                "category_id, is_refund, note, payee, frequency, repeat_interval, start_at, bill_offset_days, created_at"
            execSQL("INSERT INTO recurring_rule_versions ($version) VALUES (1,'version-1-uid',1,0,0,'TRANSFER','VARIABLE',NULL,2,3,NULL,0,'','','MONTHLY',1,1763000000,NULL,1)")
            execSQL("INSERT INTO recurring_rule_versions ($version) VALUES (2,'version-2-uid',2,0,0,'EXPENSE','FIXED',900,4,NULL,1,0,'','Gym','WEEKLY',1,1763000000,3,1)")
            execSQL("INSERT INTO recurring_cycles (id, uid, rule_id, cycle, state, created_at, updated_at) VALUES (1,'cycle-uid',2,1,'SKIPPED',1,1)")
            execSQL("INSERT INTO recurring_pauses (id, uid, rule_id, from_cycle, to_cycle, paused_at, resumed_at) VALUES (1,'pause-uid',2,2,NULL,5,NULL)")

            val tx = "id, type, amount, account_id, to_account_id, category_id, is_refund, occurred_at, note, payee, " +
                "created_at, updated_at, bill_id, recurring_id, uid, is_private"
            execSQL("INSERT INTO transactions ($tx) VALUES (1,'EXPENSE',50000,1,NULL,1,0,1763000000,'','A',0,0,NULL,NULL,'tx-1',0)")
            execSQL("INSERT INTO transactions ($tx) VALUES (2,'EXPENSE',30000,1,NULL,1,0,1763000001,'','B',0,0,NULL,NULL,'tx-2',0)")
            execSQL("INSERT INTO transactions ($tx) VALUES (3,'TRANSFER',10000,1,2,NULL,0,1763000002,'','',0,0,NULL,NULL,'tx-3',0)")
            execSQL("INSERT INTO transactions ($tx) VALUES (4,'EXPENSE',30000,1,NULL,1,1,1763000003,'','B',0,0,NULL,NULL,'tx-4',0)")
            execSQL("INSERT INTO transactions ($tx) VALUES (5,'EXPENSE',20000,1,NULL,NULL,0,1763000004,'','C',0,0,NULL,NULL,'tx-5',0)")
            execSQL("INSERT INTO transactions ($tx) VALUES (6,'EXPENSE',5000,2,NULL,1,0,1763000005,'','Shop',0,0,1,NULL,'tx-6',0)")
            execSQL("INSERT INTO transactions ($tx) VALUES (7,'EXPENSE',400,4,NULL,1,0,1763000006,'own','',0,0,NULL,2,'tx-7',1)")
            val line = "id, transaction_id, position, item, category_id, amount, uid"
            execSQL("INSERT INTO expense_lines ($line) VALUES (1,5,0,'Rice',1,12000,'line-1')")
            execSQL("INSERT INTO expense_lines ($line) VALUES (2,5,1,'Oil',1,8000,'line-2')")

            execSQL("INSERT INTO budgets (id, month, category_id, limit_amount, uid, is_private) VALUES (1,202511,1,100000,'budget-uid',0)")
            execSQL("INSERT INTO item_rules (`key`, category_id, use_count, updated_at, uid) VALUES ('rice',1,2,3,'item-rule-uid')")
            execSQL("INSERT INTO month_locks (month, closed_at, closed_by) VALUES (202511,7,'me')")
            execSQL(
                "INSERT INTO entity_versions (id, entity_type, entity_uid, version, status, base_version, kind, deleted, snapshot, " +
                    "snapshot_format, author_id, author_name, created_at, is_private, event_uid, archived) " +
                    "VALUES (1,'transaction','tx-1',1,'APPROVED',0,'ADD',0,'{}',1,'me','me',1,0,'event-1',0)",
            )
            execSQL(
                "INSERT INTO members (member_id, email, name, role, active, app_version_code, app_version_name, sync_format) " +
                    "VALUES ('me','member@example.invalid','Member','ADMIN',1,1,'0.5.0',1)",
            )
            execSQL("INSERT INTO sync_state (`key`, value) VALUES ('example_key','example')")
            execSQL("INSERT INTO family_people (id, name, active, created_at, updated_at, uid) VALUES (1,'Anu',1,1,1,'person-a')")
            execSQL("INSERT INTO family_tags (id, name, active, created_at, updated_at, uid) VALUES (1,'Home',1,1,1,'tag-uid')")
            execSQL("INSERT INTO family_tag_members (id, tag_uid, person_uid, created_at, uid) VALUES (1,'tag-uid','person-a',1,'tag-member-uid')")
            execSQL("INSERT INTO transaction_members (id, transaction_uid, person_uid, share_amount, is_private, uid) VALUES (1,'tx-1','person-a',50000,0,'share-uid')")
            execSQL("INSERT INTO recurring_rule_members (id, uid, rule_uid, person_uid, is_private) VALUES (1,'rule-member-uid','paused-rule-uid','person-a',1)")
            execSQL("INSERT INTO investment_values (id, account_id, value_minor, recorded_at, is_private, uid) VALUES (1,2,100,1,0,'value-uid')")
            close()
        }
    }

    private fun SupportSQLiteDatabase.tables(): List<String> = strings(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT IN " +
            "('room_master_table', 'android_metadata', 'sqlite_sequence') ORDER BY name",
    )

    private fun SupportSQLiteDatabase.columns(table: String): List<String> =
        query("PRAGMA table_info(`$table`)").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) }
        }

    private fun SupportSQLiteDatabase.rows(table: String, columns: List<String>): List<List<String?>> =
        query("SELECT ${columns.joinToString { "`$it`" }} FROM `$table` ORDER BY rowid").use { c ->
            buildList { while (c.moveToNext()) add(columns.indices.map { if (c.isNull(it)) null else c.getString(it) }) }
        }

    private fun SupportSQLiteDatabase.firstAccountBalance(): Long = longs(
        "SELECT a.opening_balance + (SELECT COALESCE(SUM(CASE " +
            "WHEN t.type = 'TRANSFER' AND t.to_account_id = a.id THEN t.amount " +
            "WHEN t.type = 'TRANSFER' THEN -t.amount " +
            "WHEN t.type = 'INCOME' OR t.is_refund = 1 THEN t.amount " +
            "ELSE -t.amount END), 0) FROM transactions t WHERE t.account_id = a.id OR t.to_account_id = a.id) " +
            "FROM accounts a WHERE a.id = 1",
    ).single()

    @Test
    fun migrate7To8KeepsEveryOldValueAndTheBalance() {
        val name = "migration-7-8-data"
        createV7Fixture(name)
        val before = helper.runMigrationsAndValidate(name, 7, true)
        val oldColumns = before.tables().associateWith { before.columns(it) }
        val oldRows = oldColumns.mapValues { (table, columns) -> before.rows(table, columns) }
        assertEquals(120000L, before.firstAccountBalance())
        assertTrue("every table has a row", oldRows.values.all { it.isNotEmpty() })
        before.close()

        val db = helper.runMigrationsAndValidate(name, 8, true, AppDatabase.MIGRATION_7_8)

        oldColumns.forEach { (table, columns) -> assertEquals(table, oldRows.getValue(table), db.rows(table, columns)) }
        assertEquals(120000L, db.firstAccountBalance())

        val defaults = mapOf("stock_picked" to "0", "sort_order" to "0")
        val added = oldColumns.mapValues { (table, columns) -> db.columns(table) - columns.toSet() }
            .filterValues { it.isNotEmpty() }
        assertEquals(
            mapOf(
                "accounts" to setOf("expires_on"),
                "bill_items" to setOf("stock_item_id", "stock_picked", "pack_milli", "pack_unit"),
                "bills" to setOf("payment_method_id", "purpose_id"),
                "categories" to setOf("track_stock"),
                "expense_lines" to setOf("stock_item_id", "stock_picked", "pack_milli", "pack_unit"),
                "family_people" to setOf("sort_order"),
                "recurring_rule_versions" to setOf("card_payment_type", "reminder_days"),
                "transactions" to setOf("payment_method_id", "purpose_id"),
            ),
            added.mapValues { it.value.toSet() },
        )
        added.forEach { (table, columns) ->
            db.rows(table, columns).forEach { row ->
                assertEquals("$table $columns", columns.map { defaults[it] }, row)
            }
        }

        val newTables = db.tables() - oldColumns.keys
        assertEquals(
            listOf(
                "inventory_items", "item_aliases", "not_stock_names", "payment_method_accounts", "payment_methods",
                "purposes", "reminder_occurrences", "reward_programs", "shopping_items", "stock_events", "stock_use",
                "vouchers",
            ),
            newTables,
        )
        newTables.forEach { assertEquals(it, listOf(0L), db.longs("SELECT COUNT(*) FROM $it")) }
        db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        db.close()
    }

    private fun SupportSQLiteDatabase.category(id: Long, name: String, kind: String, parentId: Long? = null) = execSQL(
        "INSERT INTO categories (id, name, kind, icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id, uid) " +
            "VALUES ($id,'$name','$kind','groceries',1,0,1,0,0,${parentId ?: "NULL"},'category-$id')",
    )

    /** Ids of the categories with Track stock on after upgrading a v7 database filled by [fill]. */
    private fun trackedAfterUpgrade(name: String, fill: SupportSQLiteDatabase.() -> Unit): List<Long> {
        helper.createDatabase(name, 7).apply { fill(); close() }
        val db = helper.runMigrationsAndValidate(name, 8, true, AppDatabase.MIGRATION_7_8)
        assertEquals(emptyList<Long>(), db.longs("SELECT id FROM categories WHERE track_stock = 0"))
        return db.longs("SELECT id FROM categories WHERE track_stock = 1 ORDER BY id").also { db.close() }
    }

    @Test
    fun migrate7To8TurnsTrackStockOnForTheFirstGroceriesMainGroupOnly() {
        assertEquals(
            listOf(4L),
            trackedAfterUpgrade("migration-7-8-two-groceries") {
                category(9, "Groceries", "EXPENSE")
                category(4, "Groceries", "EXPENSE")
            },
        )
        assertEquals(emptyList<Long>(), trackedAfterUpgrade("migration-7-8-no-groceries") { category(1, "Food", "EXPENSE") })
        assertEquals(
            emptyList<Long>(),
            trackedAfterUpgrade("migration-7-8-renamed") { category(1, "Food and household", "EXPENSE") },
        )
        assertEquals(
            emptyList<Long>(),
            trackedAfterUpgrade("migration-7-8-other-groceries") {
                category(1, "Groceries", "INCOME")
                category(2, "Home", "EXPENSE")
                category(3, "Groceries", "EXPENSE", parentId = 2)
            },
        )
    }

    @Test
    fun migrate7To8AddsVouchersAndRewardProgramsWithUniqueIdentitiesAndDefaults() {
        val name = "migration-7-8-rewards"
        createV7Fixture(name)
        val db = helper.runMigrationsAndValidate(name, 8, true, AppDatabase.MIGRATION_7_8)
        assertEquals(listOf(4L), db.longs("SELECT COUNT(*) FROM accounts WHERE expires_on IS NULL"))

        db.execSQL("INSERT INTO vouchers (uid, name, merchant, state, note, created_at, updated_at) VALUES ('v','Fake','','ACTIVE','',1,1)")
        db.execSQL("INSERT INTO reward_programs (uid, name, active, note, created_at, updated_at) VALUES ('p','Fake',1,'',1,1)")

        assertEquals(listOf(1L), db.longs("SELECT COUNT(*) FROM vouchers WHERE archived = 0 AND is_private = 0 AND value_minor IS NULL"))
        assertEquals(listOf(1L), db.longs("SELECT COUNT(*) FROM reward_programs WHERE is_private = 0 AND points IS NULL"))
        assertTrue(
            runCatching {
                db.execSQL("INSERT INTO vouchers (uid, name, merchant, state, note, created_at, updated_at) VALUES ('v','Other','','ACTIVE','',1,1)")
            }.isFailure,
        )
        assertTrue(
            runCatching {
                db.execSQL("INSERT INTO reward_programs (uid, name, active, note, created_at, updated_at) VALUES ('p','Other',1,'',1,1)")
            }.isFailure,
        )
        db.close()
    }

    /** The v6 data through both later migrations, as an app two versions behind upgrades. */
    @Test
    fun migrate6To8KeepsEntriesAndAddsEmptyRewardTables() {
        val name = "migration-6-8"
        createV6Fixture(name).close()
        val db = helper.runMigrationsAndValidate(name, 8, true, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8)
        assertEquals(listOf(50000L, 700L, 250L), db.longs("SELECT amount FROM transactions ORDER BY id"))
        assertEquals(listOf(2L), db.longs("SELECT COUNT(*) FROM accounts WHERE expires_on IS NULL"))
        assertEquals(listOf(0L), db.longs("SELECT COUNT(*) FROM vouchers"))
        assertEquals(listOf(0L), db.longs("SELECT COUNT(*) FROM reward_programs"))
        db.close()
    }

    @Test
    fun migrate7To8NumbersPeopleInNameOrder() {
        val name = "migration-7-8-people"
        helper.createDatabase(name, 7).apply {
            val person = "id, name, active, created_at, updated_at, uid"
            execSQL("INSERT INTO family_people ($person) VALUES (1,'anu',0,1,1,'b')")
            execSQL("INSERT INTO family_people ($person) VALUES (2,'Bina',1,1,1,'c')")
            execSQL("INSERT INTO family_people ($person) VALUES (3,'Anu',1,1,1,'a')")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 8, true, AppDatabase.MIGRATION_7_8)
        assertEquals(listOf("a", "b", "c"), db.strings("SELECT uid FROM family_people ORDER BY sort_order"))
        assertEquals(listOf(0L, 1L, 2L), db.longs("SELECT sort_order FROM family_people ORDER BY sort_order"))
        // The inactive person keeps the place and stays inactive.
        assertEquals(listOf(1L), db.longs("SELECT sort_order FROM family_people WHERE active = 0"))
        db.close()
    }

    @Test
    fun aNewDatabaseHasTheSchema8ColumnsAndTracksGroceries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val seededName = "migration-8-seeded"
        context.deleteDatabase(seededName)
        val room = Room.databaseBuilder(context, AppDatabase::class.java, seededName)
            .addCallback(SeedDefaultsCallback())
            .build()
        val seeded = room.openHelper.writableDatabase
        val exported = helper.createDatabase("migration-8-exported", 8)

        assertEquals(exported.tables(), seeded.tables())
        exported.tables().forEach { assertEquals(it, exported.columns(it).toSet(), seeded.columns(it).toSet()) }
        assertEquals(listOf("Groceries"), seeded.strings("SELECT name FROM categories WHERE track_stock = 1"))
        assertEquals(listOf(0L), seeded.longs("SELECT COUNT(*) FROM categories WHERE track_stock = 0"))
        exported.close()
        room.close()
        context.deleteDatabase(seededName)
    }

    @Test
    fun aFailedLastStepLeavesVersion7UnchangedAndASecondRunSucceeds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration-7-8-failure"
        createV7Fixture(name)
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()
        fun raw() = SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE)
        fun SQLiteDatabase.number(sql: String): Long = rawQuery(sql, null).use { it.moveToFirst(); it.getLong(0) }
        val counted = listOf("accounts", "transactions", "expense_lines", "bills", "family_people", "entity_versions")

        // Numbering the people is the last step of the upgrade.
        val countsBefore = raw().use { db ->
            db.execSQL("CREATE TRIGGER stop_upgrade BEFORE UPDATE ON family_people BEGIN SELECT RAISE(ABORT, 'stopped'); END")
            counted.map { db.number("SELECT COUNT(*) FROM $it") }
        }
        val failed = open()
        assertTrue(runCatching { failed.openHelper.writableDatabase }.isFailure)
        failed.close()

        raw().use { db ->
            assertEquals(7, db.version)
            assertEquals(countsBefore, counted.map { db.number("SELECT COUNT(*) FROM $it") })
            assertEquals(0L, db.number("SELECT COUNT(*) FROM sqlite_master WHERE name = 'inventory_items'"))
            assertEquals(0L, db.number("SELECT COUNT(*) FROM sqlite_master WHERE name IN ('vouchers', 'reward_programs')"))
            assertEquals(0L, db.number("SELECT COUNT(*) FROM pragma_table_info('accounts') WHERE name = 'expires_on'"))
            // 2,000.00 - 500.00 - 300.00 + 300.00 - 200.00 - 100.00
            assertEquals(
                120000L,
                db.number(
                    "SELECT 200000 + SUM(CASE WHEN type = 'EXPENSE' AND is_refund = 0 THEN -amount " +
                        "WHEN type = 'TRANSFER' THEN -amount ELSE amount END) FROM transactions WHERE account_id = 1",
                ),
            )
            db.execSQL("DROP TRIGGER stop_upgrade")
        }

        val upgraded = open()
        val db = upgraded.openHelper.writableDatabase
        assertEquals(8, db.version)
        assertEquals(120000L, db.firstAccountBalance())
        upgraded.close()
    }
}

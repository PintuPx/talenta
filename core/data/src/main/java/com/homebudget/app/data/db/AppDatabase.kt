package com.homebudget.app.data.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONObject
import java.util.UUID

@Database(
    entities = [
        AccountEntity::class, CategoryEntity::class, TransactionEntity::class, BudgetEntity::class,
        BillEntity::class, BillItemEntity::class, ItemRuleEntity::class, RecurringRuleEntity::class,
        EntityVersionEntity::class, MonthLockEntity::class, MemberEntity::class, SyncStateEntity::class,
        FamilyPersonEntity::class, FamilyTagEntity::class, FamilyTagMemberEntity::class,
        TransactionMemberEntity::class, InvestmentValueEntity::class, ExpenseLineEntity::class,
        RecurringRuleVersionEntity::class, RecurringCycleEntity::class, RecurringPauseEntity::class,
        RecurringRuleMemberEntity::class, InventoryItemEntity::class, StockUseEntity::class, ItemAliasEntity::class,
        NotStockNameEntity::class, StockEventEntity::class, ShoppingItemEntity::class, PaymentMethodEntity::class,
        PaymentMethodAccountEntity::class, PurposeEntity::class, ReminderOccurrenceEntity::class,
        VoucherEntity::class, RewardProgramEntity::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun budgetDao(): BudgetDao
    abstract fun billDao(): BillDao
    abstract fun itemRuleDao(): ItemRuleDao
    abstract fun recurringDao(): RecurringDao
    abstract fun entityVersionDao(): EntityVersionDao
    abstract fun monthLockDao(): MonthLockDao
    abstract fun memberDao(): MemberDao
    abstract fun syncStateDao(): SyncStateDao
    abstract fun familyAllocationDao(): FamilyAllocationDao
    abstract fun investmentValueDao(): InvestmentValueDao
    abstract fun expenseLineDao(): ExpenseLineDao
    abstract fun stockDao(): StockDao
    abstract fun shoppingDao(): ShoppingDao
    abstract fun paymentMethodDao(): PaymentMethodDao
    abstract fun purposeDao(): PurposeDao
    abstract fun voucherDao(): VoucherDao
    abstract fun rewardProgramDao(): RewardProgramDao
    abstract fun reminderDao(): ReminderDao

    companion object {
        const val VERSION = 8
        const val NAME = "homebudget.db"

        /**
         * v1 -> v2: category groups (categories.parent_id), bills, bill_items, item_rules and
         * transactions.bill_id. Existing rows are untouched; default grocery groups are added under an
         * existing expense category named "Groceries" if there is one.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `categories` ADD COLUMN `parent_id` INTEGER REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_categories_parent_id` ON `categories` (`parent_id`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bills` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `merchant` TEXT NOT NULL, " +
                        "`bill_date` INTEGER NOT NULL, `total` INTEGER, `account_id` INTEGER, `image_file` TEXT, `ocr_text` TEXT, " +
                        "`status` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bills_account_id` ON `bills` (`account_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bills_bill_date` ON `bills` (`bill_date`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bill_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bill_id` INTEGER NOT NULL, " +
                        "`position` INTEGER NOT NULL, `description` TEXT NOT NULL, `amount` INTEGER NOT NULL, `category_id` INTEGER, " +
                        "`included` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`bill_id`) REFERENCES `bills`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bill_items_bill_id` ON `bill_items` (`bill_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bill_items_category_id` ON `bill_items` (`category_id`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `item_rules` (`key` TEXT NOT NULL, `category_id` INTEGER NOT NULL, `use_count` INTEGER NOT NULL, " +
                        "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`key`), " +
                        "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_item_rules_category_id` ON `item_rules` (`category_id`)")

                db.execSQL("ALTER TABLE `transactions` ADD COLUMN `bill_id` INTEGER REFERENCES `bills`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_bill_id` ON `transactions` (`bill_id`)")

                db.query("SELECT id FROM categories WHERE kind = 'EXPENSE' AND name = ? AND parent_id IS NULL ORDER BY id LIMIT 1", arrayOf(DefaultData.GROCERIES))
                    .use { c -> if (c.moveToFirst()) c.getLong(0) else null }
                    ?.let { groceriesId -> insertCategories(db, DefaultData.groceryGroups(groceriesId, System.currentTimeMillis())) }
            }
        }

        /** v2 -> v3: recurring rules and transactions.recurring_id. Existing rows are untouched. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_2_3_CREATE_RULES)
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_account_id` ON `recurring_rules` (`account_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_to_account_id` ON `recurring_rules` (`to_account_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_category_id` ON `recurring_rules` (`category_id`)")
                db.execSQL("ALTER TABLE `transactions` ADD COLUMN `recurring_id` INTEGER REFERENCES `recurring_rules`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_recurring_id` ON `transactions` (`recurring_id`)")
            }
        }

        // v3 -> v4: entity uids, private flags, version history, month locks, members and sync state (see MigrationTest).
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "accounts",
                    "categories",
                    "transactions",
                    "bills",
                    "bill_items",
                    "budgets",
                    "recurring_rules",
                    "item_rules",
                ).forEach { addUidColumn(db, it) }

                listOf("accounts", "transactions", "bills", "budgets", "recurring_rules")
                    .forEach { table ->
                        db.execSQL("ALTER TABLE `$table` ADD COLUMN `is_private` INTEGER NOT NULL DEFAULT 0")
                    }

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `entity_versions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `entity_type` TEXT NOT NULL,
                        `entity_uid` TEXT NOT NULL,
                        `version` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `base_version` INTEGER NOT NULL,
                        `kind` TEXT NOT NULL,
                        `deleted` INTEGER NOT NULL,
                        `snapshot` TEXT NOT NULL,
                        `snapshot_format` INTEGER NOT NULL,
                        `author_id` TEXT NOT NULL,
                        `author_name` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `decided_by` TEXT,
                        `decided_at` INTEGER,
                        `decision_note` TEXT,
                        `bulk_id` TEXT,
                        `is_private` INTEGER NOT NULL,
                        `event_uid` TEXT NOT NULL,
                        `archived` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_entity_versions_entity_type_entity_uid_version` " +
                        "ON `entity_versions` (`entity_type`, `entity_uid`, `version`)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entity_versions_status` ON `entity_versions` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entity_versions_created_at` ON `entity_versions` (`created_at`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_entity_versions_event_uid` " +
                        "ON `entity_versions` (`event_uid`)",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `month_locks` (" +
                        "`month` INTEGER NOT NULL, `closed_at` INTEGER NOT NULL, `closed_by` TEXT NOT NULL, " +
                        "PRIMARY KEY(`month`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `members` (" +
                        "`member_id` TEXT NOT NULL, `email` TEXT NOT NULL, `name` TEXT NOT NULL, `role` TEXT NOT NULL, " +
                        "`active` INTEGER NOT NULL, `app_version_code` INTEGER NOT NULL, `app_version_name` TEXT NOT NULL, " +
                        "`sync_format` INTEGER NOT NULL, `last_seen_at` INTEGER, PRIMARY KEY(`member_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_state` (" +
                        "`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))",
                )

                insertInitialVersions(db, System.currentTimeMillis())
            }
        }

        // v4 -> v5: recurring amount_changes, family expense tables and investment values (see MigrationTest).
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `recurring_rules` ADD COLUMN `amount_changes` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `family_people` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                        "`active` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                        "`uid` TEXT NOT NULL DEFAULT '')",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_family_people_uid` ON `family_people` (`uid`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `family_tags` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                        "`active` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                        "`uid` TEXT NOT NULL DEFAULT '')",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_family_tags_uid` ON `family_tags` (`uid`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `family_tag_members` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `tag_uid` TEXT NOT NULL, " +
                        "`person_uid` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `uid` TEXT NOT NULL DEFAULT '', " +
                        "FOREIGN KEY(`tag_uid`) REFERENCES `family_tags`(`uid`) ON UPDATE NO ACTION ON DELETE RESTRICT, " +
                        "FOREIGN KEY(`person_uid`) REFERENCES `family_people`(`uid`) ON UPDATE NO ACTION ON DELETE RESTRICT)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_family_tag_members_uid` ON `family_tag_members` (`uid`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_family_tag_members_tag_uid_person_uid` " +
                        "ON `family_tag_members` (`tag_uid`, `person_uid`)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_family_tag_members_person_uid` ON `family_tag_members` (`person_uid`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transaction_members` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `transaction_uid` TEXT NOT NULL, " +
                        "`person_uid` TEXT NOT NULL, `share_amount` INTEGER NOT NULL, " +
                        "`is_private` INTEGER NOT NULL DEFAULT 0, `uid` TEXT NOT NULL DEFAULT '', " +
                        "FOREIGN KEY(`person_uid`) REFERENCES `family_people`(`uid`) ON UPDATE NO ACTION ON DELETE RESTRICT)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_transaction_members_uid` ON `transaction_members` (`uid`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_transaction_members_transaction_uid_person_uid` " +
                        "ON `transaction_members` (`transaction_uid`, `person_uid`)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_members_person_uid` ON `transaction_members` (`person_uid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_members_is_private` ON `transaction_members` (`is_private`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `investment_values` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `account_id` INTEGER NOT NULL, " +
                        "`value_minor` INTEGER NOT NULL, `recorded_at` INTEGER NOT NULL, " +
                        "`is_private` INTEGER NOT NULL DEFAULT 0, `uid` TEXT NOT NULL DEFAULT '', " +
                        "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_investment_values_uid` ON `investment_values` (`uid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_investment_values_account_id` ON `investment_values` (`account_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_investment_values_is_private` ON `investment_values` (`is_private`)")
            }
        }

        /**
         * v5 -> v6 (0.4.0): expense lines (Add items), bill line quantity, unit and system-added flag, and
         * bill scanned flag, receipt number and keep-until date. Existing rows are kept; a bill with a
         * photo is the only sign of a scan before v6, so those bills are marked scanned (see MigrationTest).
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `expense_lines` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`transaction_id` INTEGER NOT NULL, `position` INTEGER NOT NULL, `item` TEXT NOT NULL, " +
                        "`category_id` INTEGER NOT NULL, `amount` INTEGER NOT NULL, `quantity_milli` INTEGER, `unit` TEXT, " +
                        "`system_added` INTEGER NOT NULL DEFAULT 0, `uid` TEXT NOT NULL DEFAULT '', " +
                        "FOREIGN KEY(`transaction_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_lines_transaction_id` ON `expense_lines` (`transaction_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_lines_category_id` ON `expense_lines` (`category_id`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_expense_lines_uid` ON `expense_lines` (`uid`)")

                db.execSQL("ALTER TABLE `bill_items` ADD COLUMN `quantity_milli` INTEGER")
                db.execSQL("ALTER TABLE `bill_items` ADD COLUMN `unit` TEXT")
                db.execSQL("ALTER TABLE `bill_items` ADD COLUMN `system_added` INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE `bills` ADD COLUMN `scanned` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `bills` ADD COLUMN `receipt_number` TEXT")
                db.execSQL("ALTER TABLE `bills` ADD COLUMN `keep_until` INTEGER")
                db.execSQL("UPDATE `bills` SET `scanned` = 1 WHERE `image_file` IS NOT NULL")
            }
        }

        /**
         * v6 -> v7 (0.5.0): credit card columns on accounts, transactions.recurring_cycle (+ unique index), and repeating
         * rules rebuilt as header + versions + cycles + pauses + members. Existing rows are kept: every v6 rule becomes a
         * header (Ask me first, tracked from its posted count) with one version from cycle 0 at the old start (anchor 0),
         * a paused rule gets an open pause from its next cycle, and transaction links to rules are kept (D3.3, G1;
         * `LegacyRuleMapping` states the same mapping and MigrationTest compares them).
         *
         * Order matters whether foreign keys are on or off: the old rows and the links are copied to temp tables first,
         * the old table is dropped (with foreign keys on, dropping it runs ON DELETE SET NULL on transactions and would
         * cascade into rows that reference it), then versions and pauses are built from the copy and the links restored.
         * One Room transaction: any failure rolls everything back.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // accounts: card columns (all null; existing cards stay without settings, D2.4)
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `credit_limit` INTEGER")
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `balance_date` INTEGER")
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `statement_day` INTEGER")
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `payment_due_days` INTEGER")
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `default_payment_account_uid` TEXT")

                // transactions: cycle (NULL on every existing row, so the unique index never clashes)
                db.execSQL("ALTER TABLE `transactions` ADD COLUMN `recurring_cycle` INTEGER")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_recurring_id_recurring_cycle` " +
                        "ON `transactions` (`recurring_id`, `recurring_cycle`)",
                )

                // Copies of what the rebuild would otherwise lose or cascade away.
                db.execSQL("CREATE TEMP TABLE `m67_rules` AS SELECT * FROM `recurring_rules`")
                db.execSQL(
                    "CREATE TEMP TABLE `m67_links` AS SELECT `id`, `recurring_id` FROM `transactions` WHERE `recurring_id` IS NOT NULL",
                )

                // Header table: rebuilt, then replaces the old one.
                db.execSQL(MIGRATION_6_7_CREATE_RULES_NEW)
                db.execSQL(
                    "INSERT INTO `recurring_rules_new` (`id`, `uid`, `is_private`, `created_at`, `updated_at`, " +
                        "`execution_mode`, `tracked_from_cycle`) " +
                        "SELECT `id`, `uid`, `is_private`, `created_at`, `updated_at`, 'ASK', `posted_count` FROM `m67_rules`",
                )
                db.execSQL("DROP TABLE `recurring_rules`")
                db.execSQL("ALTER TABLE `recurring_rules_new` RENAME TO `recurring_rules`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_rules_uid` ON `recurring_rules` (`uid`)")

                // Versions: one per old rule, from cycle 0 at the old start; anchor_cycle = 0 (G1); no bill date.
                db.execSQL(MIGRATION_6_7_CREATE_VERSIONS)
                db.execSQL(
                    "INSERT INTO `recurring_rule_versions` (`uid`, `rule_id`, `effective_from_cycle`, `anchor_cycle`, `type`, " +
                        "`amount_mode`, `amount`, `account_id`, `to_account_id`, `category_id`, `is_refund`, `note`, `payee`, " +
                        "`frequency`, `repeat_interval`, `start_at`, `bill_offset_days`, `created_at`) " +
                        "SELECT lower(hex(randomblob(16))), `id`, 0, 0, `type`, " +
                        "CASE WHEN `amount_changes` = 1 THEN 'VARIABLE' ELSE 'FIXED' END, `amount`, `account_id`, " +
                        "`to_account_id`, `category_id`, `is_refund`, `note`, `payee`, `frequency`, `repeat_interval`, " +
                        "`start_at`, NULL, `updated_at` FROM `m67_rules`",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_rule_versions_rule_id_effective_from_cycle` ON `recurring_rule_versions` (`rule_id`, `effective_from_cycle`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rule_versions_account_id` ON `recurring_rule_versions` (`account_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rule_versions_to_account_id` ON `recurring_rule_versions` (`to_account_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rule_versions_category_id` ON `recurring_rule_versions` (`category_id`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_rule_versions_uid` ON `recurring_rule_versions` (`uid`)")

                // Pauses: a paused rule gets an open pause from its next cycle, so resuming never adds the missed dates.
                db.execSQL(MIGRATION_6_7_CREATE_PAUSES)
                db.execSQL(
                    "INSERT INTO `recurring_pauses` (`uid`, `rule_id`, `from_cycle`, `to_cycle`, `paused_at`, `resumed_at`) " +
                        "SELECT lower(hex(randomblob(16))), `id`, `posted_count`, NULL, `updated_at`, NULL " +
                        "FROM `m67_rules` WHERE `active` = 0",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_pauses_rule_id` ON `recurring_pauses` (`rule_id`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_pauses_uid` ON `recurring_pauses` (`uid`)")

                // Links: put back what a foreign-keys-on DROP set to NULL (a no-op when foreign keys are off).
                db.execSQL(
                    "UPDATE `transactions` SET `recurring_id` = " +
                        "(SELECT l.`recurring_id` FROM `m67_links` l WHERE l.`id` = `transactions`.`id`) " +
                        "WHERE `id` IN (SELECT `id` FROM `m67_links`)",
                )
                db.execSQL("DROP TABLE `m67_links`")
                db.execSQL("DROP TABLE `m67_rules`")

                // Cycle records and people start empty.
                db.execSQL(MIGRATION_6_7_CREATE_CYCLES)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_cycles_rule_id_cycle` ON `recurring_cycles` (`rule_id`, `cycle`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_cycles_uid` ON `recurring_cycles` (`uid`)")
                db.execSQL(MIGRATION_6_7_CREATE_MEMBERS)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_rule_members_uid` ON `recurring_rule_members` (`uid`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_rule_members_rule_uid_person_uid` ON `recurring_rule_members` (`rule_uid`, `person_uid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rule_members_person_uid` ON `recurring_rule_members` (`person_uid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rule_members_is_private` ON `recurring_rule_members` (`is_private`)")

                // Any violation in what this migration wrote or re-linked fails the migration (rolled back, nothing lost).
                // Only the tables it touched are checked, so an unrelated older defect cannot block the upgrade.
                // The message carries no row data.
                for (table in listOf("recurring_rule_versions", "recurring_pauses", "recurring_cycles", "recurring_rule_members")) {
                    db.query("PRAGMA foreign_key_check($table)").use { rows ->
                        check(!rows.moveToFirst()) { "Upgrade to schema 7 failed: a link between records is broken" }
                    }
                }
                db.query(
                    "SELECT 1 FROM `transactions` WHERE `recurring_id` IS NOT NULL " +
                        "AND `recurring_id` NOT IN (SELECT `id` FROM `recurring_rules`) LIMIT 1",
                ).use { rows ->
                    check(!rows.moveToFirst()) { "Upgrade to schema 7 failed: a link between records is broken" }
                }
            }
        }

        /**
         * v7 -> v8 (0.6.0): household stock, shopping list, payment methods, purposes and reminder records (new,
         * empty tables); Track stock on categories; stock columns on expense and bill lines; card payment type and
         * reminder days on rule versions; method and purpose on transactions and bills; member order; vouchers and
         * reward programs (new, empty tables) and the expiry date on accounts (null). Only adds:
         * nothing is dropped, rebuilt or deleted, and no old row is checked. The two updates turn Track stock on for
         * the Groceries main group (found as in v2; a renamed one is not guessed) and number the people in the order
         * shown today. One Room transaction: any failure leaves the v7 database as it was.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createStockTables(db)
                createShoppingTable(db)
                createPaymentTables(db)
                createReminderTable(db)
                createRewardTables(db)

                db.execSQL("ALTER TABLE `categories` ADD COLUMN `track_stock` INTEGER")
                for (table in listOf("expense_lines", "bill_items")) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `stock_item_id` INTEGER REFERENCES `inventory_items`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `stock_picked` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `pack_milli` INTEGER")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `pack_unit` TEXT")
                }
                db.execSQL("ALTER TABLE `recurring_rule_versions` ADD COLUMN `card_payment_type` TEXT")
                db.execSQL("ALTER TABLE `recurring_rule_versions` ADD COLUMN `reminder_days` INTEGER")
                for (table in listOf("transactions", "bills")) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `payment_method_id` INTEGER REFERENCES `payment_methods`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `purpose_id` INTEGER REFERENCES `purposes`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT")
                }
                db.execSQL("ALTER TABLE `family_people` ADD COLUMN `sort_order` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `expires_on` INTEGER")

                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_lines_stock_item_id` ON `expense_lines` (`stock_item_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bill_items_stock_item_id` ON `bill_items` (`stock_item_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_payment_method_id` ON `transactions` (`payment_method_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_purpose_id` ON `transactions` (`purpose_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bills_payment_method_id` ON `bills` (`payment_method_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bills_purpose_id` ON `bills` (`purpose_id`)")

                db.execSQL(
                    "UPDATE categories SET track_stock = 1 WHERE id = (SELECT id FROM categories " +
                        "WHERE kind = 'EXPENSE' AND name = ? AND parent_id IS NULL ORDER BY id LIMIT 1)",
                    arrayOf<Any?>(DefaultData.GROCERIES),
                )
                db.execSQL(NUMBER_PEOPLE_BY_NAME_SQL)
            }
        }

        // The CREATE texts of v8 must match core/data/schemas/.../8.json (Room exports it on compile; MigrationTest validates).
        private fun createStockTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `inventory_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uid` TEXT NOT NULL DEFAULT '', `name` TEXT NOT NULL, `name_key` TEXT NOT NULL, `unit` TEXT NOT NULL, " +
                    "`pack_milli` INTEGER, `pack_unit` TEXT, `category_id` INTEGER, `low_stock_milli` INTEGER NOT NULL DEFAULT 0, " +
                    "`keep_days` INTEGER, `note` TEXT NOT NULL, `verified` INTEGER NOT NULL, `active` INTEGER NOT NULL, " +
                    "`merged_into` INTEGER, `is_private` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , " +
                    "FOREIGN KEY(`merged_into`) REFERENCES `inventory_items`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_items_uid` ON `inventory_items` (`uid`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_items_is_private_name_key` ON `inventory_items` (`is_private`, `name_key`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_items_category_id` ON `inventory_items` (`category_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_items_merged_into` ON `inventory_items` (`merged_into`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `stock_use` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`item_id` INTEGER NOT NULL, `from_date` INTEGER NOT NULL, `quantity_milli` INTEGER NOT NULL, " +
                    "`unit` TEXT NOT NULL, `days` INTEGER NOT NULL, `is_private` INTEGER NOT NULL DEFAULT 0, " +
                    "FOREIGN KEY(`item_id`) REFERENCES `inventory_items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_stock_use_item_id_from_date` ON `stock_use` (`item_id`, `from_date`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `item_aliases` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`key` TEXT NOT NULL, `item_id` INTEGER NOT NULL, `is_private` INTEGER NOT NULL DEFAULT 0, " +
                    "FOREIGN KEY(`item_id`) REFERENCES `inventory_items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_item_aliases_is_private_key` ON `item_aliases` (`is_private`, `key`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_item_aliases_item_id` ON `item_aliases` (`item_id`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `not_stock_names` (`key` TEXT NOT NULL, `is_private` INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(`is_private`, `key`))",
            )

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `stock_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uid` TEXT NOT NULL DEFAULT '', `item_id` INTEGER NOT NULL, `kind` TEXT NOT NULL, " +
                    "`quantity_milli` INTEGER NOT NULL, `unit` TEXT NOT NULL, `at` INTEGER NOT NULL, " +
                    "`is_private` INTEGER NOT NULL DEFAULT 0, " +
                    "FOREIGN KEY(`item_id`) REFERENCES `inventory_items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_stock_events_uid` ON `stock_events` (`uid`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_stock_events_item_id_at` ON `stock_events` (`item_id`, `at`)")
        }

        private fun createShoppingTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `shopping_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uid` TEXT NOT NULL DEFAULT '', `name` TEXT NOT NULL, `quantity_milli` INTEGER, `unit` TEXT, " +
                    "`priority` TEXT NOT NULL, `category_id` INTEGER, `buy_by` INTEGER, `stock_item_id` INTEGER, " +
                    "`is_private` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , " +
                    "FOREIGN KEY(`stock_item_id`) REFERENCES `inventory_items`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_shopping_items_uid` ON `shopping_items` (`uid`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_shopping_items_stock_item_id` ON `shopping_items` (`stock_item_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_shopping_items_category_id` ON `shopping_items` (`category_id`)")
        }

        private fun createPaymentTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `payment_methods` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uid` TEXT NOT NULL DEFAULT '', `name` TEXT NOT NULL, `type` TEXT NOT NULL, `active` INTEGER NOT NULL, " +
                    "`sort_order` INTEGER NOT NULL, `is_private` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL)",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_payment_methods_uid` ON `payment_methods` (`uid`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `payment_method_accounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`method_id` INTEGER NOT NULL, `account_id` INTEGER NOT NULL, `is_default` INTEGER NOT NULL DEFAULT 0, " +
                    "FOREIGN KEY(`method_id`) REFERENCES `payment_methods`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_payment_method_accounts_method_id_account_id` " +
                    "ON `payment_method_accounts` (`method_id`, `account_id`)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_method_accounts_account_id` ON `payment_method_accounts` (`account_id`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `purposes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uid` TEXT NOT NULL DEFAULT '', `name` TEXT NOT NULL, `active` INTEGER NOT NULL, " +
                    "`is_private` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_purposes_uid` ON `purposes` (`uid`)")
        }

        private fun createReminderTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `reminder_occurrences` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uid` TEXT NOT NULL DEFAULT '', `rule_id` INTEGER NOT NULL, `cycle` INTEGER NOT NULL, " +
                    "`kind` TEXT NOT NULL, `state` TEXT NOT NULL, `fire_on` INTEGER NOT NULL, `delivered_on` INTEGER, " +
                    "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`rule_id`) REFERENCES `recurring_rules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_reminder_occurrences_uid` ON `reminder_occurrences` (`uid`)")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_reminder_occurrences_rule_id_cycle_kind` " +
                    "ON `reminder_occurrences` (`rule_id`, `cycle`, `kind`)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminder_occurrences_state_fire_on` ON `reminder_occurrences` (`state`, `fire_on`)")
        }

        private fun createRewardTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `vouchers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uid` TEXT NOT NULL DEFAULT '', `name` TEXT NOT NULL, `merchant` TEXT NOT NULL, `value_minor` INTEGER, " +
                    "`valid_from` INTEGER, `expires_on` INTEGER, `state` TEXT NOT NULL, `used_on` INTEGER, " +
                    "`archived` INTEGER NOT NULL DEFAULT 0, `note` TEXT NOT NULL, `is_private` INTEGER NOT NULL DEFAULT 0, " +
                    "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_vouchers_uid` ON `vouchers` (`uid`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `reward_programs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uid` TEXT NOT NULL DEFAULT '', `name` TEXT NOT NULL, `points` INTEGER, `points_as_of` INTEGER, " +
                    "`expires_on` INTEGER, `active` INTEGER NOT NULL, `note` TEXT NOT NULL, " +
                    "`is_private` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_reward_programs_uid` ON `reward_programs` (`uid`)")
        }

        // The CREATE TABLE texts below must match app/schemas/.../7.json (Room exports it on compile; MigrationTest validates).
        private const val MIGRATION_6_7_CREATE_RULES_NEW =
            "CREATE TABLE IF NOT EXISTS `recurring_rules_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`uid` TEXT NOT NULL DEFAULT '', `is_private` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, " +
                "`updated_at` INTEGER NOT NULL, `execution_mode` TEXT NOT NULL DEFAULT 'ASK', " +
                "`tracked_from_cycle` INTEGER NOT NULL DEFAULT 0, `deleted_at` INTEGER, `end_cycle` INTEGER)"

        private const val MIGRATION_6_7_CREATE_VERSIONS =
            "CREATE TABLE IF NOT EXISTS `recurring_rule_versions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`uid` TEXT NOT NULL DEFAULT '', `rule_id` INTEGER NOT NULL, `effective_from_cycle` INTEGER NOT NULL, " +
                "`anchor_cycle` INTEGER NOT NULL, `type` TEXT NOT NULL, `amount_mode` TEXT NOT NULL, `amount` INTEGER, " +
                "`account_id` INTEGER NOT NULL, `to_account_id` INTEGER, `category_id` INTEGER, `is_refund` INTEGER NOT NULL, " +
                "`note` TEXT NOT NULL, `payee` TEXT NOT NULL, `frequency` TEXT NOT NULL, `repeat_interval` INTEGER NOT NULL, " +
                "`start_at` INTEGER NOT NULL, `bill_offset_days` INTEGER, `created_at` INTEGER NOT NULL, " +
                "FOREIGN KEY(`rule_id`) REFERENCES `recurring_rules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                "FOREIGN KEY(`to_account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )"

        private const val MIGRATION_6_7_CREATE_CYCLES =
            "CREATE TABLE IF NOT EXISTS `recurring_cycles` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`uid` TEXT NOT NULL DEFAULT '', `rule_id` INTEGER NOT NULL, `cycle` INTEGER NOT NULL, `state` TEXT NOT NULL, " +
                "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                "FOREIGN KEY(`rule_id`) REFERENCES `recurring_rules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"

        private const val MIGRATION_6_7_CREATE_PAUSES =
            "CREATE TABLE IF NOT EXISTS `recurring_pauses` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`uid` TEXT NOT NULL DEFAULT '', `rule_id` INTEGER NOT NULL, `from_cycle` INTEGER NOT NULL, " +
                "`to_cycle` INTEGER, `paused_at` INTEGER NOT NULL, `resumed_at` INTEGER, " +
                "FOREIGN KEY(`rule_id`) REFERENCES `recurring_rules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"

        private const val MIGRATION_6_7_CREATE_MEMBERS =
            "CREATE TABLE IF NOT EXISTS `recurring_rule_members` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`uid` TEXT NOT NULL DEFAULT '', `rule_uid` TEXT NOT NULL, `person_uid` TEXT NOT NULL, " +
                "`is_private` INTEGER NOT NULL DEFAULT 0, " +
                "FOREIGN KEY(`rule_uid`) REFERENCES `recurring_rules`(`uid`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`person_uid`) REFERENCES `family_people`(`uid`) ON UPDATE NO ACTION ON DELETE RESTRICT )"

        // Must match app/schemas/.../3.json exactly (MigrationTest validates it).
        private const val MIGRATION_2_3_CREATE_RULES =
            "CREATE TABLE IF NOT EXISTS `recurring_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, " +
                "`amount` INTEGER NOT NULL, `account_id` INTEGER NOT NULL, `to_account_id` INTEGER, `category_id` INTEGER, " +
                "`is_refund` INTEGER NOT NULL, `note` TEXT NOT NULL, `payee` TEXT NOT NULL, `frequency` TEXT NOT NULL, " +
                "`repeat_interval` INTEGER NOT NULL, `start_at` INTEGER NOT NULL, `posted_count` INTEGER NOT NULL, " +
                "`active` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                "FOREIGN KEY(`to_account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )"

        private fun addUidColumn(db: SupportSQLiteDatabase, table: String) {
            db.execSQL("ALTER TABLE `$table` ADD COLUMN `uid` TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE `$table` SET `uid` = lower(hex(randomblob(16))) WHERE `uid` = ''")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_${table}_uid` ON `$table` (`uid`)",
            )
        }

        private fun insertInitialVersions(db: SupportSQLiteDatabase, migrationTime: Long) {
            val accountUids = loadUids(db, "accounts")
            val categoryUids = loadUids(db, "categories")
            val billUids = loadUids(db, "bills")
            val recurringUids = loadUids(db, "recurring_rules")

            insertInitialVersions(db, "accounts", "account", migrationTime, "created_at", true) { row ->
                JSONObject()
                    .put("id", row.long("id"))
                    .put("uid", row.string("uid"))
                    .put("name", row.string("name"))
                    .put("type", row.string("type"))
                    .put("openingBalance", row.long("opening_balance"))
                    .put("includeInTotal", row.boolean("include_in_total"))
                    .put("archived", row.boolean("archived"))
                    .put("sortOrder", row.int("sort_order"))
                    .put("createdAt", row.long("created_at"))
                    .put("updatedAt", row.long("updated_at"))
                    .put("isPrivate", row.boolean("is_private"))
            }
            insertInitialVersions(db, "categories", "category", migrationTime, "created_at") { row ->
                JSONObject()
                    .put("id", row.long("id"))
                    .put("uid", row.string("uid"))
                    .put("name", row.string("name"))
                    .put("kind", row.string("kind"))
                    .put("iconKey", row.string("icon_key"))
                    .put("colorArgb", row.long("color_argb"))
                    .put("sortOrder", row.int("sort_order"))
                    .put("active", row.boolean("active"))
                    .put("createdAt", row.long("created_at"))
                    .put("updatedAt", row.long("updated_at"))
                    .putNullable("parentUid", row.nullableLong("parent_id")?.let { categoryUids.uid(it, "parent_id") })
            }
            insertInitialVersions(db, "transactions", "transaction", migrationTime, "created_at", true) { row ->
                JSONObject()
                    .put("id", row.long("id"))
                    .put("uid", row.string("uid"))
                    .put("type", row.string("type"))
                    .put("amount", row.long("amount"))
                    .put("accountUid", accountUids.uid(row.long("account_id"), "account_id"))
                    .putNullable("toAccountUid", row.nullableLong("to_account_id")?.let { accountUids.uid(it, "to_account_id") })
                    .putNullable("categoryUid", row.nullableLong("category_id")?.let { categoryUids.uid(it, "category_id") })
                    .put("isRefund", row.boolean("is_refund"))
                    .put("occurredAt", row.long("occurred_at"))
                    .put("note", row.string("note"))
                    .put("payee", row.string("payee"))
                    .put("createdAt", row.long("created_at"))
                    .put("updatedAt", row.long("updated_at"))
                    .putNullable("billUid", row.nullableLong("bill_id")?.let { billUids.uid(it, "bill_id") })
                    .putNullable("recurringUid", row.nullableLong("recurring_id")?.let { recurringUids.uid(it, "recurring_id") })
                    .put("isPrivate", row.boolean("is_private"))
            }
            insertInitialVersions(db, "bills", "bill", migrationTime, "created_at", true) { row ->
                JSONObject()
                    .put("id", row.long("id"))
                    .put("uid", row.string("uid"))
                    .put("merchant", row.string("merchant"))
                    .put("billDate", row.long("bill_date"))
                    .putNullable("total", row.nullableLong("total"))
                    .putNullable("accountUid", row.nullableLong("account_id")?.let { accountUids.uid(it, "account_id") })
                    .putNullable("imageFile", row.nullableString("image_file"))
                    .putNullable("ocrText", row.nullableString("ocr_text"))
                    .put("status", row.string("status"))
                    .put("createdAt", row.long("created_at"))
                    .put("updatedAt", row.long("updated_at"))
                    .put("isPrivate", row.boolean("is_private"))
            }
            insertInitialVersions(db, "bill_items", "bill_item", migrationTime) { row ->
                JSONObject()
                    .put("id", row.long("id"))
                    .put("uid", row.string("uid"))
                    .put("billUid", billUids.uid(row.long("bill_id"), "bill_id"))
                    .put("position", row.int("position"))
                    .put("description", row.string("description"))
                    .put("amount", row.long("amount"))
                    .putNullable("categoryUid", row.nullableLong("category_id")?.let { categoryUids.uid(it, "category_id") })
                    .put("included", row.boolean("included"))
            }
            insertInitialVersions(db, "budgets", "budget", migrationTime, privateAware = true) { row ->
                JSONObject()
                    .put("id", row.long("id"))
                    .put("uid", row.string("uid"))
                    .put("month", row.int("month"))
                    .putNullable("categoryUid", row.nullableLong("category_id")?.let { categoryUids.uid(it, "category_id") })
                    .put("limitAmount", row.long("limit_amount"))
                    .put("isPrivate", row.boolean("is_private"))
            }
            insertInitialVersions(db, "recurring_rules", "recurring_rule", migrationTime, "created_at", true) { row ->
                JSONObject()
                    .put("id", row.long("id"))
                    .put("uid", row.string("uid"))
                    .put("type", row.string("type"))
                    .put("amount", row.long("amount"))
                    .put("accountUid", accountUids.uid(row.long("account_id"), "account_id"))
                    .putNullable("toAccountUid", row.nullableLong("to_account_id")?.let { accountUids.uid(it, "to_account_id") })
                    .putNullable("categoryUid", row.nullableLong("category_id")?.let { categoryUids.uid(it, "category_id") })
                    .put("isRefund", row.boolean("is_refund"))
                    .put("note", row.string("note"))
                    .put("payee", row.string("payee"))
                    .put("frequency", row.string("frequency"))
                    .put("interval", row.int("repeat_interval"))
                    .put("startAt", row.long("start_at"))
                    .put("postedCount", row.int("posted_count"))
                    .put("active", row.boolean("active"))
                    .put("createdAt", row.long("created_at"))
                    .put("updatedAt", row.long("updated_at"))
                    .put("isPrivate", row.boolean("is_private"))
                    // amount_changes is added in MIGRATION_4_5; it does not exist yet at v3 -> v4.
                    .put("amountChanges", false)
            }
            insertInitialVersions(db, "item_rules", "item_rule", migrationTime, "updated_at") { row ->
                JSONObject()
                    .put("key", row.string("key"))
                    .put("uid", row.string("uid"))
                    .put("categoryUid", categoryUids.uid(row.long("category_id"), "category_id"))
                    .put("useCount", row.int("use_count"))
                    .put("updatedAt", row.long("updated_at"))
            }
        }

        private fun insertInitialVersions(
            db: SupportSQLiteDatabase,
            table: String,
            entityType: String,
            migrationTime: Long,
            createdAtColumn: String? = null,
            privateAware: Boolean = false,
            snapshot: (Cursor) -> JSONObject,
        ) {
            db.query("SELECT * FROM `$table`").use { rows ->
                while (rows.moveToNext()) {
                    val createdAt = createdAtColumn?.let { rows.long(it) } ?: migrationTime
                    val isPrivate = privateAware && rows.boolean("is_private")
                    val values = ContentValues().apply {
                        put("entity_type", entityType)
                        put("entity_uid", rows.string("uid"))
                        put("version", 1)
                        put("status", "APPROVED")
                        put("base_version", 0)
                        put("kind", "ADD")
                        put("deleted", 0)
                        put("snapshot", snapshot(rows).toString())
                        put("snapshot_format", 1)
                        put("author_id", "me")
                        put("author_name", "me")
                        put("created_at", createdAt)
                        put("is_private", if (isPrivate) 1 else 0)
                        put("event_uid", UUID.randomUUID().toString())
                        put("archived", 0)
                    }
                    db.insert("entity_versions", SQLiteDatabase.CONFLICT_ABORT, values)
                }
            }
        }

        private fun loadUids(db: SupportSQLiteDatabase, table: String): Map<Long, String> =
            buildMap {
                db.query("SELECT `id`, `uid` FROM `$table`").use { rows ->
                    while (rows.moveToNext()) put(rows.getLong(0), rows.getString(1))
                }
            }

        private fun Map<Long, String>.uid(id: Long, column: String): String =
            get(id) ?: error("Missing UID for existing $column reference")

        private fun Cursor.string(column: String): String = getString(getColumnIndexOrThrow(column))

        private fun Cursor.nullableString(column: String): String? =
            getColumnIndexOrThrow(column).let { index -> if (isNull(index)) null else getString(index) }

        private fun Cursor.long(column: String): Long = getLong(getColumnIndexOrThrow(column))

        private fun Cursor.nullableLong(column: String): Long? =
            getColumnIndexOrThrow(column).let { index -> if (isNull(index)) null else getLong(index) }

        private fun Cursor.int(column: String): Int = getInt(getColumnIndexOrThrow(column))

        private fun Cursor.boolean(column: String): Boolean = int(column) != 0

        private fun JSONObject.putNullable(name: String, value: Any?): JSONObject =
            put(name, value ?: JSONObject.NULL)

        /**
         * Explicit migrations, appended in order. Destructive migration is deliberately NOT enabled:
         * losing financial data on upgrade is never acceptable.
         */
        val MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
            MIGRATION_7_8,
        )

        internal fun insertCategories(
            db: SupportSQLiteDatabase,
            categories: List<CategoryEntity>,
            includeIdentity: Boolean = false,
        ): List<Long> =
            categories.map { c ->
                db.insert("categories", SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                    put("name", c.name)
                    put("kind", c.kind.name)
                    put("icon_key", c.iconKey)
                    put("color_argb", c.colorArgb)
                    put("sort_order", c.sortOrder)
                    put("active", if (c.active) 1 else 0)
                    put("created_at", c.createdAt)
                    put("updated_at", c.updatedAt)
                    if (c.parentId != null) put("parent_id", c.parentId) else putNull("parent_id")
                    if (includeIdentity) put("uid", c.uid)
                    // Only the first-run seed: MIGRATION_1_2 also inserts here, before the column exists.
                    if (includeIdentity && c.trackStock != null) put("track_stock", if (c.trackStock) 1 else 0)
                })
            }
    }
}

/** Seeds default categories (with grocery groups) and a Cash account when the database is first created. */
class SeedDefaultsCallback : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        val now = System.currentTimeMillis()
        val mains = DefaultData.categories(now)
        val ids = AppDatabase.insertCategories(db, mains, includeIdentity = true)
        val groceriesId = ids[mains.indexOfFirst { it.name == DefaultData.GROCERIES }]
        AppDatabase.insertCategories(db, DefaultData.groceryGroups(groceriesId, now), includeIdentity = true)
        DefaultData.accounts(now).forEach { a ->
            db.insert("accounts", SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                put("name", a.name)
                put("type", a.type.name)
                put("opening_balance", a.openingBalance)
                put("include_in_total", if (a.includeInTotal) 1 else 0)
                put("archived", if (a.archived) 1 else 0)
                put("sort_order", a.sortOrder)
                put("created_at", now)
                put("updated_at", now)
                put("uid", a.uid)
                put("is_private", if (a.isPrivate) 1 else 0)
            })
        }
    }
}

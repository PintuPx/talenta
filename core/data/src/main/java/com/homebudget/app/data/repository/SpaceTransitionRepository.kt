package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.PaymentMethodWithAccounts
import com.homebudget.app.data.db.TransactionWithLines
import com.homebudget.app.data.db.toStoredMonth
import com.homebudget.app.data.db.toYearMonth
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpaceTransitionRepository @Inject constructor(
    private val db: AppDatabase,
    private val writer: VersionedWriter,
) {
    // REVIEW: each shared row needs a tombstone before it can leave the shared space.
    /**
     * Moves everything of the shared space to the private space. Refused with an [IntegrityException], before
     * anything is written, when an entry, bill or budget it would change or move is in a closed month.
     */
    suspend fun makeExistingSharedRowsPrivate() {
        db.withTransaction {
            val stockReplaced = stockReplacements()
            val purposeReplaced = purposeReplacements()
            requireOpenMonths(stockReplaced, purposeReplaced)
            // v8: what exists in both spaces becomes one first, so the unique keys allow the move.
            repointEntries(stockReplaced, purposeReplaced)
            repointBills(stockReplaced, purposeReplaced)
            mergeSharedStockIntoPrivate(stockReplaced)
            mergeSharedPurposesIntoPrivate(purposeReplaced)
            val changes = buildList {
                db.accountDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change("account", row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.accountDao().update(privateRow)
                        },
                    )
                }
                db.transactionDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(
                            "transaction",
                            row.uid,
                            false,
                            "MAKE_PRIVATE",
                            privateRow,
                            month = YearMonth.from(FloatingTime.fromStored(row.occurredAt)).toStoredMonth(),
                        ) { db.transactionDao().update(privateRow) },
                    )
                }
                val transactionMonths = db.transactionDao().getAll().associate { row ->
                    row.uid to YearMonth.from(FloatingTime.fromStored(row.occurredAt)).toStoredMonth()
                }
                db.familyAllocationDao().getAllTransactionMembersForBackup().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(
                            "transaction_member",
                            row.uid,
                            false,
                            "MAKE_PRIVATE",
                            privateRow,
                            month = transactionMonths[row.transactionUid],
                        ) { db.familyAllocationDao().updateTransactionMember(privateRow) },
                    )
                }
                db.investmentValueDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(
                            "investment_value",
                            row.uid,
                            false,
                            "MAKE_PRIVATE",
                            privateRow,
                        ) { db.investmentValueDao().update(privateRow) },
                    )
                }
                db.billDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    val month = YearMonth.from(FloatingTime.fromStored(row.billDate)).toStoredMonth()
                    add(
                        writer.change("bill", row.uid, false, "MAKE_PRIVATE", privateRow, month = month) {
                            db.billDao().update(privateRow)
                        },
                    )
                }
                db.budgetDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(
                            "budget",
                            row.uid,
                            false,
                            "MAKE_PRIVATE",
                            privateRow,
                            month = row.month,
                        ) { db.budgetDao().update(privateRow) },
                    )
                }
                val movingRules = db.recurringDao().getAll().filterNot { it.isPrivate }
                movingRules.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(RepeatingHistoryTypes.RULE, row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.recurringDao().update(privateRow)
                        },
                    )
                }
                // Versions, cycle records and pauses have no space column: they follow their rule, but their
                // History is per space, so each gets its own move (shared tombstone, private copy).
                val movingRuleIds = movingRules.mapTo(HashSet()) { it.id }
                db.recurringDao().getAllVersions().filter { it.ruleId in movingRuleIds }.forEach { row ->
                    add(writer.change(RepeatingHistoryTypes.VERSION, row.uid, false, "MAKE_PRIVATE", row) {})
                }
                db.recurringDao().getAllCycles().filter { it.ruleId in movingRuleIds }.forEach { row ->
                    add(writer.change(RepeatingHistoryTypes.CYCLE, row.uid, false, "MAKE_PRIVATE", row) {})
                }
                db.recurringDao().getAllPauses().filter { it.ruleId in movingRuleIds }.forEach { row ->
                    add(writer.change(RepeatingHistoryTypes.PAUSE, row.uid, false, "MAKE_PRIVATE", row) {})
                }
                // A rule's people (recurring_rule_members) carry their own space flag and move with the rule.
                db.recurringDao().getAllMembers().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change(RepeatingHistoryTypes.MEMBER, row.uid, false, "MAKE_PRIVATE", privateRow) {
                            // The DAO has no update: replace the row (same uid, rule and person; a new id).
                            db.recurringDao().deleteMember(row.id)
                            db.recurringDao().insertMember(privateRow.copy(id = 0))
                        },
                    )
                }
                // v8: methods move with their accounts, so their links stay.
                db.paymentMethodDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    val links = db.paymentMethodDao().getLinksForMethod(row.id)
                    add(
                        writer.change(
                            "payment_method", row.uid, false, "MAKE_PRIVATE", PaymentMethodWithAccounts(privateRow, links),
                        ) { db.paymentMethodDao().update(privateRow) },
                    )
                }
                db.purposeDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change("purpose", row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.purposeDao().update(privateRow)
                        },
                    )
                }
                // v8: moved, never merged by name: two records may share a name.
                db.voucherDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change("voucher", row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.voucherDao().update(privateRow)
                        },
                    )
                }
                db.rewardProgramDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change("reward_program", row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.rewardProgramDao().update(privateRow)
                        },
                    )
                }
                db.stockDao().getAllItems().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change("stock_item", row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.stockDao().updateItem(privateRow)
                        },
                    )
                }
                db.shoppingDao().getAll().filterNot { it.isPrivate }.forEach { row ->
                    val privateRow = row.copy(isPrivate = true)
                    add(
                        writer.change("shopping_item", row.uid, false, "MAKE_PRIVATE", privateRow) {
                            db.shoppingDao().update(privateRow)
                        },
                    )
                }
            }
            writer.applyBulk(changes)
            // Not in History: they follow their items. Reminder records follow their rule and have no space.
            db.stockDao().makeUseSharedPrivate()
            db.stockDao().makeAliasesSharedPrivate()
            db.stockDao().makeNotStockNamesSharedPrivate()
            db.stockDao().makeEventsSharedPrivate()
        }
    }

    /** Shared stock item id to the id of the private item with the same name key. */
    private suspend fun stockReplacements(): Map<Long, Long> {
        val items = db.stockDao().getAllItems()
        val privateByKey = items.filter { it.isPrivate }.associateBy { it.nameKey }
        return items.filter { !it.isPrivate }
            .mapNotNull { item -> privateByKey[item.nameKey]?.let { item.id to it.id } }
            .toMap()
    }

    /** Shared purpose id to the id of the private purpose with the same name, ignoring case. */
    private suspend fun purposeReplacements(): Map<Long, Long> {
        val purposes = db.purposeDao().getAll()
        val privateByName = purposes.filter { it.isPrivate }.associateBy { it.name.trim().lowercase() }
        return purposes.filter { !it.isPrivate }
            .mapNotNull { shared -> privateByName[shared.name.trim().lowercase()]?.let { shared.id to it.id } }
            .toMap()
    }

    /**
     * A closed month is locked, and a move of only a part is not wanted: every entry (with its For rows), bill and
     * budget that would move, and every private entry or bill the merge would change, must be in an open month.
     */
    private suspend fun requireOpenMonths(stock: Map<Long, Long>, purposes: Map<Long, Long>) {
        val closed = db.monthLockDao().getAll().mapTo(HashSet()) { it.month }
        if (closed.isEmpty()) return
        val linesByTransaction = db.expenseLineDao().getAll().groupBy { it.transactionId }
        val itemsByBill = db.billDao().getAllItems().groupBy { it.billId }
        val sharedShareUids = db.familyAllocationDao().getAllTransactionMembersForBackup()
            .filterNot { it.isPrivate }.mapTo(HashSet()) { it.transactionUid }
        val months = buildList {
            db.transactionDao().getAll().filter { row ->
                !row.isPrivate || row.uid in sharedShareUids || row.purposeId in purposes ||
                    linesByTransaction[row.id].orEmpty().any { it.stockItemId in stock }
            }.forEach { add(storedMonthOf(it.occurredAt)) }
            db.billDao().getAll().filter { row ->
                !row.isPrivate || row.purposeId in purposes ||
                    itemsByBill[row.id].orEmpty().any { it.stockItemId in stock }
            }.forEach { add(storedMonthOf(it.billDate)) }
            db.budgetDao().getAll().filterNot { it.isPrivate }.forEach { add(it.month) }
        }
        val names = months.filter { it in closed }.distinct().sorted().map { it.toYearMonth().format(MONTH_NAME) }
        if (names.isEmpty()) return
        val one = names.size == 1
        throw IntegrityException(
            "Nothing was moved because ${names.joinToString(", ")} ${if (one) "is" else "are"} closed. " +
                "Reopen the ${if (one) "month" else "months"} and try again.",
        )
    }

    private fun storedMonthOf(stored: Long): Int = YearMonth.from(FloatingTime.fromStored(stored)).toStoredMonth()

    /**
     * Points the entries and their lines at the private purpose and stock items. A private entry records the change
     * here; a shared one is recorded by its move, which follows, so shared History never names a private record.
     */
    private suspend fun repointEntries(stock: Map<Long, Long>, purposes: Map<Long, Long>) {
        if (stock.isEmpty() && purposes.isEmpty()) return
        val linesByTransaction = db.expenseLineDao().getAll().groupBy { it.transactionId }
        db.transactionDao().getAll().forEach { row ->
            val lines = linesByTransaction[row.id].orEmpty()
            val newLines = lines.map { line -> stock[line.stockItemId]?.let { line.copy(stockItemId = it) } ?: line }
            val updated = purposes[row.purposeId]?.let { row.copy(purposeId = it) } ?: row
            if (updated == row && newLines == lines) return@forEach
            val write: suspend () -> Unit = {
                db.transactionDao().update(updated)
                db.expenseLineDao().updateAll(newLines)
            }
            if (row.isPrivate) {
                writer.applyFollowing(
                    writer.change(
                        "transaction", row.uid, true, "EDIT", TransactionWithLines(updated, newLines),
                        month = storedMonthOf(row.occurredAt), applyCurrent = write,
                    ),
                ).requireAccepted()
            } else {
                write()
            }
        }
    }

    /**
     * As [repointEntries], for bills. A moving bill's lines have no move of their own, so every changed line is
     * recorded here, in the private space.
     */
    private suspend fun repointBills(stock: Map<Long, Long>, purposes: Map<Long, Long>) {
        if (stock.isEmpty() && purposes.isEmpty()) return
        val bills = db.billDao().getAll()
        bills.forEach { row ->
            val updated = purposes[row.purposeId]?.let { row.copy(purposeId = it) } ?: return@forEach
            if (row.isPrivate) {
                writer.applyFollowing(
                    writer.change("bill", row.uid, true, "EDIT", updated, month = storedMonthOf(row.billDate)) {
                        db.billDao().update(updated)
                    },
                ).requireAccepted()
            } else {
                db.billDao().update(updated)
            }
        }
        val billsById = bills.associateBy { it.id }
        db.billDao().getAllItems().forEach { line ->
            val updated = stock[line.stockItemId]?.let { line.copy(stockItemId = it) } ?: return@forEach
            val month = billsById[line.billId]?.let { storedMonthOf(it.billDate) }
            writer.applyFollowing(
                writer.change("bill_item", line.uid, true, "EDIT", updated, month = month) {
                    db.billDao().updateItem(updated)
                },
            ).requireAccepted()
        }
    }

    /**
     * A shared stock item whose name key the private space already has: everything of it is pointed at the private
     * item and the shared one is removed. Where both have the same use date, alias, not-stock name or list entry,
     * the private row stays. Entry and bill lines are already repointed.
     */
    private suspend fun mergeSharedStockIntoPrivate(replaced: Map<Long, Long>) {
        val stock = db.stockDao()
        val aliases = stock.getAllAliases()
        val privateAliasKeys = aliases.filter { it.isPrivate }.mapTo(HashSet()) { it.key }
        aliases.filter { !it.isPrivate && it.key in privateAliasKeys }.forEach { stock.deleteAlias(it.id) }
        val names = stock.getAllNotStockNames()
        val privateNames = names.filter { it.isPrivate }.mapTo(HashSet()) { it.key }
        names.filter { !it.isPrivate && it.key in privateNames }.forEach { stock.deleteNotStockName(it.key, false) }

        if (replaced.isEmpty()) return

        stock.getAllEvents().forEach { event ->
            replaced[event.itemId]?.let { stock.updateEvent(event.copy(itemId = it)) }
        }
        stock.getAllAliases().forEach { alias ->
            replaced[alias.itemId]?.let { stock.updateAlias(alias.copy(itemId = it)) }
        }
        val privateIds = replaced.values.toSet()
        val uses = stock.getAllUse()
        val useDates = uses.filter { it.itemId in privateIds }.mapTo(HashSet()) { it.itemId to it.fromDate }
        uses.forEach { use ->
            val target = replaced[use.itemId] ?: return@forEach
            if (useDates.add(target to use.fromDate)) {
                stock.updateUse(use.copy(itemId = target))
            } else {
                stock.deleteUse(use.id)
            }
        }
        val entries = db.shoppingDao().getAll()
        val listed = entries.mapNotNullTo(HashSet()) { it.stockItemId }
        entries.forEach { entry ->
            val target = replaced[entry.stockItemId] ?: return@forEach
            if (listed.add(target)) {
                db.shoppingDao().update(entry.copy(stockItemId = target))
            } else {
                // Removed from the shared space with a tombstone, like every row that leaves it.
                writer.applyFollowing(
                    writer.change("shopping_item", entry.uid, false, "DELETE", entry, deleted = true) {
                        db.shoppingDao().delete(entry.id)
                    },
                ).requireAccepted()
            }
        }
        stock.getAllItems().forEach { item ->
            replaced[item.mergedInto]?.let { stock.updateItem(item.copy(mergedInto = it)) }
        }
        stock.getAllItems().filter { it.id in replaced }.forEach { item ->
            writer.applyFollowing(
                writer.change("stock_item", item.uid, false, "DELETE", item, deleted = true) { stock.deleteItem(item.id) },
            ).requireAccepted()
        }
    }

    /** A shared purpose whose name, ignoring case, the private space has: the private one takes its place. */
    private suspend fun mergeSharedPurposesIntoPrivate(replaced: Map<Long, Long>) {
        if (replaced.isEmpty()) return
        val purposes = db.purposeDao().getAll()
        purposes.filter { it.id in replaced }.forEach { row ->
            writer.applyFollowing(
                writer.change("purpose", row.uid, false, "DELETE", row, deleted = true) { db.purposeDao().delete(row.id) },
            ).requireAccepted()
        }
    }

    private companion object {
        val MONTH_NAME: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    }
}

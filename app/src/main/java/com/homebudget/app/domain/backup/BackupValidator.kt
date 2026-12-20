package com.homebudget.app.domain.backup

import com.homebudget.app.domain.finance.ExpenseLineRules
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.InventoryItem
import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.RequestStatus
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.proposal.ProposalKind
import com.homebudget.app.domain.proposal.ProposalStatus
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.VersionFacts
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

/**
 * Upper bounds for restored values. They are looser than the limits the screens and repositories apply,
 * so every backup the app wrote still restores, but they stop absurd values from reaching the database.
 */
object BackupLimits {
    /** Row ids stay far below Long.MAX_VALUE so new rows can always get an id after a restore. */
    const val MAX_ID = 1L shl 40
    const val MAX_NAME = 200
    const val MAX_NOTE = 2_000
    const val MAX_PAYEE = 500
    const val MAX_SHORT_TEXT = 500
    const val MAX_OCR_TEXT = 50_000
    const val MAX_SNAPSHOT = 200_000
    const val MAX_ROWS = 1_000_000

    val ENTITY_TYPE = Regex("[a-z_]{1,40}")
    val VERSION_KIND = Regex("[A-Z_]{1,40}")
}

/**
 * Full structural and financial validation of a backup before anything is written to the database.
 * Returns a user-presentable reason for the first problem found, or null when the file is valid.
 */
object BackupValidator {
    /** Same limit as bill review and `BillRepository`. */
    const val MAX_RECEIPT_NUMBER = 30


    fun validate(f: BackupFile): String? {
        // Repeated from BackupCodec.decode so restore() is safe even for a BackupFile built in code.
        if (f.format != BackupFile.FORMAT_ID) return "This is not a backup created by this app"
        if (f.formatVersion > BackupFile.CURRENT_FORMAT_VERSION) {
            return "This backup was created by a newer version of the app. Please update the app first."
        }
        if (f.formatVersion < 1) return "Unsupported backup version"
        if (f.currencyCode !in MoneyFormatter.SUPPORTED) return "Unsupported currency '${f.currencyCode}'"
        checkLimits(f)?.let { return it }

        val accountIds = HashSet<Long>()
        val accountTypesById = HashMap<Long, String>()
        for (a in f.accounts) {
            if (a.id <= 0 || !accountIds.add(a.id)) return "Duplicate or invalid account id ${a.id}"
            if (a.name.isBlank()) return "An account has no name"
            if (AccountType.entries.none { it.name == a.type }) return "Unknown account type '${a.type}'"
            if (a.openingBalance !in -Money.MAX_AMOUNT..Money.MAX_AMOUNT) return "Account '${a.name}' has an invalid opening balance"
            if (a.type == AccountType.INVESTMENT.name && a.openingBalance < 0) {
                return "Investment account '${a.name}' has an invalid opening balance"
            }
            accountTypesById[a.id] = a.type
        }
        val privateAccountIds = f.accounts.filter { it.isPrivate }.map { it.id }.toSet()
        checkCards(f)?.let { return it }

        val categoryKinds = HashMap<Long, CategoryKind>()
        for (c in f.categories) {
            if (c.id <= 0 || categoryKinds.containsKey(c.id)) return "Duplicate or invalid category id ${c.id}"
            if (c.name.isBlank()) return "A category has no name"
            val kind = CategoryKind.entries.firstOrNull { it.name == c.kind } ?: return "Unknown category kind '${c.kind}'"
            categoryKinds[c.id] = kind
        }
        val parents = f.categories.associate { it.id to it.parentId }
        for (c in f.categories) {
            val parentId = c.parentId ?: continue
            val parentKind = categoryKinds[parentId] ?: return "Category '${c.name}' refers to a missing main group"
            if (parents[parentId] != null) return "Category '${c.name}' is nested more than two levels deep"
            if (parentKind != categoryKinds[c.id]) return "Category '${c.name}' has a main group of a different type"
        }

        val billIds = HashSet<Long>()
        for (b in f.bills) {
            if (b.id <= 0 || !billIds.add(b.id)) return "Duplicate or invalid bill id ${b.id}"
            if (BillStatus.entries.none { it.name == b.status }) return "Bill ${b.id} has an unknown status"
            if (b.accountId != null && b.accountId !in accountIds) return "Bill ${b.id} refers to a missing account"
            if (!b.isPrivate && b.accountId in privateAccountIds) return "Shared bill ${b.id} uses a private account"
            if (b.total != null && (b.total < 0 || b.total > Money.MAX_AMOUNT)) return "Bill ${b.id} has an invalid total"
            if (b.imageFile != null && !b.imageFile.matches(Regex("[A-Za-z0-9._-]+"))) return "Bill ${b.id} has an invalid photo name"
            try {
                val billDate = LocalDateTime.parse(b.billDate)
                val keepUntil = b.keepUntil?.let(LocalDateTime::parse)
                if (keepUntil != null && keepUntil.toLocalDate() < billDate.toLocalDate()) {
                    return "Bill ${b.id} is kept until a date before the bill date"
                }
            } catch (e: DateTimeParseException) {
                return "Bill ${b.id} has an invalid date"
            }
            if ((b.receiptNumber?.trim()?.length ?: 0) > MAX_RECEIPT_NUMBER) return "Bill ${b.id} has a receipt number that is too long"
        }
        val billItemIds = HashSet<Long>()
        for (i in f.billItems) {
            if (i.id <= 0 || !billItemIds.add(i.id)) return "Duplicate or invalid bill item id ${i.id}"
            if (i.billId !in billIds) return "Bill item ${i.id} refers to a missing bill"
            if (i.amount < 0 || i.amount > Money.MAX_AMOUNT) return "Bill item ${i.id} has an invalid amount"
            if (LineQuantity.problem(i.quantityMilli, i.unit) != null) return "Bill item ${i.id} has an invalid quantity or unit"
            if (i.categoryId != null && categoryKinds[i.categoryId] != CategoryKind.EXPENSE) {
                return "Bill item ${i.id} refers to a missing or non-expense category"
            }
        }
        val ruleKeys = HashSet<String>()
        for (r in f.itemRules) {
            if (r.key.isBlank() || !ruleKeys.add(r.key)) return "Duplicate or empty item rule"
            if (categoryKinds[r.categoryId] == null) return "Item rule '${r.key}' refers to a missing category"
        }

        val ruleIds = HashSet<Long>()
        if (f.formatVersion >= 10) {
            checkRules(f, accountIds, accountTypesById, privateAccountIds, categoryKinds, ruleIds)?.let { return it }
        } else for (r in f.recurringRules) {
            if (r.id <= 0 || !ruleIds.add(r.id)) return "Duplicate or invalid repeating transaction id ${r.id}"
            val type = TransactionType.entries.firstOrNull { it.name == r.type } ?: return "Repeating transaction ${r.id} has an unknown type"
            if (r.amountChanges && (type != TransactionType.EXPENSE || r.isRefund)) {
                return "Repeating transaction ${r.id} can change amounts only for non-refund expenses"
            }
            if (Frequency.entries.none { it.name == r.frequency }) return "Repeating transaction ${r.id} has an unknown frequency"
            val interval = r.interval
            val postedCount = r.postedCount
            if (interval == null || interval !in 1..366 || postedCount == null || postedCount < 0 || r.active == null) {
                return "Repeating transaction ${r.id} has an invalid schedule"
            }
            val amount = r.amount
            if (amount == null || amount <= 0 || amount > Money.MAX_AMOUNT) return "Repeating transaction ${r.id} has an invalid amount"
            val accountId = r.accountId
            if (accountId == null || accountId !in accountIds) return "Repeating transaction ${r.id} refers to a missing account"
            if (!r.isPrivate && (accountId in privateAccountIds || r.toAccountId in privateAccountIds)) {
                return "Shared repeating transaction ${r.id} uses a private account"
            }
            try {
                LocalDateTime.parse(r.startAt ?: return "Repeating transaction ${r.id} has an invalid start date")
            } catch (e: DateTimeParseException) {
                return "Repeating transaction ${r.id} has an invalid start date"
            }
            when (type) {
                TransactionType.TRANSFER -> {
                    val to = r.toAccountId ?: return "Repeating transfer ${r.id} has no destination account"
                    if (to !in accountIds || to == accountId) return "Repeating transfer ${r.id} has an invalid destination account"
                }
                TransactionType.INCOME, TransactionType.EXPENSE -> {
                    if (accountTypesById[accountId] == AccountType.INVESTMENT.name) {
                        return "Repeating income or expense ${r.id} cannot use an investment account"
                    }
                    val kind = r.categoryId?.let { categoryKinds[it] } ?: return "Repeating transaction ${r.id} refers to a missing category"
                    val expected = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                    if (kind != expected) return "Repeating transaction ${r.id} has a category of the wrong kind"
                }
            }
        }

        val privateBillIds = f.bills.filter { it.isPrivate }.map { it.id }.toSet()
        val privateRuleIds = f.recurringRules.filter { it.isPrivate }.map { it.id }.toSet()
        val ruleById = f.recurringRules.associateBy { it.id }
        val seenCycles = HashSet<Pair<Long, Int>>()
        val txIds = HashSet<Long>()
        val lineIds = HashSet<Long>()
        val lineUids = HashSet<String>()
        for (t in f.transactions) {
            if (t.id <= 0 || !txIds.add(t.id)) return "Duplicate or invalid transaction id ${t.id}"
            val type = TransactionType.entries.firstOrNull { it.name == t.type } ?: return "Unknown transaction type '${t.type}'"
            if (t.amount <= 0 || t.amount > Money.MAX_AMOUNT) return "Transaction ${t.id} has an invalid amount"
            if (t.accountId !in accountIds) return "Transaction ${t.id} refers to a missing account"
            if (t.billId != null && t.billId !in billIds) return "Transaction ${t.id} refers to a missing bill"
            if (t.recurringId != null && t.recurringId !in ruleIds) return "Transaction ${t.id} refers to a missing repeating transaction"
            if (!t.isPrivate && (t.accountId in privateAccountIds || t.toAccountId in privateAccountIds)) {
                return "Shared transaction ${t.id} uses a private account"
            }
            if (t.recurringCycle != null) {
                checkTransactionCycle(f, t, t.recurringCycle, ruleById, seenCycles)?.let { return it }
            }
            if (!t.isPrivate && (t.billId in privateBillIds || t.recurringId in privateRuleIds)) {
                return "Shared transaction ${t.id} refers to a private bill or repeating transaction"
            }
            try {
                LocalDateTime.parse(t.occurredAtIso)
            } catch (e: DateTimeParseException) {
                return "Transaction ${t.id} has an invalid date"
            }
            if (t.lines.isNotEmpty()) checkLines(t, type, categoryKinds, lineIds, lineUids)?.let { return it }
            when (type) {
                TransactionType.TRANSFER -> {
                    val to = t.toAccountId ?: return "Transfer ${t.id} has no destination account"
                    if (to !in accountIds) return "Transfer ${t.id} refers to a missing account"
                    if (to == t.accountId) return "Transfer ${t.id} has the same source and destination"
                    if (t.categoryId != null || t.isRefund) return "Transfer ${t.id} must not have a category or refund flag"
                }
                TransactionType.INCOME, TransactionType.EXPENSE -> {
                    if (accountTypesById[t.accountId] == AccountType.INVESTMENT.name) {
                        val bill = t.billId?.let { id -> f.bills.firstOrNull { it.id == id } }
                        if (bill != null) {
                            val merchant = bill.merchant.trim()
                            val name = if (merchant.isEmpty()) "Bill ${bill.id}" else "$merchant, ${bill.billDate.take(10)}"
                            return "The bill $name is paid from an investment account. Choose another Paid from account for it."
                        }
                        return "Income or expense ${t.id} cannot use an investment account"
                    }
                    if (t.toAccountId != null) return "Transaction ${t.id} must not have a destination account"
                    // v9: an expense with lines has no group of its own (checkLines did the rest).
                    if (t.lines.isNotEmpty()) continue
                    val catId = t.categoryId ?: return "Transaction ${t.id} has no category"
                    val kind = categoryKinds[catId] ?: return "Transaction ${t.id} refers to a missing category"
                    val expected = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                    if (kind != expected) return "Transaction ${t.id} has a category of the wrong kind"
                    if (type == TransactionType.INCOME && t.isRefund) return "Income ${t.id} cannot be a refund"
                }
            }
        }

        val budgetIds = HashSet<Long>()
        // One budget per month, category (null = overall) and space, as the app itself keeps it.
        val budgetKeys = HashSet<Triple<Int, Long?, Boolean>>()
        for (b in f.budgets) {
            if (b.id <= 0 || !budgetIds.add(b.id)) return "Duplicate or invalid budget id ${b.id}"
            val month = b.month % 100
            if (b.month / 100 !in 1900..2999 || month !in 1..12) return "Budget ${b.id} has an invalid month"
            if (b.limitAmount < 0 || b.limitAmount > Money.MAX_AMOUNT) return "Budget ${b.id} has an invalid limit"
            if (b.categoryId != null && categoryKinds[b.categoryId] != CategoryKind.EXPENSE) {
                return "Budget ${b.id} refers to a missing or non-expense category"
            }
            if (!budgetKeys.add(Triple(b.month, b.categoryId, b.isPrivate))) {
                return "Backup has two budgets for the same month and category"
            }
        }
        val itemIds = HashSet<Long>()
        for (i in f.inventoryItems) {
            if (i.id <= 0 || !itemIds.add(i.id)) return "Duplicate or invalid stock item id ${i.id}"
            if (StockUnit.entries.none { it.name == i.unit }) return "Stock item ${i.id} has an unknown unit"
            InventoryRules.validate(InventoryItem(i.id, i.name, StockUnit.valueOf(i.unit), i.quantityMilli, i.lowStockMilli, i.note))
                ?.let { return "Stock item ${i.id}: $it" }
        }
        val requestIds = HashSet<Long>()
        for (r in f.purchaseRequests) {
            if (r.id <= 0 || !requestIds.add(r.id)) return "Duplicate or invalid purchase request id ${r.id}"
            if (r.itemId !in itemIds) return "Purchase request ${r.id} refers to a missing stock item"
            if (RequestStatus.entries.none { it.name == r.status }) return "Purchase request ${r.id} has an unknown status"
            if (r.quantityMilli <= 0 || r.quantityMilli > InventoryRules.MAX_QUANTITY_MILLI) return "Purchase request ${r.id} has an invalid quantity"
        }
        val proposalIds = HashSet<Long>()
        val proposalUuids = HashSet<String>()
        for (p in f.proposals) {
            if (p.id <= 0 || !proposalIds.add(p.id)) return "Duplicate or invalid request id ${p.id}"
            if (p.uuid.isBlank() || !proposalUuids.add(p.uuid)) return "Duplicate request ${p.id}"
            if (ProposalKind.entries.none { it.name == p.kind }) return "Request ${p.id} has an unknown kind"
            if (ProposalStatus.entries.none { it.name == p.status }) return "Request ${p.id} has an unknown status"
        }

        if (f.formatVersion >= 5) {
            fun invalidUids(values: List<String>): Boolean =
                values.any { it.isBlank() } || values.size != values.toSet().size

            if (invalidUids(f.accounts.map { it.uid })) return "Accounts have missing or duplicate identities"
            if (invalidUids(f.categories.map { it.uid })) return "Categories have missing or duplicate identities"
            if (invalidUids(f.transactions.map { it.uid })) return "Transactions have missing or duplicate identities"
            if (invalidUids(f.bills.map { it.uid })) return "Bills have missing or duplicate identities"
            if (invalidUids(f.billItems.map { it.uid })) return "Bill lines have missing or duplicate identities"
            if (invalidUids(f.budgets.map { it.uid })) return "Budgets have missing or duplicate identities"
            if (invalidUids(f.recurringRules.map { it.uid })) return "Repeating transactions have missing or duplicate identities"
            if (invalidUids(f.itemRules.map { it.uid })) return "Learned rules have missing or duplicate identities"

            val versionIds = HashSet<Long>()
            val eventUids = HashSet<String>()
            val versionStatuses = setOf("APPROVED", "PENDING", "REJECTED", "SUPERSEDED")
            for (v in f.entityVersions) {
                if (v.id <= 0 || !versionIds.add(v.id)) return "Duplicate or invalid history id ${v.id}"
                if (v.entityType.isBlank() || v.entityUid.isBlank()) return "A history entry has no entity identity"
                if (v.version < 0 || v.baseVersion < 0 || v.snapshotFormat < 1) return "History entry ${v.id} has invalid version data"
                if (v.status !in versionStatuses) return "History entry ${v.id} has an unknown status"
                if (v.snapshot.isBlank()) return "History entry ${v.id} has no snapshot"
                if (!v.entityType.matches(BackupLimits.ENTITY_TYPE)) return "History entry ${v.id} has an unknown type"
                if (!v.kind.matches(BackupLimits.VERSION_KIND)) return "History entry ${v.id} has an unknown change kind"
                if (!isJsonObject(v.snapshot)) return "History entry ${v.id} has an unreadable snapshot"
                if (v.eventUid.isBlank() || !eventUids.add(v.eventUid)) return "Duplicate or empty history event identity"
            }

            val lockedMonths = HashSet<Int>()
            for (lock in f.monthLocks) {
                val month = lock.month % 100
                if (lock.month / 100 !in 1900..2999 || month !in 1..12 || !lockedMonths.add(lock.month)) {
                    return "A month lock has an invalid or duplicate month"
                }
            }

            val memberIds = HashSet<String>()
            for (member in f.members) {
                if (member.memberId.isBlank() || !memberIds.add(member.memberId)) return "Duplicate or empty family member identity"
                if (member.name.isBlank() || member.email.isBlank()) return "A family member has no name or email"
                if (member.role !in setOf("ADMIN", "REVIEWER", "READ_ONLY")) return "A family member has an unknown role"
                if (member.appVersionCode < 0 || member.syncFormat < 1) return "A family member has invalid version information"
            }
            if (f.members.any { it.active } && f.members.count { it.active && it.role == "ADMIN" } != 1) {
                return "A family backup must have exactly one active Admin"
            }
        }
        if (f.formatVersion >= 6) {
            val peopleByUid = HashMap<String, BackupFamilyPerson>()
            val personIds = HashSet<Long>()
            for (person in f.familyPeople) {
                if (person.id <= 0 || !personIds.add(person.id)) return "Duplicate or invalid expense member id"
                if (person.uid.isBlank() || peopleByUid.put(person.uid, person) != null) {
                    return "Expense members have missing or duplicate identities"
                }
                if (person.name.isBlank() || person.name.length > 50) return "An expense member has an invalid name"
            }
            val personNames = f.familyPeople.map { it.name.trim().replace(Regex("\\s+"), " ").lowercase() }
            if (personNames.size != personNames.toSet().size) return "Expense member names must be unique"

            val tagsByUid = HashMap<String, BackupFamilyTag>()
            val tagIds = HashSet<Long>()
            for (tag in f.familyTags) {
                if (tag.id <= 0 || !tagIds.add(tag.id)) return "Duplicate or invalid expense tag id"
                if (tag.uid.isBlank() || tagsByUid.put(tag.uid, tag) != null) {
                    return "Expense tags have missing or duplicate identities"
                }
                if (tag.name.isBlank() || tag.name.length > 50 || tag.name.equals("All", ignoreCase = true)) {
                    return "An expense tag has an invalid name"
                }
            }
            val tagNames = f.familyTags.map { it.name.trim().replace(Regex("\\s+"), " ").lowercase() }
            if (tagNames.size != tagNames.toSet().size) return "Expense tag names must be unique"
            val familyTagMemberIds = HashSet<Long>()
            if (f.familyTagMembers.any {
                    it.id <= 0 || !familyTagMemberIds.add(it.id) ||
                        it.uid.isBlank() || it.tagUid !in tagsByUid || it.personUid !in peopleByUid
                }
            ) {
                return "An expense tag refers to a missing member or tag"
            }
            val tagLinks = f.familyTagMembers.map { it.tagUid to it.personUid }
            if (tagLinks.size != tagLinks.toSet().size ||
                f.familyTagMembers.map { it.uid }.let { it.size != it.toSet().size }
            ) {
                return "Expense tag links have duplicate identities"
            }

            val transactionsByUid = f.transactions.associateBy { it.uid }
            val sharesByTransaction = f.transactionMembers.groupBy { it.transactionUid }
            val transactionMemberIds = HashSet<Long>()
            if (f.transactionMembers.any {
                    it.id <= 0 || !transactionMemberIds.add(it.id) ||
                        it.uid.isBlank() || it.transactionUid !in transactionsByUid || it.personUid !in peopleByUid ||
                        it.shareAmount < 0 || it.shareAmount > Money.MAX_AMOUNT
                }
            ) {
                return "A transaction member link has invalid references or amount"
            }
            if (f.transactionMembers.map { it.uid }.let { it.size != it.toSet().size }) {
                return "Transaction member links have duplicate identities"
            }
            if (f.transactionMembers.map { it.transactionUid to it.personUid }.let { it.size != it.toSet().size }) {
                return "A transaction assigns the same member more than once"
            }
            sharesByTransaction.forEach { (transactionUid, shares) ->
                val transaction = transactionsByUid.getValue(transactionUid)
                if (transaction.type == TransactionType.TRANSFER.name ||
                    shares.any { it.isPrivate != transaction.isPrivate } ||
                    shares.sumOf { it.shareAmount } != transaction.amount
                ) {
                    return "Transaction member shares do not match their transaction"
                }
            }

        }
        if (f.formatVersion >= 7) {
            val accountsByUid = f.accounts.associateBy { it.uid }
            val investmentValueIds = HashSet<Long>()
            val investmentValueUids = HashSet<String>()
            for (value in f.investmentValues) {
                val account = accountsByUid[value.accountUid]
                    ?: return "An investment value refers to a missing account"
                if (value.id <= 0 || !investmentValueIds.add(value.id) ||
                    value.uid.isBlank() || !investmentValueUids.add(value.uid)
                ) {
                    return "Investment values have missing or duplicate identities"
                }
                if (account.type != AccountType.INVESTMENT.name ||
                    value.valueMinor < 0 || value.valueMinor > Money.MAX_AMOUNT ||
                    value.recordedAt < 0 || value.isPrivate != account.isPrivate
                ) {
                    return "An investment value is invalid"
                }
            }
        }
        if (f.formatVersion >= 10) checkRuleMembers(f)?.let { return it }
        return null
    }

    private fun checkCards(f: BackupFile): String? {
        val accountsByUid = f.accounts.associateBy { it.uid }
        for (a in f.accounts) {
            val hasCardFields = a.creditLimit != null || a.balanceDate != null || a.statementDay != null ||
                a.paymentDueDays != null || a.defaultPaymentAccountUid != null
            if (!hasCardFields) continue
            if (a.type != AccountType.CREDIT_CARD.name) return "Account '${a.name}' has card details but is not a credit card"
            if (a.creditLimit != null && a.creditLimit !in 1..Money.MAX_AMOUNT) return "Card '${a.name}' has an invalid credit limit"
            if (a.balanceDate != null) {
                try {
                    LocalDate.parse(a.balanceDate)
                } catch (e: DateTimeParseException) {
                    return "Card '${a.name}' has an invalid balance date"
                }
            }
            if ((a.statementDay == null) != (a.paymentDueDays == null)) {
                return "Card '${a.name}' must have both a statement day and payment due days, or neither"
            }
            if (a.statementDay != null && a.statementDay !in 1..31) return "Card '${a.name}' has an invalid statement day"
            if (a.paymentDueDays != null && a.paymentDueDays !in 0..60) return "Card '${a.name}' has invalid payment due days"
            val paymentUid = a.defaultPaymentAccountUid ?: continue
            val payment = accountsByUid[paymentUid] ?: return "Card '${a.name}' has a default payment account that does not exist"
            if (payment.archived || payment.type == AccountType.INVESTMENT.name || payment.type == AccountType.CREDIT_CARD.name ||
                payment.isPrivate != a.isPrivate
            ) {
                return "Card '${a.name}' has a default payment account that cannot be used"
            }
        }
        return null
    }

    /** v10 repeating rules: header, versions (G1, V1, V2, V7, D3.10), cycles and pauses. [ruleIds] is filled for the caller. */
    private fun checkRules(
        f: BackupFile,
        accountIds: Set<Long>,
        accountTypesById: Map<Long, String>,
        privateAccountIds: Set<Long>,
        categoryKinds: Map<Long, CategoryKind>,
        ruleIds: MutableSet<Long>,
    ): String? {
        val versionIds = HashSet<Long>()
        val versionUids = HashSet<String>()
        val cycleIds = HashSet<Long>()
        val cycleUids = HashSet<String>()
        val pauseIds = HashSet<Long>()
        val pauseUids = HashSet<String>()
        for (r in f.recurringRules) {
            val label = "Repeating transaction ${r.id}"
            if (r.id <= 0 || !ruleIds.add(r.id)) return "Duplicate or invalid repeating transaction id ${r.id}"
            if (ExecutionMode.entries.none { it.name == r.executionMode }) return "$label has an unknown mode"
            if (r.trackedFromCycle < 0) return "$label has an invalid start position"
            if ((r.deletedAt == null) != (r.endCycle == null)) return "$label has an incomplete delete record"
            if (r.endCycle != null && r.endCycle < r.trackedFromCycle) return "$label ends before it starts"
            if (r.versions.isEmpty()) return "$label has no versions"

            val facts = ArrayList<VersionFacts>()
            var previous: BackupRuleVersion? = null
            var previousStart: LocalDateTime? = null
            for (v in r.versions) {
                if (v.id <= 0 || !versionIds.add(v.id) || v.uid.isBlank() || !versionUids.add(v.uid)) {
                    return "$label has a version with a missing or duplicate identity"
                }
                val before = previous
                if (before == null) {
                    if (v.effectiveFromCycle != 0) return "$label does not start with its first version"
                } else if (v.effectiveFromCycle <= before.effectiveFromCycle) {
                    return "$label has versions that are not in order"
                }
                val type = TransactionType.entries.firstOrNull { it.name == v.type } ?: return "$label has an unknown type"
                val amountMode = AmountMode.entries.firstOrNull { it.name == v.amountMode } ?: return "$label has an unknown amount mode"
                when (amountMode) {
                    AmountMode.FIXED -> if (v.amount == null || v.amount <= 0 || v.amount > Money.MAX_AMOUNT) {
                        return "$label has an invalid amount"
                    }
                    AmountMode.VARIABLE -> {
                        if (v.amount != null && (v.amount <= 0 || v.amount > Money.MAX_AMOUNT)) return "$label has an invalid estimate"
                        if (v.isRefund) return "$label is a refund and cannot change amounts"
                    }
                }
                val frequency = Frequency.entries.firstOrNull { it.name == v.frequency } ?: return "$label has an unknown frequency"
                if (v.interval !in 1..366) return "$label has an invalid schedule"
                val startAt = try {
                    LocalDateTime.parse(v.startAt)
                } catch (e: DateTimeParseException) {
                    return "$label has an invalid start date"
                }
                if (v.billOffsetDays != null) {
                    if (type == TransactionType.INCOME) return "$label is income and cannot have a bill date"
                    if (v.billOffsetDays !in 0..CycleSchedule.maxBillOffsetDays(frequency, v.interval)) {
                        return "$label has a bill date that is not within one period"
                    }
                }
                // G1: anchor in 0..effectiveFrom; below effectiveFrom only while the schedule is the previous version's.
                if (v.anchorCycle < 0 || v.anchorCycle > v.effectiveFromCycle) return "$label has an invalid anchor cycle"
                if (v.anchorCycle < v.effectiveFromCycle) {
                    if (before == null || before.frequency != v.frequency || before.interval != v.interval ||
                        previousStart != startAt || before.anchorCycle != v.anchorCycle
                    ) {
                        return "$label has a changed schedule that keeps an earlier anchor cycle"
                    }
                }
                if (v.accountId !in accountIds) return "$label refers to a missing account"
                if (!r.isPrivate && (v.accountId in privateAccountIds || v.toAccountId in privateAccountIds)) {
                    return "Shared repeating transaction ${r.id} uses a private account"
                }
                when (type) {
                    TransactionType.TRANSFER -> {
                        val to = v.toAccountId ?: return "Repeating transfer ${r.id} has no destination account"
                        if (to !in accountIds || to == v.accountId) return "Repeating transfer ${r.id} has an invalid destination account"
                        if (v.categoryId != null || v.isRefund) return "Repeating transfer ${r.id} must not have a category or refund flag"
                    }
                    TransactionType.INCOME, TransactionType.EXPENSE -> {
                        if (v.toAccountId != null) return "$label must not have a destination account"
                        if (accountTypesById[v.accountId] == AccountType.INVESTMENT.name) {
                            return "Repeating income or expense ${r.id} cannot use an investment account"
                        }
                        val kind = v.categoryId?.let { categoryKinds[it] } ?: return "$label refers to a missing category"
                        val expected = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                        if (kind != expected) return "$label has a category of the wrong kind"
                    }
                }
                facts += VersionFacts(
                    effectiveFrom = v.effectiveFromCycle, anchorCycle = v.anchorCycle, startAt = startAt,
                    frequency = frequency, interval = v.interval, billOffsetDays = v.billOffsetDays, type = type,
                    amountMode = amountMode, amount = v.amount, accountId = v.accountId, toAccountId = v.toAccountId,
                    categoryId = v.categoryId, isRefund = v.isRefund,
                )
                previous = v
                previousStart = startAt
            }

            // V7: the first due date of a version is after the last due date of the version before it.
            val schedule = RuleFacts(ruleId = r.id, versions = facts)
            for (k in 1 until facts.size) {
                val boundary = facts[k].effectiveFrom
                try {
                    if (!CycleSchedule.dueAt(schedule, boundary).isAfter(CycleSchedule.dueAt(schedule, boundary - 1))) {
                        return "$label has versions whose due dates overlap"
                    }
                } catch (e: RuntimeException) {
                    return "$label has an invalid schedule"
                }
            }

            val cycleNumbers = HashSet<Int>()
            for (c in r.cycles) {
                if (c.id <= 0 || !cycleIds.add(c.id) || c.uid.isBlank() || !cycleUids.add(c.uid)) {
                    return "$label has a cycle record with a missing or duplicate identity"
                }
                if (!cycleNumbers.add(c.cycle)) return "$label has two records for the same cycle"
                if (c.cycle < r.trackedFromCycle || (r.endCycle != null && c.cycle >= r.endCycle)) {
                    return "$label has a cycle record outside its cycles"
                }
                val state = CycleState.entries.firstOrNull { it.name == c.state } ?: return "$label has an unknown cycle state"
                if (state == CycleState.KEPT && r.endCycle == null) return "$label keeps a cycle but was not deleted"
            }

            val pauses = r.pauses.sortedBy { it.fromCycle }
            for ((i, p) in pauses.withIndex()) {
                if (p.id <= 0 || !pauseIds.add(p.id) || p.uid.isBlank() || !pauseUids.add(p.uid)) {
                    return "$label has a pause with a missing or duplicate identity"
                }
                if (p.fromCycle < 0) return "$label has an invalid pause"
                if (p.toCycle != null && p.toCycle <= p.fromCycle) return "$label has a pause that ends before it starts"
                if (p.toCycle == null) {
                    if (i != pauses.lastIndex) return "$label has an open pause that is not the last"
                    if (r.endCycle != null) return "$label is deleted but still paused"
                } else if (i < pauses.lastIndex && p.toCycle > pauses[i + 1].fromCycle) {
                    return "$label has pauses that overlap"
                }
            }
        }
        return null
    }

    /** v10: the cycle of a transaction: rule exists, same space, RECORDED (V3, V4), unique. */
    private fun checkTransactionCycle(
        f: BackupFile,
        t: BackupTransaction,
        cycle: Int,
        ruleById: Map<Long, BackupRecurringRule>,
        seenCycles: MutableSet<Pair<Long, Int>>,
    ): String? {
        if (f.formatVersion < 10) return "Transaction ${t.id} has a repeating cycle but this backup format has none"
        val ruleId = t.recurringId ?: return "Transaction ${t.id} has a repeating cycle but no repeating transaction"
        if (cycle < 0) return "Transaction ${t.id} has an invalid repeating cycle"
        val rule = ruleById[ruleId] ?: return "Transaction ${t.id} refers to a missing repeating transaction"
        if (!seenCycles.add(ruleId to cycle)) return "Two transactions belong to the same repeating cycle"
        if (rule.isPrivate != t.isPrivate) return "Transaction ${t.id} is in another space than its repeating transaction"
        if (cycle < rule.trackedFromCycle || (rule.endCycle != null && cycle >= rule.endCycle)) {
            return "Transaction ${t.id} belongs to a cycle its repeating transaction does not have"
        }
        val state = rule.cycles.firstOrNull { it.cycle == cycle }?.state
        if (state != CycleState.RECORDED.name) return "Transaction ${t.id} belongs to a cycle that is not recorded"
        return null
    }

    /** v10: people of repeating expenses. */
    private fun checkRuleMembers(f: BackupFile): String? {
        val rulesByUid = f.recurringRules.associateBy { it.uid }
        val personUids = f.familyPeople.map { it.uid }.toSet()
        val ids = HashSet<Long>()
        val uids = HashSet<String>()
        val links = HashSet<Pair<String, String>>()
        for (m in f.recurringRuleMembers) {
            if (m.id <= 0 || !ids.add(m.id) || m.uid.isBlank() || !uids.add(m.uid)) {
                return "Repeating transaction people have missing or duplicate identities"
            }
            val rule = rulesByUid[m.ruleUid] ?: return "A repeating transaction person refers to a missing repeating transaction"
            if (m.personUid !in personUids) return "A repeating transaction person refers to a missing member"
            if (m.isPrivate != rule.isPrivate) return "A repeating transaction person is in another space than its repeating transaction"
            if (!links.add(m.ruleUid to m.personUid)) return "A repeating transaction lists the same person twice"
        }
        return null
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun isJsonObject(text: String): Boolean = try {
        json.parseToJsonElement(text) is JsonObject
    } catch (e: SerializationException) {
        false
    } catch (e: IllegalArgumentException) {
        false
    }

    /**
     * v9 expense lines: only on an expense that is not a refund or repeating entry, never together with
     * a group of its own; each line above 0 in an expense group, all adding up to the amount; ids and
     * uids unique across the file.
     */
    private fun checkLines(
        t: BackupTransaction,
        type: TransactionType,
        categoryKinds: Map<Long, CategoryKind>,
        lineIds: MutableSet<Long>,
        lineUids: MutableSet<String>,
    ): String? {
        if (type != TransactionType.EXPENSE || t.isRefund || t.recurringId != null) {
            return "Transaction ${t.id} has items but is not an expense that can have them"
        }
        if (t.categoryId != null) return "Expense ${t.id} has both a group and items"
        // The same rules as saving (bill expenses, count, amounts, sum, item length, quantity and unit).
        ExpenseLineRules.problem(
            isExpense = true, isRefund = false, isRepeating = false, hasOwnGroup = false,
            fromBill = t.billId != null,
            amount = t.amount,
            lines = t.lines.map { ExpenseLineRules.Line(it.item, it.amount, it.quantityMilli, it.unit) },
        )?.let { return "Expense ${t.id}: $it" }
        for (line in t.lines) {
            if (line.id <= 0 || line.id > BackupLimits.MAX_ID || !lineIds.add(line.id)) {
                return "Duplicate or invalid item id ${line.id}"
            }
            if (line.uid.isBlank() || !lineUids.add(line.uid)) return "Items have missing or duplicate identities"
            if (categoryKinds[line.categoryId] != CategoryKind.EXPENSE) {
                return "Expense ${t.id} has an item with a missing or non-expense group"
            }
        }
        return null
    }

    /** Row counts, id ranges and text lengths, checked before anything else. */
    private fun checkLimits(f: BackupFile): String? {
        val lists = listOf(
            f.accounts, f.categories, f.transactions, f.budgets, f.bills, f.billItems, f.itemRules, f.recurringRules,
            f.inventoryItems, f.purchaseRequests, f.proposals, f.entityVersions, f.monthLocks, f.members,
            f.familyPeople, f.familyTags, f.familyTagMembers, f.transactionMembers, f.investmentValues,
            f.recurringRuleMembers,
        )
        if (lists.any { it.size > BackupLimits.MAX_ROWS }) return "The backup has too many rows"
        if (f.transactions.sumOf { it.lines.size.toLong() } > BackupLimits.MAX_ROWS) return "The backup has too many rows"
        // Nested rows count like top-level rows (versions, cycles, pauses).
        if (f.recurringRules.sumOf { (it.versions.size + it.cycles.size + it.pauses.size).toLong() } > BackupLimits.MAX_ROWS) {
            return "The backup has too many rows"
        }

        val ids = sequenceOf(
            f.accounts.map { it.id }, f.categories.map { it.id }, f.transactions.map { it.id },
            f.budgets.map { it.id }, f.bills.map { it.id }, f.billItems.map { it.id },
            f.recurringRules.map { it.id }, f.inventoryItems.map { it.id }, f.purchaseRequests.map { it.id },
            f.proposals.map { it.id }, f.entityVersions.map { it.id }, f.familyPeople.map { it.id },
            f.familyTags.map { it.id }, f.familyTagMembers.map { it.id }, f.transactionMembers.map { it.id },
            f.investmentValues.map { it.id }, f.recurringRuleMembers.map { it.id },
            f.recurringRules.flatMap { r -> r.versions.map { it.id } },
            f.recurringRules.flatMap { r -> r.cycles.map { it.id } },
            f.recurringRules.flatMap { r -> r.pauses.map { it.id } },
        ).flatten()
        if (ids.any { it > BackupLimits.MAX_ID }) return "The backup has an invalid row id"

        fun tooLong(value: String?, max: Int) = value != null && value.length > max
        val name = BackupLimits.MAX_NAME
        val short = BackupLimits.MAX_SHORT_TEXT
        val note = BackupLimits.MAX_NOTE
        val payee = BackupLimits.MAX_PAYEE
        if (f.accounts.any { tooLong(it.name, name) || tooLong(it.uid, short) }) return "An account has a name that is too long"
        if (f.categories.any { tooLong(it.name, name) || tooLong(it.iconKey, short) || tooLong(it.uid, short) }) {
            return "A category has a name that is too long"
        }
        if (f.transactions.any { tooLong(it.note, note) || tooLong(it.payee, payee) || tooLong(it.uid, short) }) {
            return "A transaction has a note or payee that is too long"
        }
        if (f.recurringRules.any {
                tooLong(it.note, note) || tooLong(it.payee, payee) || tooLong(it.uid, short) ||
                    it.versions.any { v -> tooLong(v.note, note) || tooLong(v.payee, payee) || tooLong(v.uid, short) } ||
                    it.cycles.any { c -> tooLong(c.uid, short) } || it.pauses.any { p -> tooLong(p.uid, short) }
            }
        ) {
            return "A repeating transaction has a note or payee that is too long"
        }
        if (f.accounts.any { tooLong(it.defaultPaymentAccountUid, short) }) return "An account has an invalid identity"
        if (f.recurringRuleMembers.any { tooLong(it.uid, short) || tooLong(it.ruleUid, short) || tooLong(it.personUid, short) }) {
            return "The backup has an invalid identity"
        }
        if (f.bills.any {
                tooLong(it.merchant, payee) || tooLong(it.ocrText, BackupLimits.MAX_OCR_TEXT) ||
                    tooLong(it.imageFile, short) || tooLong(it.uid, short) || tooLong(it.receiptNumber, short)
            }
        ) {
            return "A bill has text that is too long"
        }
        if (f.billItems.any { tooLong(it.description, short) || tooLong(it.uid, short) || tooLong(it.unit, short) }) {
            return "A bill line has text that is too long"
        }
        if (f.transactions.any { t -> t.lines.any { tooLong(it.item, short) || tooLong(it.unit, short) || tooLong(it.uid, short) } }) {
            return "An item has text that is too long"
        }
        if (f.itemRules.any { tooLong(it.key, short) || tooLong(it.uid, short) }) return "A learned rule has text that is too long"
        if (f.budgets.any { tooLong(it.uid, short) }) return "A budget has an invalid identity"
        if (f.inventoryItems.any { tooLong(it.name, name) || tooLong(it.note, note) }) return "A stock item has text that is too long"
        if (f.purchaseRequests.any { tooLong(it.note, note) || tooLong(it.requestedBy, short) || tooLong(it.decisionNote, note) }) {
            return "A purchase request has text that is too long"
        }
        if (f.proposals.any {
                tooLong(it.uuid, short) || tooLong(it.authorId, short) || tooLong(it.authorName, name) ||
                    tooLong(it.payload, BackupLimits.MAX_SNAPSHOT) || tooLong(it.summary, note) || tooLong(it.reason, note)
            }
        ) {
            return "A request has text that is too long"
        }
        if (f.entityVersions.any {
                tooLong(it.entityUid, short) || tooLong(it.snapshot, BackupLimits.MAX_SNAPSHOT) ||
                    tooLong(it.authorId, short) || tooLong(it.authorName, name) || tooLong(it.decidedBy, short) ||
                    tooLong(it.decisionNote, note) || tooLong(it.bulkId, short) || tooLong(it.eventUid, short)
            }
        ) {
            return "A history entry has text that is too long"
        }
        if (f.monthLocks.any { tooLong(it.closedBy, short) }) return "A month lock has text that is too long"
        if (f.members.any {
                tooLong(it.memberId, short) || tooLong(it.email, short) || tooLong(it.name, name) || tooLong(it.appVersionName, short)
            }
        ) {
            return "A family member has text that is too long"
        }
        if (f.familyPeople.any { tooLong(it.uid, short) } || f.familyTags.any { tooLong(it.uid, short) } ||
            f.familyTagMembers.any { tooLong(it.uid, short) || tooLong(it.tagUid, short) || tooLong(it.personUid, short) } ||
            f.transactionMembers.any { tooLong(it.uid, short) || tooLong(it.transactionUid, short) || tooLong(it.personUid, short) } ||
            f.investmentValues.any { tooLong(it.uid, short) || tooLong(it.accountUid, short) }
        ) {
            return "The backup has an invalid identity"
        }
        return null
    }
}

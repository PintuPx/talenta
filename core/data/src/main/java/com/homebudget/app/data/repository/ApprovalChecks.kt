package com.homebudget.app.data.repository

import com.homebudget.app.data.db.AccountSnapshot
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillItemSnapshot
import com.homebudget.app.data.db.BillSnapshot
import com.homebudget.app.data.db.BudgetSnapshot
import com.homebudget.app.data.db.CategorySnapshot
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.FamilyPersonSnapshot
import com.homebudget.app.data.db.FamilyTagMemberSnapshot
import com.homebudget.app.data.db.FamilyTagSnapshot
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InvestmentValueSnapshot
import com.homebudget.app.data.db.ItemRuleSnapshot
import com.homebudget.app.data.db.MemberSnapshot
import com.homebudget.app.data.db.MonthLockSnapshot
import com.homebudget.app.data.db.PaymentMethodSnapshot
import com.homebudget.app.data.db.PurposeSnapshot
import com.homebudget.app.data.db.RecurringCycleSnapshot
import com.homebudget.app.data.db.RecurringPauseSnapshot
import com.homebudget.app.data.db.RecurringRuleMemberSnapshot
import com.homebudget.app.data.db.RecurringRuleSnapshot
import com.homebudget.app.data.db.RecurringRuleVersionSnapshot
import com.homebudget.app.data.db.RewardProgramSnapshot
import com.homebudget.app.data.db.TransactionMemberSnapshot
import com.homebudget.app.data.db.TransactionSnapshot
import com.homebudget.app.data.db.VoucherSnapshot
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.db.toStoredMonth
import com.homebudget.app.data.db.toStoredLocalDate
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.domain.payment.StoredPair
import com.homebudget.app.domain.purpose.PurposeRules
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.domain.rewards.RewardRules
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth

/** The checks of saving, for a change that is approved later. Each throws [IntegrityException] and writes nothing. */
internal class ApprovalChecks(
    private val db: AppDatabase,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Refuses a change dated in a closed month: the stored row's month and, unless null, the new snapshot's month. */
    suspend fun requireOpenMonths(entityType: String, entityUid: String, snapshotJson: String?) {
        requireOpenMonths(entityType, entityUid, snapshotJson?.let { decode(entityType, it) })
    }

    private suspend fun requireOpenMonths(entityType: String, entityUid: String, snapshot: Any?) {
        val months: List<Int> = when (entityType) {
            "transaction" -> listOfNotNull(
                db.transactionDao().getAll().firstOrNull { it.uid == entityUid }?.occurredAt,
                (snapshot as? TransactionSnapshot)?.occurredAt,
            ).map(::monthOf)
            "transaction_member" -> {
                val expenses = listOfNotNull(
                    db.familyAllocationDao().getTransactionMember(entityUid)?.transactionUid,
                    (snapshot as? TransactionMemberSnapshot)?.transactionUid,
                )
                db.transactionDao().getAll().filter { it.uid in expenses }.map { monthOf(it.occurredAt) }
            }
            "bill" -> listOfNotNull(
                db.billDao().getAll().firstOrNull { it.uid == entityUid }?.billDate,
                (snapshot as? BillSnapshot)?.billDate,
            ).map(::monthOf)
            "bill_item" -> {
                val storedBillId = db.billDao().getAllItems().firstOrNull { it.uid == entityUid }?.billId
                val newBillUid = (snapshot as? BillItemSnapshot)?.billUid
                db.billDao().getAll().filter { it.id == storedBillId || it.uid == newBillUid }.map { monthOf(it.billDate) }
            }
            "budget" -> listOfNotNull(
                db.budgetDao().getAll().firstOrNull { it.uid == entityUid }?.month,
                (snapshot as? BudgetSnapshot)?.month,
            )
            else -> emptyList()
        }
        if (months.distinct().any { db.monthLockDao().getByMonth(it) != null }) {
            WriteResult.BLOCKED_MONTH_CLOSED.requireAccepted()
        }
    }

    /** [requests]: all pending rows of one move. Unchanged since requested, and complete. */
    suspend fun requireWholeMove(requests: List<EntityVersionEntity>) {
        fun uidsOf(type: String) = requests.filter { it.entityType == type }.mapTo(HashSet()) { it.entityUid }
        val billUids = uidsOf("bill")
        val expenseUids = uidsOf("transaction")
        val shareUids = uidsOf("transaction_member")
        val bills = db.billDao().getAll()
        val transactions = db.transactionDao().getAll()
        for (request in requests) {
            // A move to shared leaves the private space, a move to private leaves the shared one.
            val leaving = request.kind == "MAKE_SHARED"
            val latest = db.entityVersionDao()
                .latestApprovedForSpace(request.entityType, request.entityUid, leaving)?.version ?: 0
            if (request.baseVersion != latest) changed()
            when (request.entityType) {
                "bill" -> {
                    val bill = bills.firstOrNull { it.uid == request.entityUid } ?: continue
                    if (transactions.any { it.billId == bill.id && it.isPrivate == leaving && it.uid !in expenseUids }) {
                        changed()
                    }
                    // A line can change with no change to the bill or its expenses, for example its quantity.
                    val lineChanged = db.billDao().getItems(bill.id).any { line ->
                        val version = db.entityVersionDao().latestApprovedForSpace("bill_item", line.uid, leaving)
                        version != null && version.id > request.id
                    }
                    if (lineChanged) changed()
                }
                "transaction" -> {
                    val expense = transactions.firstOrNull { it.uid == request.entityUid } ?: continue
                    val bill = bills.firstOrNull { it.id == expense.billId }
                    if (bill != null && bill.isPrivate == leaving && bill.uid !in billUids) changed()
                    val shares = db.familyAllocationDao().getTransactionMembers(expense.uid)
                    if (shares.any { it.isPrivate == leaving && it.uid !in shareUids }) changed()
                }
                "transaction_member" -> {
                    val share = db.familyAllocationDao().getTransactionMember(request.entityUid) ?: continue
                    if (share.transactionUid !in expenseUids) changed()
                }
            }
        }
    }

    /**
     * Run before every approved write: months, then (unless [deleted]) links, then (unless [isMove]) the save rules.
     * An account's use by others is checked for a delete too.
     */
    suspend fun beforeWrite(entityType: String, entityUid: String, snapshotJson: String, deleted: Boolean, isMove: Boolean) {
        val snapshot = decode(entityType, snapshotJson)
        requireOpenMonths(entityType, entityUid, snapshot)
        if (!deleted) {
            requireLinks(entityUid, snapshot)
            if (!isMove) requireSaveRules(entityUid, snapshot)
        }
        if (!isMove && snapshot is AccountSnapshot) requireAccountUse(entityUid, snapshot, deleted)
        if (deleted) requireUnused(entityType, entityUid)
    }

    /**
     * The snapshot as its type, or null for a type with nothing to read (including a repeating rule written in the
     * old format). A value that can't be read is refused here.
     */
    private fun decode(entityType: String, snapshotJson: String): Any? = try {
        when (entityType) {
            "account" -> read<AccountSnapshot>(snapshotJson).also { AccountType.valueOf(it.type) }
            "category" -> read<CategorySnapshot>(snapshotJson).also { CategoryKind.valueOf(it.kind) }
            "transaction" -> read<TransactionSnapshot>(snapshotJson).also { TransactionType.valueOf(it.type) }
            "transaction_member" -> read<TransactionMemberSnapshot>(snapshotJson)
            "bill" -> read<BillSnapshot>(snapshotJson).also { BillStatus.valueOf(it.status) }
            "bill_item" -> read<BillItemSnapshot>(snapshotJson)
            "budget" -> read<BudgetSnapshot>(snapshotJson)
            "investment_value" -> read<InvestmentValueSnapshot>(snapshotJson)
            "payment_method" -> read<PaymentMethodSnapshot>(snapshotJson).also { PaymentMethodType.valueOf(it.type) }
            "purpose" -> read<PurposeSnapshot>(snapshotJson)
            "voucher" -> read<VoucherSnapshot>(snapshotJson).also { VoucherState.valueOf(it.state) }
            "reward_program" -> read<RewardProgramSnapshot>(snapshotJson)
            "item_rule" -> read<ItemRuleSnapshot>(snapshotJson)
            "month_lock" -> read<MonthLockSnapshot>(snapshotJson)
            "member" -> read<MemberSnapshot>(snapshotJson)
            "family_person" -> read<FamilyPersonSnapshot>(snapshotJson)
            "family_tag" -> read<FamilyTagSnapshot>(snapshotJson)
            "family_tag_member" -> read<FamilyTagMemberSnapshot>(snapshotJson)
            RepeatingHistoryTypes.RULE ->
                if ((Json.parseToJsonElement(snapshotJson) as? JsonObject)?.containsKey("executionMode") == true) {
                    read<RecurringRuleSnapshot>(snapshotJson).also { ExecutionMode.valueOf(it.executionMode) }
                } else {
                    null
                }
            RepeatingHistoryTypes.VERSION -> read<RecurringRuleVersionSnapshot>(snapshotJson).also {
                TransactionType.valueOf(it.type)
                AmountMode.valueOf(it.amountMode)
                Frequency.valueOf(it.frequency)
            }
            RepeatingHistoryTypes.CYCLE -> read<RecurringCycleSnapshot>(snapshotJson).also { CycleState.valueOf(it.state) }
            RepeatingHistoryTypes.PAUSE -> read<RecurringPauseSnapshot>(snapshotJson)
            RepeatingHistoryTypes.MEMBER -> read<RecurringRuleMemberSnapshot>(snapshotJson)
            else -> null
        }
    } catch (e: IllegalArgumentException) {
        // Covers SerializationException and an unknown enum name.
        throw IntegrityException(INVALID_VALUE)
    }

    private inline fun <reified T> read(snapshotJson: String): T = json.decodeFromString<T>(snapshotJson)

    /** A shared entry uses only shared accounts, bills and repeating rules. */
    private suspend fun requireLinks(entityUid: String, snapshot: Any?) {
        when (snapshot) {
            is AccountSnapshot -> if (snapshot.isPrivate) requireNotUsedByShared(entityUid)
            is TransactionSnapshot -> {
                val labelled = snapshot.paymentMethodUid != null || snapshot.purposeUid != null
                if (labelled && snapshot.type != TransactionType.EXPENSE.name) {
                    throw IntegrityException(ONLY_AN_EXPENSE)
                }
                requireLabels(snapshot.paymentMethodUid, snapshot.purposeUid, shared = !snapshot.isPrivate)
                if (snapshot.isPrivate) return
                requireSharedStockItems(snapshot.lines.mapNotNull { it.stockItemUid })
                requireSharedAccount(snapshot.accountUid, "Account not found")
                snapshot.toAccountUid?.let { requireSharedAccount(it, "Destination account not found") }
                snapshot.billUid?.let { uid ->
                    val bill = db.billDao().getAll().firstOrNull { it.uid == uid }
                        ?: throw IntegrityException("Bill not found")
                    if (bill.isPrivate) throw IntegrityException(BILL_NOT_SHARED)
                }
                snapshot.recurringUid?.let { uid ->
                    val rule = db.recurringDao().getByUid(uid)
                        ?: throw IntegrityException("Repeating transaction not found")
                    if (rule.isPrivate) throw IntegrityException(RULE_NOT_SHARED)
                }
            }
            is BillSnapshot -> {
                requireLabels(snapshot.paymentMethodUid, snapshot.purposeUid, shared = !snapshot.isPrivate)
                if (snapshot.isPrivate) return
                snapshot.accountUid?.let { requireSharedAccount(it, "Account not found") }
                requireSharedStoredLines(entityUid)
            }
            is PaymentMethodSnapshot -> if (!snapshot.isPrivate) {
                snapshot.accountUids.forEach { requireSharedAccount(it, "Account not found") }
            }
            is BillItemSnapshot -> {
                val uid = snapshot.stockItemUid ?: return
                val bill = db.billDao().getAll().firstOrNull { it.uid == snapshot.billUid }
                if (bill?.isPrivate == false) requireSharedStockItems(listOf(uid))
            }
            is InvestmentValueSnapshot ->
                if (!snapshot.isPrivate) requireSharedAccount(snapshot.accountUid, "Investment account not found.")
            is TransactionMemberSnapshot -> {
                if (snapshot.isPrivate) return
                val expense = db.transactionDao().getAll().firstOrNull { it.uid == snapshot.transactionUid }
                    ?: throw IntegrityException("Approve the new expense first.")
                if (expense.isPrivate) changed()
            }
        }
    }

    /** The payment method and purpose of an entry exist, and are shared when the entry is. */
    private suspend fun requireLabels(methodUid: String?, purposeUid: String?, shared: Boolean) {
        if (methodUid != null) {
            val method = db.paymentMethodDao().getAll().firstOrNull { it.uid == methodUid }
                ?: throw IntegrityException(METHOD_MISSING)
            if (shared && method.isPrivate) throw IntegrityException(METHOD_NOT_SHARED)
        }
        if (purposeUid != null) {
            val purpose = db.purposeDao().getAll().firstOrNull { it.uid == purposeUid }
                ?: throw IntegrityException(PURPOSE_MISSING)
            if (shared && purpose.isPrivate) throw IntegrityException(PURPOSE_NOT_SHARED)
        }
    }

    /** For a shared entry. An item that no longer exists is not refused: it becomes no link when written. */
    private suspend fun requireSharedStockItems(uids: List<String>) {
        if (uids.isEmpty()) return
        if (db.stockDao().getAllItems().any { it.isPrivate && it.uid in uids }) {
            throw IntegrityException(STOCK_ITEM_NOT_SHARED)
        }
    }

    /** A bill's lines go with it, so a bill that becomes shared takes their stock links along. */
    private suspend fun requireSharedStoredLines(billUid: String) {
        val bill = db.billDao().getAll().firstOrNull { it.uid == billUid } ?: return
        val linked = db.billDao().getItems(bill.id).mapNotNull { it.stockItemId }
        if (linked.any { db.stockDao().getItemById(it)?.isPrivate == true }) {
            throw IntegrityException(STOCK_ITEM_NOT_SHARED)
        }
    }

    private suspend fun requireSharedAccount(uid: String, missing: String) {
        val account = db.accountDao().getAll().firstOrNull { it.uid == uid } ?: throw IntegrityException(missing)
        if (account.isPrivate) throw IntegrityException(ACCOUNT_NOT_SHARED)
    }

    /** A shared account can become private only when nothing shared still uses it. */
    private suspend fun requireNotUsedByShared(accountUid: String) {
        val accounts = db.accountDao().getAll()
        val account = accounts.firstOrNull { it.uid == accountUid }?.takeIf { !it.isPrivate } ?: return
        val used = db.transactionDao().countForAccountInSpace(account.id, false) > 0 ||
            db.billDao().countForAccountInSpace(account.id, false) > 0 ||
            db.recurringDao().countForAccountInSpace(account.id, false) > 0 ||
            accounts.any {
                !it.isPrivate && it.id != account.id && it.type == AccountType.CREDIT_CARD &&
                    it.defaultPaymentAccountUid == account.uid
            }
        if (used) throw IntegrityException(ACCOUNT_IN_USE)
    }

    /** The limits and texts of an ordinary add or edit. */
    private suspend fun requireSaveRules(entityUid: String, snapshot: Any?) {
        when (snapshot) {
            is TransactionSnapshot -> requireTransaction(entityUid, snapshot)
            is AccountSnapshot -> requireAccount(snapshot)
            is BillSnapshot -> {
                val total = snapshot.total
                if (total != null && total !in 0..Money.MAX_AMOUNT) {
                    throw IntegrityException("The bill total is out of range.")
                }
                requireBillMethodAndPurpose(entityUid, snapshot)
            }
            is BillItemSnapshot -> requireBillLine(snapshot)
            is TransactionMemberSnapshot -> {
                if (snapshot.shareAmount !in 0..Money.MAX_AMOUNT) {
                    throw IntegrityException("Transaction members are invalid.")
                }
                if (db.familyAllocationDao().getPerson(snapshot.personUid) == null) {
                    throw IntegrityException("This person is no longer available.")
                }
            }
            is InvestmentValueSnapshot -> {
                if (snapshot.valueMinor !in 0..Money.MAX_AMOUNT) {
                    throw IntegrityException("Enter a valid investment value.")
                }
                val account = db.accountDao().getAll().firstOrNull { it.uid == snapshot.accountUid }
                if (account?.type != AccountType.INVESTMENT) throw IntegrityException("Choose an investment account.")
            }
            is RecurringRuleVersionSnapshot -> requireRuleVersion(entityUid, snapshot)
            is PaymentMethodSnapshot -> requirePaymentMethod(entityUid, snapshot)
            is PurposeSnapshot -> requirePurpose(entityUid, snapshot)
            is VoucherSnapshot -> requireVoucher(entityUid, snapshot)
            is RewardProgramSnapshot -> requireRewardProgram(entityUid, snapshot)
        }
    }

    /** As the repository reads it: a voucher that isn't used has no used date (it is cleared when written). */
    private suspend fun requireVoucher(entityUid: String, snapshot: VoucherSnapshot) {
        val used = snapshot.state == VoucherState.USED.name
        val usedOn = date(snapshot.usedOn.takeIf { used })
        RewardRules.voucherProblem(
            snapshot.name.trim(), snapshot.merchant.trim(), snapshot.note, snapshot.valueMinor,
            date(snapshot.validFrom), date(snapshot.expiresOn), used, usedOn,
        )?.let { throw IntegrityException(it) }
        // A date the record already has (a restored one) doesn't stop another change, such as archiving.
        if (usedOn != null && usedOn.isAfter(LocalDate.now(clock)) &&
            db.voucherDao().getByUid(entityUid)?.usedOn != snapshot.usedOn
        ) {
            throw IntegrityException(USED_AFTER_TODAY)
        }
    }

    private suspend fun requireRewardProgram(entityUid: String, snapshot: RewardProgramSnapshot) {
        date(snapshot.expiresOn)
        val pointsAsOf = date(snapshot.pointsAsOf.takeIf { snapshot.points != null })
        RewardRules.programProblem(snapshot.name.trim(), snapshot.note, snapshot.points, pointsAsOf)
            ?.let { throw IntegrityException(it) }
        // As the used date of a voucher: an unchanged stored date is not judged again.
        if (pointsAsOf != null && pointsAsOf.isAfter(LocalDate.now(clock)) &&
            db.rewardProgramDao().getByUid(entityUid)?.pointsAsOf != snapshot.pointsAsOf
        ) {
            throw IntegrityException(POINTS_AFTER_TODAY)
        }
    }

    /** A stored day of a snapshot as a date; a number that is no date is refused. */
    private fun date(stored: Long?): LocalDate? = try {
        stored?.toStoredLocalDate()
    } catch (e: DateTimeException) {
        throw IntegrityException(INVALID_VALUE)
    }

    /** What else uses a shared account limits how it can change or be deleted. */
    private suspend fun requireAccountUse(entityUid: String, snapshot: AccountSnapshot, deleted: Boolean) {
        val accounts = db.accountDao().getAll()
        val stored = accounts.firstOrNull { it.uid == entityUid }?.takeIf { !it.isPrivate } ?: return
        if (deleted) {
            val used = db.transactionDao().countForAccount(stored.id) > 0 ||
                db.billDao().countForAccount(stored.id) > 0 ||
                db.recurringDao().countForAccount(stored.id) > 0 ||
                db.investmentValueDao().getAll().any { it.accountId == stored.id }
            if (used) throw IntegrityException(ACCOUNT_HAS_RECORDS)
        } else if (stored.type != AccountType.INVESTMENT && snapshot.type == AccountType.INVESTMENT.name) {
            // As saving: every income or expense version counts, those of deleted rules too.
            val versions = db.recurringDao().getVersionsForAccountInSpace(stored.id, false)
            if (versions.any { it.accountId == stored.id && it.type != TransactionType.TRANSFER }) {
                throw IntegrityException(ACCOUNT_USED_BY_REPEATING)
            }
        }
        val cannotPayACard = deleted || snapshot.archived || AccountType.valueOf(snapshot.type) !in PAYMENT_SOURCE_TYPES
        val paysACard = accounts.any {
            !it.isPrivate && it.id != stored.id && it.type == AccountType.CREDIT_CARD &&
                it.defaultPaymentAccountUid == stored.uid
        }
        if (cannotPayACard && paysACard) throw IntegrityException(ACCOUNT_PAYS_A_CARD)
    }

    private suspend fun requireAccount(snapshot: AccountSnapshot) {
        date(snapshot.expiresOn) // refuses a number that is no date
        val name = snapshot.name.trim()
        if (name.isEmpty()) throw IntegrityException("Account name is required")
        if (name.length > MAX_REPOSITORY_NAME) throw IntegrityException("Account name is too long")
        if (snapshot.openingBalance !in -Money.MAX_AMOUNT..Money.MAX_AMOUNT) {
            throw IntegrityException("Opening balance is too large")
        }
        if (snapshot.type == AccountType.INVESTMENT.name && snapshot.openingBalance < 0) {
            throw IntegrityException("Investment contributions cannot start below zero.")
        }
        if (snapshot.type != AccountType.CREDIT_CARD.name) return
        val uid = snapshot.defaultPaymentAccountUid ?: return
        // A missing or private account is reported where the card is written.
        val source = db.accountDao().getAll().firstOrNull { it.uid == uid && it.isPrivate == snapshot.isPrivate } ?: return
        if (source.archived || source.type !in PAYMENT_SOURCE_TYPES) {
            throw IntegrityException("Choose an active Cash, Savings, Current or Other account to pay this card from.")
        }
    }

    private suspend fun requireTransaction(entityUid: String, snapshot: TransactionSnapshot) {
        val stored = db.transactionDao().getAll().firstOrNull { it.uid == entityUid }
        val accounts = db.accountDao().getAll()
        // What the entry already uses stays allowed. A deleted entry that comes back is judged by its deleted version.
        val deletedVersion = if (stored != null) null else {
            db.entityVersionDao().latestApproved("transaction", entityUid)
                ?.takeIf { it.deleted }
                ?.let { json.decodeFromString<TransactionSnapshot>(it.snapshot) }
        }
        // A new entry can come from a repeating rule or a bill, which may already use what was archived or retired later.
        val fromSource = if (stored == null && deletedVersion == null) keptFromSource(snapshot) else KeptUids()
        val keptAccounts: Set<String> = if (stored != null) {
            accounts.filter { it.id == stored.accountId || it.id == stored.toAccountId }.mapTo(HashSet()) { it.uid }
        } else {
            setOfNotNull(deletedVersion?.accountUid, deletedVersion?.toAccountUid) + fromSource.accounts
        }
        val categories = db.categoryDao().getAll()
        val keptCategories: Set<String> = if (stored != null) {
            setOfNotNull(categories.firstOrNull { it.id == stored.categoryId }?.uid)
        } else {
            setOfNotNull(deletedVersion?.categoryUid) + fromSource.categories
        }
        val keptRefund = stored?.isRefund == true || deletedVersion?.isRefund == true
        val type = TransactionType.valueOf(snapshot.type)

        requireAmount(snapshot.amount)
        val source = accounts.firstOrNull { it.uid == snapshot.accountUid }
            ?: throw IntegrityException("Account not found")
        if (source.archived && source.uid !in keptAccounts) throw IntegrityException("This account is archived")
        if (type != TransactionType.TRANSFER && source.type == AccountType.INVESTMENT) {
            throw IntegrityException("Use a transfer to add or withdraw investment money.")
        }
        if (snapshot.billUid != null && type == TransactionType.EXPENSE && snapshot.isRefund && !keptRefund) {
            throw IntegrityException("An expense from a bill can't be a refund")
        }
        snapshot.recurringCycle?.let { cycle ->
            val rule = snapshot.recurringUid?.let { db.recurringDao().getByUid(it) }
            if (rule == null || cycle < 0) throw IntegrityException("A repeating cycle needs its repeating transaction")
            val taken = db.transactionDao().getForRecurringCycle(rule.id, cycle)
            if (taken != null && taken.uid != entityUid) throw IntegrityException("This item already has a transaction.")
        }
        if (snapshot.note.length > 500 || snapshot.payee.length > 100) {
            throw IntegrityException("Note or payee is too long")
        }
        val storedPair = if (stored != null) {
            StoredPair(stored.paymentMethodId, stored.accountId)
        } else {
            deletedVersion?.let { old ->
                StoredPair(methodId(old.paymentMethodUid), accounts.firstOrNull { it.uid == old.accountUid }?.id)
            }
        }
        val storedPurposeId = if (stored != null) stored.purposeId else purposeId(deletedVersion?.purposeUid)
        // An expense of an approved bill also takes what the bill has, as when the bill writes its expenses.
        val bill = snapshot.billUid?.let { uid ->
            db.billDao().getAll().firstOrNull { it.uid == uid && !it.isPrivate && it.status == BillStatus.POSTED }
        }
        requireMethodAndPurpose(
            snapshot.paymentMethodUid, snapshot.purposeUid, snapshot.accountUid,
            kept = listOfNotNull(storedPair, bill?.let { StoredPair(it.paymentMethodId, it.accountId) }),
            keptPurposeIds = setOfNotNull(storedPurposeId, bill?.purposeId),
        )
        if (type == TransactionType.TRANSFER) {
            val to = snapshot.toAccountUid ?: throw IntegrityException("Destination account is required")
            if (to == snapshot.accountUid) throw IntegrityException("Source and destination must be different")
            val destination = accounts.firstOrNull { it.uid == to }
                ?: throw IntegrityException("Destination account not found")
            if (destination.archived && to !in keptAccounts) throw IntegrityException("This account is archived")
            if (snapshot.categoryUid != null || snapshot.isRefund) {
                throw IntegrityException("Category does not match the transaction type")
            }
            return
        }
        if (snapshot.toAccountUid != null) throw IntegrityException("Only a transfer has a destination account.")
        if (type == TransactionType.INCOME && snapshot.isRefund) {
            throw IntegrityException("Category does not match the transaction type")
        }
        // Item lines carry their own groups and are checked where they are written.
        if (snapshot.lines.isNotEmpty()) return
        val uid = snapshot.categoryUid ?: throw IntegrityException("Category is required")
        requireCategory(uid, type, keptCategories)
    }

    private data class KeptUids(val accounts: Set<String> = emptySet(), val categories: Set<String> = emptySet())

    /**
     * What the stored rule version of the entry's cycle, or the stored bill of an expense, already uses. Read from
     * the stored rows only, never from the request.
     */
    private suspend fun keptFromSource(snapshot: TransactionSnapshot): KeptUids {
        val accountIds = HashSet<Long>()
        val categoryIds = HashSet<Long>()
        val cycle = snapshot.recurringCycle
        val rule = snapshot.recurringUid?.let { db.recurringDao().getByUid(it) }
        if (rule != null && cycle != null) {
            val versions = db.recurringDao().getVersions(rule.id)
            // The version of the cycle, as CycleSchedule.versionFor picks it.
            val version = versions.lastOrNull { it.effectiveFromCycle <= cycle } ?: versions.firstOrNull()
            if (version != null) {
                accountIds += listOfNotNull(version.accountId, version.toAccountId)
                categoryIds += listOfNotNull(version.categoryId)
            }
        }
        val bill = snapshot.billUid
            ?.takeIf { snapshot.type == TransactionType.EXPENSE.name }
            ?.let { uid -> db.billDao().getAll().firstOrNull { it.uid == uid } }
        if (bill != null) {
            accountIds += listOfNotNull(bill.accountId)
            categoryIds += db.billDao().getItems(bill.id).filter { it.included }.mapNotNull { it.categoryId }
        }
        if (accountIds.isEmpty() && categoryIds.isEmpty()) return KeptUids()
        return KeptUids(
            accounts = db.accountDao().getAll().filter { it.id in accountIds }.mapTo(HashSet()) { it.uid },
            categories = db.categoryDao().getAll().filter { it.id in categoryIds }.mapTo(HashSet()) { it.uid },
        )
    }

    private suspend fun requireCategory(uid: String, type: TransactionType, keptUids: Set<String>) {
        val category = db.categoryDao().getAll().firstOrNull { it.uid == uid }
            ?: throw IntegrityException("Category not found")
        val expected = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        if (category.kind != expected) throw IntegrityException("Category does not match the transaction type")
        val retired = !category.active ||
            category.parentId?.let { db.categoryDao().getById(it)?.active == false } == true
        if (retired && uid !in keptUids) throw IntegrityException("This category is no longer used")
    }

    private suspend fun requireBillLine(snapshot: BillItemSnapshot) {
        if (snapshot.amount !in 0..Money.MAX_AMOUNT) throw IntegrityException("The line amount is out of range.")
        LineQuantity.problem(snapshot.quantityMilli, snapshot.unit)?.let { throw IntegrityException(it) }
        snapshot.categoryUid?.let { uid ->
            if (db.categoryDao().getAll().firstOrNull { it.uid == uid }?.kind != CategoryKind.EXPENSE) {
                throw IntegrityException("Category is not an expense group")
            }
        }
    }

    /**
     * The rules of saving a repeating rule's version. A missing or private account is reported where the
     * version is written, so it is passed over here.
     */
    private suspend fun requireRuleVersion(entityUid: String, snapshot: RecurringRuleVersionSnapshot) {
        val type = TransactionType.valueOf(snapshot.type)
        val frequency = Frequency.valueOf(snapshot.frequency)
        if (snapshot.interval !in 1..366) throw IntegrityException("Invalid repeat interval")
        when (AmountMode.valueOf(snapshot.amountMode)) {
            AmountMode.FIXED ->
                requireAmount(snapshot.amount ?: throw IntegrityException("Amount must be greater than zero"))
            AmountMode.VARIABLE -> {
                snapshot.amount?.let(::requireAmount)
                if (snapshot.isRefund) throw IntegrityException("A refund can't have a variable amount")
            }
        }
        if (snapshot.note.length > 500 || snapshot.payee.length > 100) {
            throw IntegrityException("Note or payee is too long")
        }
        snapshot.billOffsetDays?.let { offset ->
            if (type == TransactionType.INCOME) throw IntegrityException("Income has no bill date")
            if (offset < 0 || offset > CycleSchedule.maxBillOffsetDays(frequency, snapshot.interval)) {
                throw IntegrityException("The bill date must be earlier than the repeat period")
            }
        }

        val accounts = db.accountDao().getAll()
        // What the rule already uses stays allowed: this version, or the latest one before a new version.
        val dao = db.recurringDao()
        val stored = dao.getVersionByUid(entityUid)
            ?: dao.getByUid(snapshot.ruleUid)?.let { dao.getVersions(it.id).lastOrNull() }
        val keptAccounts = setOfNotNull(stored?.accountId, stored?.toAccountId)
        val source = accounts.firstOrNull { it.uid == snapshot.accountUid }
        if (source != null) {
            if (source.archived && source.id !in keptAccounts) throw IntegrityException("This account is archived")
            if (type != TransactionType.TRANSFER && source.type == AccountType.INVESTMENT) {
                throw IntegrityException("Use a transfer to add or withdraw investment money.")
            }
        }
        if (type == TransactionType.TRANSFER) {
            val to = snapshot.toAccountUid ?: throw IntegrityException("Destination account is required")
            if (to == snapshot.accountUid) throw IntegrityException("Source and destination must be different")
            val destination = accounts.firstOrNull { it.uid == to }
            if (destination != null && destination.archived && destination.id !in keptAccounts) {
                throw IntegrityException("This account is archived")
            }
            if (snapshot.categoryUid != null || snapshot.isRefund) {
                throw IntegrityException("Category does not match the transaction type")
            }
            return
        }
        if (snapshot.toAccountUid != null) throw IntegrityException("Only a transfer has a destination account.")
        if (type == TransactionType.INCOME && snapshot.isRefund) {
            throw IntegrityException("Category does not match the transaction type")
        }
        val uid = snapshot.categoryUid ?: throw IntegrityException("Category is required")
        val keptCategory = stored?.categoryId?.let { db.categoryDao().getById(it)?.uid }
        requireCategory(uid, type, setOfNotNull(keptCategory))
    }

    private suspend fun methodId(uid: String?): Long? = uid?.let { db.paymentMethodDao().getByUid(it)?.id }

    private suspend fun purposeId(uid: String?): Long? = uid?.let { db.purposeDao().getByUid(it)?.id }

    private suspend fun requireBillMethodAndPurpose(entityUid: String, snapshot: BillSnapshot) {
        val stored = db.billDao().getAll().firstOrNull { it.uid == entityUid }
        // As for an entry: a deleted bill that comes back is judged by its deleted version.
        val deletedVersion = if (stored != null) null else {
            db.entityVersionDao().latestApproved("bill", entityUid)
                ?.takeIf { it.deleted }
                ?.let { json.decodeFromString<BillSnapshot>(it.snapshot) }
        }
        val storedPair = if (stored != null) {
            StoredPair(stored.paymentMethodId, stored.accountId)
        } else {
            deletedVersion?.let { old ->
                val accountId = db.accountDao().getAll().firstOrNull { it.uid == old.accountUid }?.id
                StoredPair(methodId(old.paymentMethodUid), accountId)
            }
        }
        val storedPurposeId = if (stored != null) stored.purposeId else purposeId(deletedVersion?.purposeUid)
        // As in saving: a draft being approved, also a deleted one that comes back, must have values that can be chosen today.
        val before = stored?.status?.name ?: deletedVersion?.status
        val approvingDraft = before == BillStatus.DRAFT.name && snapshot.status == BillStatus.POSTED.name
        requireMethodAndPurpose(
            snapshot.paymentMethodUid, snapshot.purposeUid, snapshot.accountUid,
            kept = if (approvingDraft) emptyList() else listOfNotNull(storedPair),
            keptPurposeIds = if (approvingDraft) emptySet() else setOfNotNull(storedPurposeId),
        )
    }

    /** The pair rule of saving against each of [kept], and an inactive purpose only when it is one of [keptPurposeIds]. */
    private suspend fun requireMethodAndPurpose(
        methodUid: String?,
        purposeUid: String?,
        accountUid: String?,
        kept: List<StoredPair>,
        keptPurposeIds: Set<Long>,
    ) {
        if (methodUid != null) {
            val entity = db.paymentMethodDao().getByUid(methodUid)
                ?: throw IntegrityException(METHOD_MISSING)
            val method = entity.toDomain(db.paymentMethodDao().getLinksForMethod(entity.id))
            val account = accountUid?.let { uid -> db.accountDao().getAll().firstOrNull { it.uid == uid } }
            val problems = kept.ifEmpty { listOf(null) }.map { PaymentMethodRules.pairProblem(method, account?.id, it) }
            when (if (null in problems) null else problems.first()) {
                PaymentMethodRules.PairProblem.NOT_LINKED -> throw IntegrityException(
                    "This payment method isn't linked to ${account?.name}. Choose another one.",
                )
                PaymentMethodRules.PairProblem.INACTIVE ->
                    throw IntegrityException("This payment method is inactive. Choose another one.")
                null -> Unit
            }
        }
        if (purposeUid != null) {
            val purpose = db.purposeDao().getByUid(purposeUid) ?: throw IntegrityException(PURPOSE_MISSING)
            if (!purpose.active && purpose.id !in keptPurposeIds) {
                throw IntegrityException("This purpose is inactive. Choose another one or clear it.")
            }
        }
    }

    /** The rules of saving a payment method. [requireLinks] has checked that its accounts exist and are shared. */
    private suspend fun requirePaymentMethod(entityUid: String, snapshot: PaymentMethodSnapshot) {
        PaymentMethodRules.nameProblem(snapshot.name)?.let { throw IntegrityException(it) }
        val dao = db.paymentMethodDao()
        // Null for a new method.
        val oldLinks = dao.getByUid(entityUid)?.let { dao.getLinksForMethod(it.id) }
        if (snapshot.accountUids.isEmpty() && (oldLinks == null || oldLinks.isNotEmpty())) {
            throw IntegrityException("Choose at least one account.")
        }
        if (!snapshot.accountUids.containsAll(snapshot.defaultAccountUids)) {
            throw IntegrityException("The default account must be one of the linked accounts.")
        }
        val accounts = db.accountDao().getAll().associateBy { it.uid }
        val oldByAccount = oldLinks.orEmpty().associateBy { it.accountId }
        for (uid in snapshot.accountUids) {
            val account = accounts[uid] ?: throw IntegrityException("Account not found")
            if (!PaymentMethodRules.isEligible(account.type)) {
                throw IntegrityException("An investment account can't have a payment method.")
            }
            if (!account.archived) continue
            val old = oldByAccount[account.id] ?: throw IntegrityException("An archived account can't be linked.")
            // A stored default on an archived account is dropped when written; a new one is refused.
            if (snapshot.active && uid in snapshot.defaultAccountUids && !old.isDefault) {
                throw IntegrityException("An archived account can't have a default payment method.")
            }
        }
    }

    /** Names are unique among the shared purposes; a change of case or spacing keeps the name it has. */
    private suspend fun requirePurpose(entityUid: String, snapshot: PurposeSnapshot) {
        val name = PurposeRules.normalize(snapshot.name)
        PurposeRules.nameProblem(name)?.let { throw IntegrityException(it) }
        val stored = db.purposeDao().getByUid(entityUid)
        if (stored != null && PurposeRules.sameName(name, stored.name)) return
        val shared = db.purposeDao().getAll().filterNot { it.isPrivate }.map { it.toDomain() }
        if (PurposeRules.findSame(shared, name, stored?.id ?: 0) != null) {
            throw IntegrityException("A purpose with this name already exists.")
        }
    }

    /** A payment method or purpose that an expense or bill has, now or in History, is not deleted. */
    private suspend fun requireUnused(entityType: String, entityUid: String) {
        val used = when (entityType) {
            "payment_method" -> db.paymentMethodDao().getByUid(entityUid)
                ?.takeIf { !it.isPrivate }?.let { db.isPaymentMethodUsed(it) }
            "purpose" -> db.purposeDao().getByUid(entityUid)
                ?.takeIf { !it.isPrivate }?.let { db.isPurposeUsed(it) }
            else -> null
        }
        if (used == true) throw IntegrityException(RECORD_USED)
    }

    private fun requireAmount(amount: Long) {
        if (amount <= 0) throw IntegrityException("Amount must be greater than zero")
        if (amount > Money.MAX_AMOUNT) throw IntegrityException("Amount is too large")
    }

    private fun monthOf(stored: Long): Int = YearMonth.from(FloatingTime.fromStored(stored)).toStoredMonth()

    private fun changed(): Nothing = throw IntegrityException(ENTRY_CHANGED)

    companion object {
        const val ENTRY_CHANGED = "This entry changed after the request was made. Reject the request and ask for it again."
        const val ACCOUNT_NOT_SHARED = "This entry uses an account that is not shared. Change the account first, or reject the request."
        const val BILL_NOT_SHARED = "This entry belongs to a bill that is not shared. Reject the request."
        const val RULE_NOT_SHARED = "This entry belongs to a repeating transaction that is not shared. Reject the request."
        const val ACCOUNT_IN_USE = "Shared entries still use this account, so it can't become private."
        const val ACCOUNT_USED_BY_REPEATING =
            "Repeating incomes or expenses use this account. Review the repeating transaction's change first."
        const val ACCOUNT_PAYS_A_CARD = "A card is paid from this account by default. Review the card's change first."
        const val ACCOUNT_HAS_RECORDS = "This account has saved records. Archive it instead to hide it."
        const val INVALID_VALUE = "Enter a valid value."
        const val RECORD_USED = "This is used by an expense or bill, now or in History. Make it inactive instead."
        const val USED_AFTER_TODAY = "The used date cannot be after today."
        const val POINTS_AFTER_TODAY = "The points date cannot be after today."
        const val ONLY_AN_EXPENSE = "Only an expense can have a payment method or purpose."
        const val METHOD_MISSING = "This entry uses a payment method that no longer exists. Reject the request."
        const val METHOD_NOT_SHARED = "This entry uses a payment method that is not shared. Reject the request."
        const val PURPOSE_MISSING = "This entry uses a purpose that no longer exists. Reject the request."
        const val PURPOSE_NOT_SHARED = "This entry uses a purpose that is not shared. Reject the request."
        const val STOCK_ITEM_NOT_SHARED = "This entry uses a stock item that is not shared. Reject the request."
    }
}

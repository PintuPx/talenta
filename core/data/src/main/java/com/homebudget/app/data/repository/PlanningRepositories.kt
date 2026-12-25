package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BudgetEntity
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.RecurringLinkRow
import com.homebudget.app.data.db.RecurringPauseEntity
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleMemberEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.ReminderDao
import com.homebudget.app.data.db.TransactionSnapshot
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.db.toEntity
import com.homebudget.app.data.db.toStoredMonth
import com.homebudget.app.data.db.toYearMonth
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.budget.BudgetRules
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.monthclose.MonthLock
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.AutoPostDecision
import com.homebudget.app.domain.recurring.AutoPostPlan
import com.homebudget.app.domain.recurring.CalendarRanges
import com.homebudget.app.domain.recurring.CycleDetails
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.CycleStatusRules
import com.homebudget.app.domain.recurring.EditBoundary
import com.homebudget.app.domain.recurring.EditPlan
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.LinkedTxn
import com.homebudget.app.domain.recurring.PauseFacts
import com.homebudget.app.domain.recurring.PauseRules
import com.homebudget.app.domain.recurring.PostResult
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.VersionChange
import com.homebudget.app.domain.recurring.VersionFacts
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.report.PurchaseSource
import com.homebudget.app.domain.report.PurchasedLine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BudgetRepository @Inject constructor(
    private val db: AppDatabase,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) {
    private val dao = db.budgetDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    /** Shared budgets for [month], whatever space is selected (for the widget and launcher icon). */
    fun observeSharedForMonth(month: YearMonth): Flow<List<BudgetLimit>> =
        dao.observeForMonthInSpace(month.toStoredMonth(), false).map { l -> l.map { it.toDomain() } }

    fun observeForMonth(month: YearMonth): Flow<List<BudgetLimit>> =
        spaceProvider.current.flatMapLatest {
            dao.observeForMonthInSpace(month.toStoredMonth(), it == Space.PRIVATE)
        }.map { l -> l.map { it.toDomain() } }

    /** The most recent earlier month that has budgets (offered as "copy from"), or null. */
    fun observeLatestMonthBefore(month: YearMonth): Flow<YearMonth?> =
        spaceProvider.current.flatMapLatest {
            dao.observeLatestMonthBeforeInSpace(month.toStoredMonth(), it == Space.PRIVATE)
        }.map { it?.toYearMonth() }

    /**
     * The other budget of the current space for [budget]'s month and category (null category = the overall
     * budget), excluding [budget] itself by id; null when there is none. The Budgets editor asks it on Add and
     * Edit to offer Open it / Replace / Cancel (D5.2).
     */
    suspend fun findDuplicate(budget: BudgetLimit): BudgetLimit? =
        dao.getForMonthInSpace(budget.month.toStoredMonth(), privateSpace)
            .firstOrNull { it.categoryId == budget.categoryId && it.id != budget.id }
            ?.toDomain()

    /**
     * Saves a budget. There is at most one budget per category per month (and one overall budget).
     * [replaceExisting] (0.5.0 D5.2): only when true may the save replace the other budget of [findDuplicate]
     * (its limit is updated and an edited budget moved onto it is removed); otherwise that case is refused, never
     * merged silently. An inactive category, or a group under an inactive main group, is refused, except that an
     * existing budget keeps its category when edited (D5.8).
     */
    suspend fun save(budget: BudgetLimit, replaceExisting: Boolean = false): Long = db.withTransaction {
        if (budget.limit <= 0) throw IntegrityException("The budget must be greater than zero")
        if (budget.limit > Money.MAX_AMOUNT) throw IntegrityException("The budget is too large")
        val monthStored = budget.month.toStoredMonth()
        val duplicate = dao.getForMonthInSpace(monthStored, privateSpace)
            .firstOrNull { it.categoryId == budget.categoryId && it.id != budget.id }
        budget.categoryId?.let { id ->
            val c = db.categoryDao().getById(id) ?: throw IntegrityException("Category not found")
            if (c.kind != CategoryKind.EXPENSE) throw IntegrityException("Budgets can only be set for expense categories")
            val retired = !c.active || c.parentId?.let { db.categoryDao().getById(it)?.active == false } == true
            val stored = if (budget.id != 0L) dao.getByIdInSpace(budget.id, privateSpace) else null
            val kept = stored?.categoryId == id || (replaceExisting && duplicate != null)
            if (retired && !kept) throw IntegrityException("This category is no longer used")
        }
        if (duplicate != null && !replaceExisting) {
            throw IntegrityException("A budget for this category already exists for this month. Open it to edit, or replace it.")
        }
        val month = monthStored
        val sameCategory = duplicate
        when {
            sameCategory != null -> {
                val updated = sameCategory.copy(limitAmount = budget.limit)
                writer.apply(
                    writer.change("budget", updated.uid, updated.isPrivate, "EDIT", updated, month = month) {
                        dao.update(updated)
                    },
                ).requireAccepted()
                if (budget.id != 0L) {
                    dao.getByIdInSpace(budget.id, privateSpace)?.let { edited ->
                        writer.apply(
                            writer.change(
                                "budget", edited.uid, edited.isPrivate, "DELETE", edited,
                                deleted = true, month = edited.month,
                            ) { dao.delete(edited.id) },
                        ).requireAccepted()
                    }
                }
                sameCategory.id
            }
            budget.id == 0L -> {
                val entity = BudgetEntity(
                        month = month,
                        categoryId = budget.categoryId,
                        limitAmount = budget.limit,
                        isPrivate = privateSpace,
                    )
                var insertedId = 0L
                val result = writer.apply(
                    writer.change("budget", entity.uid, entity.isPrivate, "ADD", entity, month = month) {
                        insertedId = dao.insert(entity)
                    },
                )
                result.requireAccepted()
                if (result == WriteResult.PENDING_APPROVAL) 0L else insertedId
            }
            else -> {
                val existing = dao.getByIdInSpace(budget.id, privateSpace)
                    ?: throw IntegrityException("Budget no longer exists")
                val updated = existing.copy(month = month, categoryId = budget.categoryId, limitAmount = budget.limit)
                writer.apply(
                    writer.change("budget", updated.uid, updated.isPrivate, "EDIT", updated, month = month) {
                        dao.update(updated)
                    },
                ).requireAccepted()
                budget.id
            }
        }
    }

    suspend fun delete(id: Long) {
        dao.getByIdInSpace(id, privateSpace)?.let { budget ->
            writer.apply(
                writer.change(
                    "budget", budget.uid, budget.isPrivate, "DELETE", budget,
                    deleted = true, month = budget.month,
                ) { dao.delete(id) },
            ).requireAccepted()
        }
    }

    /** Copies [from]'s budgets into [to] (categories already budgeted in [to] are kept). Returns how many were added. */
    suspend fun copy(from: YearMonth, to: YearMonth): Int = db.withTransaction {
        val source = dao.getForMonthInSpace(from.toStoredMonth(), privateSpace).map { it.toDomain() }
        val existing = dao.getForMonthInSpace(to.toStoredMonth(), privateSpace).map { it.toDomain() }
        val added = BudgetRules.copyToMonth(source, existing, to)
        val changes = added.map { budget ->
            val entity = budget.toEntity().copy(isPrivate = privateSpace)
            writer.change("budget", entity.uid, entity.isPrivate, "ADD", entity, month = entity.month) {
                dao.insert(entity)
            }
        }
        val result = writer.applyBulk(changes)
        result.applied + result.pendingApproval
    }
}

@Singleton
class RecurringRepository @Inject constructor(
    private val db: AppDatabase,
    private val transactions: TransactionRepository,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
    private val monthLocks: MonthLockRepository,
) {
    private val dao = db.recurringDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE
    private val snapshotJson = Json { ignoreUnknownKeys = true }
    private val cardModes = CardPaymentModes(db, clock, writer)

    suspend fun isCurrentUserAdmin(): Boolean {
        val identity = writer.currentIdentity()
        return identity.appMode != AppMode.SHARED ||
            identity.role == FamilyRole.ADMIN
    }

    fun observeCanRecordDueInCurrentSpace(): Flow<Boolean> =
        spaceProvider.current.map { space ->
            space == Space.PRIVATE || isCurrentUserAdmin()
        }

    // ---- Reads (0.5.0 Batch A, A6.1): every read goes through the pure rules of domain/recurring and never writes. ----

    /**
     * Every rule of [space] as [RuleFacts] for the calendar. A rule carries all its versions, so the facts are complete
     * for cycles due in [from]..[to] and for every cycle that can be outstanding before [today]; the calendar applies
     * `CalendarRanges` to them. A deleted rule is included while it has history to show (a linked transaction, a pre-v7
     * one included, or a skipped cycle) or a KEPT cycle; the list is empty when there is neither (the empty state).
     */
    @Suppress("UNUSED_PARAMETER")
    fun observeCalendar(space: Space, from: LocalDate, to: LocalDate, today: LocalDate): Flow<List<RuleFacts>> =
        factsFlow(space == Space.PRIVATE).map { all ->
            all.filter { f ->
                !f.deleted || f.linked.isNotEmpty() || f.legacyLinked.isNotEmpty() ||
                    f.records.values.any { it == CycleState.SKIPPED || it == CycleState.KEPT }
            }
        }

    /** Rule [id] of the current space with all its versions, pauses, records, links and people (the editor); null when gone. */
    fun observeRule(id: Long): Flow<RuleFacts?> =
        spaceProvider.current.flatMapLatest { space ->
            factsFlow(space == Space.PRIVATE).map { all -> all.firstOrNull { it.ruleId == id } }
        }

    /** The cycle details sheet of cycle [n] of rule [ruleId] in the current space on [today]; null when the rule doesn't exist or the calendar doesn't show the cycle. */
    fun cycleDetails(ruleId: Long, n: Int, today: LocalDate): Flow<CycleDetails?> =
        combine<RuleFacts?, List<MonthLock>, CycleDetails?>(observeRule(ruleId), monthLocks.observeLocks()) { rule, locks ->
            if (rule == null || !CalendarRanges.shows(rule, n)) return@combine null
            val version = CycleSchedule.versionFor(rule, n)
            val due = CycleSchedule.due(rule, n)
            val later = rule.versions.firstOrNull { v ->
                v.effectiveFrom > version.effectiveFrom &&
                    (v.amount != version.amount || v.amountMode != version.amountMode) &&
                    (rule.endCycle?.let { end -> v.effectiveFrom < end } ?: true)
            }?.let { v -> VersionChange(v.effectiveFrom, CycleSchedule.due(rule, v.effectiveFrom), v) }
            CycleDetails(
                rule = rule,
                cycle = n,
                version = version,
                due = due,
                billDate = CycleSchedule.billDate(rule, n),
                status = CycleStatusRules.cycleStatus(rule, n, today),
                linked = rule.linked[n],
                dueMonthClosed = locks.any { it.month == YearMonth.from(due) },
                laterChange = later,
            )
        }

    /**
     * Number of live rules of the current space that have person [personUid] among their people (row 223: the Make
     * inactive dialog adds its sentence only when this is above 0).
     */
    suspend fun rulesForMember(personUid: String): Int = dao.countLiveRulesForPersonInSpace(personUid, privateSpace)

    /** True when at least one live rule exists in either space (the one-time upgrade notice M050-22 shows only then). */
    suspend fun hasLiveRules(): Boolean = dao.countLive() > 0

    // ---- For ReminderRepository: reads only, of both spaces whatever the current one. ----

    /** Read outside a database transaction, then passed to the two reads below. */
    internal suspend fun reminderPendingRaises(): Map<String, Set<Int>> =
        parsePending(db.entityVersionDao().observePendingShared().first())

    internal suspend fun reminderRules(pending: Map<String, Set<Int>>): List<RuleFacts> =
        (dao.getAllInSpace(false) + dao.getAllInSpace(true)).mapNotNull { loadFacts(it, pending[it.uid].orEmpty()) }

    internal suspend fun reminderRule(id: Long, pending: Map<String, Set<Int>>): RuleFacts? =
        dao.getById(id)?.let { loadFacts(it, pending[it.uid].orEmpty()) }

    // ---- Writes. Every write validates again and throws IntegrityException (guardrail 9); nothing reopens a month (row 231). ----

    /**
     * Creates a rule in the current space from [draft]: header (mode, trackedFrom 0), version 0 (anchor 0), people.
     * Posts nothing. Returns the new rule id (0 when it waits for Admin approval).
     */
    suspend fun saveRule(draft: RuleDraft): Long = db.withTransaction {
        val now = clock.millis()
        val version = validateVersion(
            VersionFacts(
                effectiveFrom = 0, anchorCycle = 0, startAt = draft.firstDue, frequency = draft.frequency,
                interval = draft.interval, billOffsetDays = draft.billOffsetDays, type = draft.type,
                amountMode = draft.amountMode, amount = draft.amount, accountId = draft.accountId,
                toAccountId = draft.toAccountId, categoryId = draft.categoryId, isRefund = draft.isRefund,
                payee = draft.payee, note = draft.note,
                cardPaymentType = draft.cardPaymentType, reminderDays = draft.reminderDays,
            ),
            keepAccountIds = emptySet(),
            keepCategoryId = null,
            chosenPaymentType = draft.cardPaymentType,
        )
        if (draft.mode == ExecutionMode.AUTO && cardModes.paysCard(version.type, version.toAccountId)) throw IntegrityException(CARD_ASKS_FIRST)
        requireMembers(draft.memberUids, version.type, alreadyAssigned = emptySet())
        val rule = RecurringRuleEntity(
            isPrivate = privateSpace, createdAt = now, updatedAt = now, executionMode = draft.mode, trackedFromCycle = 0,
        )
        var ruleId = 0L
        val ruleResult = writer.apply(
            writer.change(RepeatingHistoryTypes.RULE, rule.uid, rule.isPrivate, "ADD", rule) {
                ruleId = dao.insert(rule)
            },
        )
        ruleResult.requireAccepted()
        if (ruleResult == WriteResult.PENDING_APPROVAL) return@withTransaction 0L
        val stored = rule.copy(id = ruleId)
        val entity = version.toEntity(ruleId, now)
        write(writer.change(RepeatingHistoryTypes.VERSION, entity.uid, stored.isPrivate, "ADD", entity) {
            dao.insertVersion(entity)
        })
        applyMembers(stored, if (version.type == TransactionType.EXPENSE) draft.memberUids else emptySet())
        ruleId
    }

    /**
     * Applies [edit] to rule [id] as `EditBoundary.editPlan(rule, edit, today)` says (D3.4): a new version from the
     * boundary, or the latest version updated in place; never writes pause state, trackedFrom or cycle positions;
     * an empty [edit] writes nothing (row 243). A Refused plan throws IntegrityException("Pick a date after <date>.").
     * [RuleEdit.memberUids] replaces the rule's people (History per added or removed person).
     * [mode] changes When due in the same write as the edit (null = as it is): both are saved or neither is.
     */
    suspend fun editRule(id: Long, edit: RuleEdit, today: LocalDate, mode: ExecutionMode? = null) {
        if (edit.isEmpty) {
            mode?.let { setMode(id, it) }
            return
        }
        val pending = pendingByRuleUid()
        db.withTransaction {
            val rule = requireRule(id)
            if (rule.deletedAt != null) throw IntegrityException("This repeating transaction was deleted.")
            val facts = requireFacts(rule, pending)
            val latest = facts.versions.last()
            val plan = EditBoundary.editPlan(facts, edit, today)
            val now = clock.millis()
            val versionsBefore = dao.getVersions(rule.id)
            val finalType = when (plan) {
                is EditPlan.InPlace -> plan.version.type
                is EditPlan.NewVersion -> plan.version.type
                else -> latest.type
            }
            // The version as saved, or as asked for by a member.
            var planned: RecurringRuleVersionEntity? = null
            when (plan) {
                EditPlan.NoChange -> Unit
                is EditPlan.Refused -> throw IntegrityException("Pick a date after ${plan.pickAfter.format(dayFormat)}.")
                is EditPlan.InPlace -> {
                    val valid = validateVersion(
                        plan.version, setOf(latest.accountId) + setOfNotNull(latest.toAccountId), latest.categoryId,
                        chosenPaymentType = edit.cardPaymentType?.value,
                    )
                    val stored = dao.getVersions(rule.id).last()
                    val updated = valid.toEntity(rule.id, now).copy(id = stored.id, uid = stored.uid, createdAt = stored.createdAt)
                    planned = updated
                    val applied = write(writer.change(RepeatingHistoryTypes.VERSION, updated.uid, rule.isPrivate, "EDIT", updated) {
                        dao.updateVersion(updated)
                    })
                    if (applied) {
                        cancelOutdatedSnoozes(
                            db.reminderDao(), rule.id, versionsBefore, dao.getVersions(rule.id), plan.boundary, now,
                        )
                    }
                }
                is EditPlan.NewVersion -> {
                    val valid = validateVersion(
                        plan.version, setOf(latest.accountId) + setOfNotNull(latest.toAccountId), latest.categoryId,
                        chosenPaymentType = edit.cardPaymentType?.value,
                    )
                    val entity = valid.toEntity(rule.id, now)
                    planned = entity
                    val applied = write(writer.change(RepeatingHistoryTypes.VERSION, entity.uid, rule.isPrivate, "ADD", entity) {
                        dao.insertVersion(entity)
                    })
                    if (applied) {
                        cancelOutdatedSnoozes(
                            db.reminderDao(), rule.id, versionsBefore, dao.getVersions(rule.id), plan.boundary, now,
                        )
                    }
                }
            }
            // A rule that starts to pay a credit card, or pays another one, asks first from now on; one that already
            // paid this card keeps its choice.
            val edited = when (plan) {
                is EditPlan.InPlace -> plan.version
                is EditPlan.NewVersion -> plan.version
                else -> latest
            }
            val startsToPayCard = cardModes.startsToPayCard(latest.type to latest.toAccountId, edited.type to edited.toAccountId)
            val newMode = if (startsToPayCard && rule.executionMode == ExecutionMode.AUTO) ExecutionMode.ASK else mode
            if (newMode != null) writeMode(rule, newMode, planned)
            val wanted = edit.memberUids
            if (wanted != null) {
                requireMembers(wanted, finalType, alreadyAssigned = facts.memberUids)
            }
            if (wanted != null || finalType != TransactionType.EXPENSE) {
                applyMembers(rule, if (finalType == TransactionType.EXPENSE) (wanted ?: facts.memberUids) else emptySet())
            }
        }
    }

    /** Inside a database transaction. No change → no write. [planned]: the version of the same save. */
    private suspend fun writeMode(rule: RecurringRuleEntity, mode: ExecutionMode, planned: RecurringRuleVersionEntity? = null) {
        if (rule.executionMode == mode) return
        cardModes.requireAllowed(rule, mode, planned)
        val updated = rule.copy(executionMode = mode, updatedAt = clock.millis())
        write(writer.change(RepeatingHistoryTypes.RULE, updated.uid, updated.isPrivate, "EDIT", updated) {
            dao.update(updated)
        })
    }

    /**
     * Sets rule [id]'s When due choice (Ask me first / Automatically add). No change → no write. A credit card
     * payment that asks first can't be made automatic.
     */
    suspend fun setMode(id: Long, mode: ExecutionMode) {
        db.withTransaction {
            val rule = requireRule(id)
            if (rule.deletedAt != null) throw IntegrityException("This repeating transaction was deleted.")
            writeMode(rule, mode)
        }
    }

    /** Pauses rule [id] from `PauseRules.pauseFrom(rule, today)` (an open pause). Outstanding cycles stay owed (D3.6). */
    suspend fun pause(id: Long, today: LocalDate) {
        val pending = pendingByRuleUid()
        db.withTransaction {
            val rule = requireRule(id)
            if (rule.deletedAt != null) throw IntegrityException("This repeating transaction was deleted.")
            val facts = requireFacts(rule, pending)
            if (PauseRules.openPause(facts) != null) return@withTransaction
            val entity = RecurringPauseEntity(
                ruleId = rule.id, fromCycle = PauseRules.pauseFrom(facts, today), toCycle = null,
                pausedAt = clock.millis(), resumedAt = null,
            )
            val applied = write(writer.change(RepeatingHistoryTypes.PAUSE, entity.uid, rule.isPrivate, "ADD", entity) {
                dao.insertPause(entity)
            })
            // Reminder records are per phone: no History entry and no approval of their own.
            if (applied) db.reminderDao().cancelSnoozedFrom(rule.id, entity.fromCycle, clock.millis())
        }
    }

    /** Ends rule [id]'s open pause at `PauseRules.resumeTo(rule, today)`, or deletes it when nothing was paused (V5). Never adds missed dates. */
    suspend fun resume(id: Long, today: LocalDate) {
        val pending = pendingByRuleUid()
        db.withTransaction {
            val rule = requireRule(id)
            if (rule.deletedAt != null) throw IntegrityException("This repeating transaction was deleted.")
            val facts = requireFacts(rule, pending)
            val open = PauseRules.openPause(facts) ?: return@withTransaction
            val stored = dao.getOpenPause(rule.id) ?: return@withTransaction
            val to = PauseRules.resumeTo(facts, today)
            if (to <= open.fromCycle) {
                write(writer.change(RepeatingHistoryTypes.PAUSE, stored.uid, rule.isPrivate, "DELETE", stored, deleted = true) {
                    dao.deletePause(stored.id)
                })
            } else {
                val updated = stored.copy(toCycle = to, resumedAt = clock.millis())
                write(writer.change(RepeatingHistoryTypes.PAUSE, updated.uid, rule.isPrivate, "EDIT", updated) {
                    dao.updatePause(updated)
                })
            }
        }
    }

    /**
     * Skips cycle [n] of rule [id] (a SKIPPED record). Allowed in a closed month (Q19); refused for a paid, paused or
     * already recorded cycle. Of a deleted rule only a KEPT cycle can be skipped, and that skip can't be undone.
     */
    suspend fun skip(id: Long, n: Int) {
        val pending = pendingByRuleUid()
        db.withTransaction {
            val rule = requireRule(id)
            // A deleted rule owes only what the delete kept; the person may let such a cycle go.
            if (rule.deletedAt != null && dao.getCycle(rule.id, n)?.state != CycleState.KEPT) {
                throw IntegrityException("This repeating transaction was deleted.")
            }
            val facts = requireFacts(rule, pending)
            if (!CycleSchedule.exists(facts, n)) throw IntegrityException("This repeating item doesn't exist.")
            if (facts.linked.containsKey(n) || n in facts.pendingRaises) {
                throw IntegrityException("This item already has a transaction.")
            }
            if (CycleStatusRules.isPaused(facts, n)) {
                throw IntegrityException("Paused. Resume the repeating transaction first.")
            }
            // A RECORDED record (its entry was deleted) is the only proof that the cycle was already added, and the
            // record holds one state: SKIPPED would overwrite it and Undo skip could not restore it, so Automatically
            // add could post the cycle a second time (owner decision 2026-12-17). Raise the cycle again instead.
            if (dao.getCycle(rule.id, n)?.state == CycleState.RECORDED) {
                throw IntegrityException("This item was already added. Raise it again instead of skipping it.")
            }
            writeCycleState(rule, n, CycleState.SKIPPED)
        }
    }

    /**
     * Undoes the skip of cycle [n] of rule [id] (History). Allowed in a closed month (Q19). The SKIPPED record is
     * deleted, except when the cycle has an entry (restored or synced after the skip): then it goes back to RECORDED,
     * so the cycle is never lost as recorded and Automatically add can't post it again. Refused once the rule is
     * deleted: its skipped dates are history, and undoing one would take the date out of the calendar.
     */
    suspend fun undoSkip(id: Long, n: Int) {
        db.withTransaction {
            val rule = requireRule(id)
            if (rule.deletedAt != null) {
                throw IntegrityException(SKIP_STAYS_AFTER_DELETE)
            }
            val existing = dao.getCycle(rule.id, n)
            if (existing?.state != CycleState.SKIPPED) return@withTransaction
            val hasEntry = db.transactionDao().getForRecurringCycle(rule.id, n) != null
            writeCycleState(rule, n, if (hasEntry) CycleState.RECORDED else null)
            cardModes.afterReopened(rule, n)
        }
    }

    /**
     * Deletes rule [id] on [today] (D3.8): deletedAt = now, endCycle = `EditBoundary.editBoundary(rule, today)`; each
     * cycle of `PauseRules.outstandingForDelete` gets KEPT when [keepOutstanding], else SKIPPED. Versions, records,
     * pauses, people and transaction links stay (row 236 acc. 5).
     */
    suspend fun delete(id: Long, keepOutstanding: Boolean, today: LocalDate) {
        val pending = pendingByRuleUid()
        db.withTransaction {
            val rule = requireRule(id)
            if (rule.deletedAt != null) return@withTransaction
            val facts = requireFacts(rule, pending)
            val end = EditBoundary.editBoundary(facts, today)
            val state = if (keepOutstanding) CycleState.KEPT else CycleState.SKIPPED
            // outstandingForDelete never lists a RECORDED cycle; this guard keeps a RECORDED record untouched whatever the list.
            for (n in PauseRules.outstandingForDelete(facts, today)) {
                if (dao.getCycle(rule.id, n)?.state != CycleState.RECORDED) writeCycleState(rule, n, state)
            }
            // A deleted rule can't stay paused (the backup validator refuses it): close the open pause at endCycle,
            // or delete it when nothing was paused (same as resume).
            dao.getOpenPause(rule.id)?.let { stored ->
                if (end <= stored.fromCycle) {
                    write(writer.change(RepeatingHistoryTypes.PAUSE, stored.uid, rule.isPrivate, "DELETE", stored, deleted = true) {
                        dao.deletePause(stored.id)
                    })
                } else {
                    val closed = stored.copy(toCycle = end, resumedAt = clock.millis())
                    write(writer.change(RepeatingHistoryTypes.PAUSE, closed.uid, rule.isPrivate, "EDIT", closed) {
                        dao.updatePause(closed)
                    })
                }
            }
            val now = clock.millis()
            val deleted = rule.copy(deletedAt = now, endCycle = end, updatedAt = now)
            val applied = write(writer.change(RepeatingHistoryTypes.RULE, deleted.uid, deleted.isPrivate, "EDIT", deleted) {
                dao.update(deleted)
            })
            // Kept cycles are below the end, so their snoozes stay.
            if (applied) db.reminderDao().cancelSnoozedFrom(rule.id, end, now)
        }
    }

    /**
     * Saves [txn] as the transaction of cycle [n] of rule [ruleId] (Raise, Add to current month), in one database
     * transaction: the rule is live (or the cycle KEPT) and in the current space, the cycle exists, is not paused and
     * has no linked transaction or pending raise ("This item already has a transaction."), the entry's month is open.
     * Inserts the transaction with recurring_id and recurring_cycle in the rule's space and with [memberUids] as its
     * For people (equal shares), and upserts the RECORDED record. Idempotent: a second save of the same cycle is
     * refused (the unique index is the last guard; row 236 acc. 3). [cardPayment]: a card repayment raised in Record
     * payment mode (D2.7, D2.8), checked as `TransactionRepository.save(..., cardPayment = true)`.
     * Returns the transaction id (0 when it waits for Admin approval).
     */
    suspend fun saveForCycle(
        txn: Transaction,
        ruleId: Long,
        n: Int,
        cardPayment: Boolean = false,
        memberUids: Set<String> = emptySet(),
    ): Long {
        val pending = pendingByRuleUid()
        return db.withTransaction {
            val rule = requireRule(ruleId)
            val facts = requireFacts(rule, pending)
            if (!CycleSchedule.exists(facts, n)) throw IntegrityException("This repeating item doesn't exist.")
            if (rule.deletedAt != null && facts.records[n] != CycleState.KEPT) {
                throw IntegrityException("This repeating transaction was deleted.")
            }
            if (facts.records[n] == CycleState.SKIPPED) throw IntegrityException("This item was skipped. Undo the skip first.")
            if (CycleStatusRules.isPaused(facts, n)) throw IntegrityException("Paused. Resume the repeating transaction first.")
            if (facts.linked.containsKey(n) || n in facts.pendingRaises ||
                db.transactionDao().getForRecurringCycle(rule.id, n) != null
            ) {
                throw IntegrityException("This item already has a transaction.")
            }
            val version = CycleSchedule.versionFor(facts, n)
            if (txn.type != version.type) throw IntegrityException("The type of a repeating item can't change.")
            val month = YearMonth.from(txn.occurredAt)
            if (monthLocks.isClosed(month)) {
                throw IntegrityException("${month.format(monthFormat)} is closed. Reopen the month to make changes.")
            }
            val toSave = txn.copy(id = 0, recurringId = rule.id, recurringCycle = n, billId = null)
            val id = transactions.saveRepeating(
                toSave,
                keptAccounts = setOfNotNull(version.accountId, version.toAccountId),
                keptCategory = version.categoryId,
                privateOverride = rule.isPrivate,
                memberUids = if (version.type == TransactionType.EXPENSE) memberUids else emptySet(),
                cardPayment = cardPayment,
            )
            if (id != 0L) recordCycle(rule.id, n)
            id
        }
    }

    /**
     * Start-up run for the current space on [today] (D3.7, § 2.6): posts each Post decision of
     * `AutoPostPlan.autoPostPlan` dated its due date-time, with the rule's active people in equal shares (name order),
     * in one database transaction with its RECORDED record. The accounts and category of the cycle's version stay
     * allowed when archived or retired later; nothing for an entry that is refused for another reason. Private rules
     * only while the private space is current (as today). A rule whose version has a variable
     * amount is never posted (the amount is typed on each raise); its cycles stay due.
     */
    suspend fun postDue(today: LocalDate): PostResult {
        val pending = pendingByRuleUid()
        val closed = monthLocks.observeLocks().first().map { it.month }.toSet()
        val before = liveFacts(pending)
        var posted = 0
        for (decision in AutoPostPlan.autoPostPlan(before, today, closed)) {
            if (decision !is AutoPostDecision.Post) continue
            val ok = try {
                db.withTransaction { postOne(decision, pending) }
            } catch (e: IntegrityException) {
                false // Not valid any more (account, category, month): the cycle stays due and is counted.
            }
            if (ok) posted++
        }
        val after = liveFacts(pending)
        val due = after.sumOf { f -> CycleStatusRules.dueCycles(f, today).count { it !in f.pendingRaises } }
        return PostResult(posted, due)
    }

    // ---- internals ----

    private suspend fun postOne(decision: AutoPostDecision.Post, pending: Map<String, Set<Int>>): Boolean {
        val rule = dao.getByIdInSpace(decision.ruleId, privateSpace)
            ?.takeIf { it.deletedAt == null && it.executionMode == ExecutionMode.AUTO } ?: return false
        val facts = requireFacts(rule, pending)
        val n = decision.cycle
        if (facts.linked.containsKey(n) || facts.records.containsKey(n) ||
            db.transactionDao().getForRecurringCycle(rule.id, n) != null
        ) return false
        val v = CycleSchedule.versionFor(facts, n)
        if (v.amountMode != AmountMode.FIXED) return false
        val amount = v.amount ?: return false
        val isTransfer = v.type == TransactionType.TRANSFER
        val txn = Transaction(
            type = v.type,
            amount = amount,
            accountId = v.accountId,
            toAccountId = if (isTransfer) v.toAccountId else null,
            categoryId = if (isTransfer) null else v.categoryId,
            isRefund = v.type == TransactionType.EXPENSE && v.isRefund,
            occurredAt = decision.at,
            note = v.note,
            payee = v.payee,
            recurringId = rule.id,
            recurringCycle = n,
        )
        val people = if (v.type == TransactionType.EXPENSE) activeMembers(facts.memberUids) else emptySet()
        val id = transactions.saveRepeating(
            txn,
            keptAccounts = setOfNotNull(v.accountId, v.toAccountId),
            keptCategory = v.categoryId,
            privateOverride = rule.isPrivate,
            memberUids = people,
        )
        if (id == 0L) return false
        recordCycle(rule.id, n)
        return true
    }

    private suspend fun activeMembers(uids: Set<String>): Set<String> {
        if (uids.isEmpty()) return emptySet()
        return db.familyAllocationDao().getPeople().filter { it.active && it.uid in uids }.mapTo(HashSet()) { it.uid }
    }

    /** RECORDED for a cycle that got a transaction. No History version: the transaction create is the only one (row 243). */
    private suspend fun recordCycle(ruleId: Long, n: Int) {
        val now = clock.millis()
        val existing = dao.getCycle(ruleId, n)
        when {
            existing == null -> dao.insertCycle(
                RecurringCycleEntity(ruleId = ruleId, cycle = n, state = CycleState.RECORDED, createdAt = now, updatedAt = now),
            )
            existing.state != CycleState.RECORDED -> dao.updateCycle(existing.copy(state = CycleState.RECORDED, updatedAt = now))
        }
    }

    /** Sets cycle [n]'s stored state (null = no record) with History. */
    private suspend fun writeCycleState(rule: RecurringRuleEntity, n: Int, state: CycleState?) {
        val existing = dao.getCycle(rule.id, n)
        val now = clock.millis()
        when {
            state == null -> existing?.let { e ->
                write(writer.change(RepeatingHistoryTypes.CYCLE, e.uid, rule.isPrivate, "DELETE", e, deleted = true) {
                    dao.deleteCycle(e.id)
                })
            }
            existing == null -> {
                val entity = RecurringCycleEntity(ruleId = rule.id, cycle = n, state = state, createdAt = now, updatedAt = now)
                write(writer.change(RepeatingHistoryTypes.CYCLE, entity.uid, rule.isPrivate, "ADD", entity) {
                    dao.insertCycle(entity)
                })
            }
            existing.state != state -> {
                val updated = existing.copy(state = state, updatedAt = now)
                write(writer.change(RepeatingHistoryTypes.CYCLE, updated.uid, rule.isPrivate, "EDIT", updated) {
                    dao.updateCycle(updated)
                })
            }
        }
    }

    /** Makes the rule's people [desired], with History per added or removed person (per rule, not per version, D3.5). */
    private suspend fun applyMembers(rule: RecurringRuleEntity, desired: Set<String>) {
        val existing = dao.getMembers(rule.uid)
        for (m in existing.filter { it.personUid !in desired }) {
            write(writer.change(RepeatingHistoryTypes.MEMBER, m.uid, m.isPrivate, "DELETE", m, deleted = true) {
                dao.deleteMember(m.id)
            })
        }
        val have = existing.mapTo(HashSet()) { it.personUid }
        for (uid in desired.filter { it !in have }.sorted()) {
            val entity = RecurringRuleMemberEntity(ruleUid = rule.uid, personUid = uid, isPrivate = rule.isPrivate)
            write(writer.change(RepeatingHistoryTypes.MEMBER, entity.uid, entity.isPrivate, "ADD", entity) {
                dao.insertMember(entity)
            })
        }
    }

    private suspend fun requireMembers(uids: Set<String>, type: TransactionType, alreadyAssigned: Set<String>) {
        if (uids.isEmpty()) return
        if (type != TransactionType.EXPENSE) throw IntegrityException("Only repeating expenses can be for family members.")
        val people = db.familyAllocationDao().getPeople().associateBy { it.uid }
        for (uid in uids) {
            val person = people[uid]
            if (person == null || (!person.active && uid !in alreadyAssigned)) {
                throw IntegrityException("Choose active family members.")
            }
        }
    }

    private suspend fun write(change: VersionedChange): Boolean {
        val result = writer.apply(change)
        result.requireAccepted()
        return result == WriteResult.APPLIED
    }

    private suspend fun requireRule(id: Long): RecurringRuleEntity =
        dao.getByIdInSpace(id, privateSpace) ?: throw IntegrityException("This repeating transaction no longer exists")

    private suspend fun requireFacts(rule: RecurringRuleEntity, pending: Map<String, Set<Int>>): RuleFacts =
        loadFacts(rule, pending[rule.uid].orEmpty()) ?: throw IntegrityException("This repeating transaction no longer exists")

    private suspend fun loadFacts(rule: RecurringRuleEntity, pending: Set<Int>): RuleFacts? = buildFacts(
        rule = rule,
        versions = dao.getVersions(rule.id),
        cycles = dao.getCycles(rule.id),
        pauses = dao.getPauses(rule.id),
        members = dao.getMembers(rule.uid),
        links = db.transactionDao().getRecurringLinksForRuleInSpace(rule.id, rule.isPrivate),
        pending = pending,
    )

    private suspend fun liveFacts(pending: Map<String, Set<Int>>): List<RuleFacts> =
        dao.getLiveInSpace(privateSpace).mapNotNull { loadFacts(it, pending[it.uid].orEmpty()) }

    private fun factsFlow(privateSpace: Boolean): Flow<List<RuleFacts>> {
        val head = combine(
            dao.observeAllInSpace(privateSpace),
            dao.observeVersionsInSpace(privateSpace),
            dao.observeCyclesInSpace(privateSpace),
        ) { rules, versions, cycles -> Triple(rules, versions, cycles) }
        val tail = combine(
            dao.observePausesInSpace(privateSpace),
            dao.observeMembersInSpace(privateSpace),
            db.transactionDao().observeRecurringLinksInSpace(privateSpace),
        ) { pauses, members, links -> Triple(pauses, members, links) }
        val pendingFlow: Flow<Map<String, Set<Int>>> =
            if (privateSpace) flowOf(emptyMap()) else db.entityVersionDao().observePendingShared().map { parsePending(it) }
        return combine(head, tail, pendingFlow) { (rules, versions, cycles), (pauses, members, links), pending ->
            val versionsByRule = versions.groupBy { it.ruleId }
            val cyclesByRule = cycles.groupBy { it.ruleId }
            val pausesByRule = pauses.groupBy { it.ruleId }
            val membersByRule = members.groupBy { it.ruleUid }
            val linksByRule = links.groupBy { it.recurringId }
            rules.mapNotNull { rule ->
                buildFacts(
                    rule = rule,
                    versions = versionsByRule[rule.id].orEmpty(),
                    cycles = cyclesByRule[rule.id].orEmpty(),
                    pauses = pausesByRule[rule.id].orEmpty(),
                    members = membersByRule[rule.uid].orEmpty(),
                    links = linksByRule[rule.id].orEmpty(),
                    pending = pending[rule.uid].orEmpty(),
                )
            }
        }
    }

    private fun buildFacts(
        rule: RecurringRuleEntity,
        versions: List<RecurringRuleVersionEntity>,
        cycles: List<RecurringCycleEntity>,
        pauses: List<RecurringPauseEntity>,
        members: List<RecurringRuleMemberEntity>,
        links: List<RecurringLinkRow>,
        pending: Set<Int>,
    ): RuleFacts? {
        if (versions.isEmpty()) return null
        fun link(row: RecurringLinkRow) = LinkedTxn(row.id, FloatingTime.fromStored(row.occurredAt).toLocalDate(), row.amount)
        return RuleFacts(
            ruleId = rule.id,
            isPrivate = rule.isPrivate,
            mode = rule.executionMode,
            trackedFrom = rule.trackedFromCycle,
            endCycle = rule.endCycle,
            versions = versions.sortedBy { it.effectiveFromCycle }.map { it.toFacts() },
            pauses = pauses.sortedWith(compareBy({ it.fromCycle }, { it.id })).map {
                PauseFacts(it.fromCycle, it.toCycle, it.pausedAt, it.resumedAt)
            },
            records = cycles.associate { it.cycle to it.state },
            linked = links.filter { it.recurringCycle != null }.associate { it.recurringCycle!! to link(it) },
            pendingRaises = pending,
            legacyLinked = links.filter { it.recurringCycle == null }.map(::link),
            memberUids = members.mapTo(HashSet()) { it.personUid },
        )
    }

    /** Cycles whose raised transaction waits for Admin approval, by rule uid (shared space only; read outside a transaction). */
    private suspend fun pendingByRuleUid(): Map<String, Set<Int>> =
        if (privateSpace) emptyMap() else parsePending(db.entityVersionDao().observePendingShared().first())

    private fun parsePending(rows: List<EntityVersionEntity>): Map<String, Set<Int>> {
        val result = HashMap<String, MutableSet<Int>>()
        for (row in rows) {
            if (row.entityType != "transaction" || row.deleted) continue
            val snapshot = runCatching {
                snapshotJson.decodeFromString(TransactionSnapshot.serializer(), row.snapshot)
            }.getOrNull() ?: continue
            val ruleUid = snapshot.recurringUid ?: continue
            val cycle = snapshot.recurringCycle ?: continue
            result.getOrPut(ruleUid) { HashSet() } += cycle
        }
        return result
    }

    /**
     * Validates one version of a rule like a transaction (guardrail 9) and returns it normalised (trimmed text,
     * fields of the other types cleared). [keepAccountIds] and [keepCategoryId] are what the rule already uses: they
     * stay allowed so an edit can keep an account archived, or a category made inactive, after the rule was made.
     * [chosenPaymentType] is the card payment type this save sets; it is refused where none is allowed, while one only
     * carried over from the version before is cleared there.
     */
    private suspend fun validateVersion(
        v: VersionFacts,
        keepAccountIds: Set<Long>,
        keepCategoryId: Long?,
        chosenPaymentType: CardPaymentType? = null,
    ): VersionFacts {
        if (v.reminderDays != null && v.reminderDays !in REMINDER_DAY_CHOICES) {
            throw IntegrityException("Choose when to be reminded.")
        }
        if (v.interval !in 1..366) throw IntegrityException("Invalid repeat interval")
        when (v.amountMode) {
            AmountMode.FIXED -> requireAmount(v.amount ?: throw IntegrityException("Amount must be greater than zero"))
            AmountMode.VARIABLE -> {
                v.amount?.let { requireAmount(it) }
                if (v.isRefund) throw IntegrityException("A refund can't have a variable amount")
            }
        }
        if (v.note.length > 500 || v.payee.length > 100) throw IntegrityException("Note or payee is too long")
        v.billOffsetDays?.let { offset ->
            if (v.type == TransactionType.INCOME) throw IntegrityException("Income has no bill date")
            if (offset < 0 || offset > CycleSchedule.maxBillOffsetDays(v.frequency, v.interval)) {
                throw IntegrityException("The bill date must be earlier than the repeat period")
            }
        }
        val source = db.accountDao().getByIdInSpace(v.accountId, privateSpace)
            ?: throw IntegrityException("Account not found")
        if (source.archived && v.accountId !in keepAccountIds) throw IntegrityException("This account is archived")
        if (v.type != TransactionType.TRANSFER && source.type == AccountType.INVESTMENT) {
            throw IntegrityException("Use a transfer to add or withdraw investment money.")
        }
        return when (v.type) {
            TransactionType.TRANSFER -> {
                val to = v.toAccountId ?: throw IntegrityException("Destination account is required")
                if (to == v.accountId) throw IntegrityException("Source and destination must be different")
                val destination = db.accountDao().getByIdInSpace(to, privateSpace)
                    ?: throw IntegrityException("Destination account not found")
                if (destination.archived && to !in keepAccountIds) throw IntegrityException("This account is archived")
                val takesPaymentType =
                    v.amountMode == AmountMode.VARIABLE && destination.type == AccountType.CREDIT_CARD
                if (!takesPaymentType && chosenPaymentType != null) throw IntegrityException(PAYMENT_TYPE_NOT_ALLOWED)
                v.copy(
                    categoryId = null, isRefund = false, note = v.note.trim(), payee = v.payee.trim(),
                    cardPaymentType = if (takesPaymentType) v.cardPaymentType else null,
                )
            }
            TransactionType.INCOME, TransactionType.EXPENSE -> {
                if (chosenPaymentType != null) throw IntegrityException(PAYMENT_TYPE_NOT_ALLOWED)
                val categoryId = v.categoryId ?: throw IntegrityException("Category is required")
                val category = db.categoryDao().getById(categoryId) ?: throw IntegrityException("Category not found")
                val expected = if (v.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                if (category.kind != expected) throw IntegrityException("Category does not match the transaction type")
                val retired = !category.active ||
                    category.parentId?.let { db.categoryDao().getById(it)?.active == false } == true
                if (retired && categoryId != keepCategoryId) throw IntegrityException("This category is no longer used")
                v.copy(
                    toAccountId = null,
                    cardPaymentType = null,
                    isRefund = v.type == TransactionType.EXPENSE && v.isRefund,
                    note = v.note.trim(),
                    payee = v.payee.trim(),
                )
            }
        }
    }

    private fun requireAmount(amount: Long) {
        if (amount <= 0) throw IntegrityException("Amount must be greater than zero")
        if (amount > Money.MAX_AMOUNT) throw IntegrityException("Amount is too large")
    }

    private fun VersionFacts.toEntity(ruleId: Long, now: Long) = RecurringRuleVersionEntity(
        ruleId = ruleId,
        effectiveFromCycle = effectiveFrom,
        anchorCycle = anchorCycle,
        type = type,
        amountMode = amountMode,
        amount = amount,
        accountId = accountId,
        toAccountId = toAccountId,
        categoryId = categoryId,
        isRefund = isRefund,
        note = note,
        payee = payee,
        frequency = frequency,
        interval = interval,
        startAt = FloatingTime.toStored(startAt),
        billOffsetDays = billOffsetDays,
        createdAt = now,
        cardPaymentType = cardPaymentType,
        reminderDays = reminderDays,
    )

    private companion object {
        /** Days before the bill and due dates a reminder can be set for. */
        val REMINDER_DAY_CHOICES = setOf(0, 1, 3, 7)
        const val PAYMENT_TYPE_NOT_ALLOWED = "The payment type is only for a card payment that changes each time."
        val dayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)
        val monthFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    }
}

private fun RecurringRuleVersionEntity.toFacts() = VersionFacts(
    effectiveFrom = effectiveFromCycle,
    anchorCycle = anchorCycle,
    startAt = FloatingTime.fromStored(startAt),
    frequency = frequency,
    interval = interval,
    billOffsetDays = billOffsetDays,
    type = type,
    amountMode = amountMode,
    amount = amount,
    accountId = accountId,
    toAccountId = toAccountId,
    categoryId = categoryId,
    isRefund = isRefund,
    payee = payee,
    note = note,
    cardPaymentType = cardPaymentType,
    reminderDays = reminderDays,
)

/** An undone skip of a deleted rule is refused, directly and at approval. */
internal const val SKIP_STAYS_AFTER_DELETE = "This repeating transaction was deleted, so a skipped date stays skipped."

/**
 * After a rule's versions changed: cancels each waiting snooze of the cycles from [fromCycle] on whose reminder was
 * turned off, or whose due date moved from on or after the snoozed day to before it. [before] and [after] are all the
 * rule's versions around the write. Call inside the transaction of the write; nothing is deleted.
 */
internal suspend fun cancelOutdatedSnoozes(
    dao: ReminderDao,
    ruleId: Long,
    before: List<RecurringRuleVersionEntity>,
    after: List<RecurringRuleVersionEntity>,
    fromCycle: Int,
    now: Long,
) {
    if (before.isEmpty() || after.isEmpty()) return
    fun schedule(versions: List<RecurringRuleVersionEntity>) =
        RuleFacts(ruleId = ruleId, versions = versions.sortedBy { it.effectiveFromCycle }.map { it.toFacts() })
    val old = schedule(before)
    val new = schedule(after)
    for (row in dao.getSnoozedFrom(ruleId, fromCycle)) {
        val fireOn = FloatingTime.fromStored(row.fireOn).toLocalDate()
        val turnedOff = CycleSchedule.versionFor(old, row.cycle).reminderDays != null &&
            CycleSchedule.versionFor(new, row.cycle).reminderDays == null
        val pastNewDue = fireOn.isAfter(CycleSchedule.due(new, row.cycle)) &&
            !fireOn.isAfter(CycleSchedule.due(old, row.cycle))
        if (turnedOff || pastNewDue) dao.update(row.copy(state = "CANCELLED", updatedAt = now))
    }
}

/** Approved bill lines, for item price trends. */
@Singleton
class PurchaseRepository @Inject constructor(
    private val db: AppDatabase,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) {
    fun observePurchasedLines(): Flow<List<PurchasedLine>> =
        spaceProvider.current.flatMapLatest { db.billDao().observePurchasedLinesInSpace(it == Space.PRIVATE) }
            .map { rows ->
                rows.map {
                    PurchasedLine(
                        it.description, it.amount, FloatingTime.fromStored(it.billDate).toLocalDate(), it.merchant,
                        quantityMilli = it.quantityMilli, unit = it.unit,
                        source = when {
                            it.billId != null -> PurchaseSource.Bill(it.billId)
                            it.transactionId != null -> PurchaseSource.Expense(it.transactionId)
                            else -> null
                        },
                    )
                }
            }
}

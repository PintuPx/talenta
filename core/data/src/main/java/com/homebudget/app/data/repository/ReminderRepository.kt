package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.backup.REMINDERS_NOT_BEFORE_KEY
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.ReminderOccurrenceEntity
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.db.toStoredLocalDate
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.AutoPostDecision
import com.homebudget.app.domain.recurring.AutoPostPlan
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.CycleStatusRules
import com.homebudget.app.domain.recurring.DueReminder
import com.homebudget.app.domain.recurring.REMINDER_TIME
import com.homebudget.app.domain.recurring.ReminderKind
import com.homebudget.app.domain.recurring.ReminderRecord
import com.homebudget.app.domain.recurring.ReminderRules
import com.homebudget.app.domain.recurring.ReminderState
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.SnoozeOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One reminder to show now. It carries no amount. The name is [payee], else [note], else [categoryName] (the app's
 * repeating-entry name); for a private entry ([isPrivate]) none of them may be shown.
 * [overdue]: Overdue, or Late for income. [addsOnOpen]: Automatically add will add the entry when the app is opened.
 */
data class ReminderNotice(
    val ruleId: Long,
    val cycle: Int,
    val kind: ReminderKind,
    val isPrivate: Boolean,
    val type: TransactionType,
    val payee: String,
    val note: String,
    val categoryName: String?,
    val due: LocalDate,
    val billDate: LocalDate?,
    val overdue: Boolean,
    val addsOnOpen: Boolean,
)

/** What the cycle details show: the Snooze choices (empty = none offered) and the date of a waiting snooze. */
data class CycleReminder(val options: List<SnoozeOption> = emptyList(), val snoozedUntil: LocalDate? = null)

/**
 * Delivery and snooze of repeating-entry reminders. It writes only `reminder_occurrences`, the records of this phone:
 * no History entry, no approval, and never a transaction or a cycle state.
 */
@Singleton
class ReminderRepository @Inject constructor(
    private val db: AppDatabase,
    private val recurring: RecurringRepository,
    private val settings: SettingsRepository,
    private val monthLocks: MonthLockRepository,
    private val clock: Clock,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) {
    private val dao = db.reminderDao()
    private val checking = Mutex()

    /**
     * The reminders of both spaces to show at [now], each recorded as delivered before it is returned, so none is
     * returned twice. Then moves "checked up to" to [now], unless a reminder could not be recorded: a later check
     * tries that one again. Without [notificationsAllowed] nothing is recorded or returned. Don't cancel it: what is
     * recorded must also be shown.
     */
    suspend fun checkAndDeliver(now: ZonedDateTime, notificationsAllowed: Boolean): List<ReminderNotice> = checking.withLock {
        val notices = mutableListOf<ReminderNotice>()
        val complete = !notificationsAllowed || deliver(now, notices)
        // If this can't be saved the notices are still shown; their records keep them from coming again.
        if (complete) succeeds { settings.setRemindersCheckedUpTo(now.toInstant()) }
        notices
    }

    /** When to wake up next, strictly after [now]; null when nothing is waiting. */
    suspend fun nextFire(now: ZonedDateTime): ZonedDateTime? {
        val rules = recurring.reminderRules(recurring.reminderPendingRaises())
        return ReminderRules.nextFire(rules, dao.getAll().mapNotNull { it.toRecord() }, now)
    }

    /** Emits once at the start and after each write that can move, end or restore a reminder. It carries no data. */
    fun observeChanges(): Flow<Unit> = db.invalidationTracker.createFlow(
        "recurring_rules", "recurring_rule_versions", "recurring_cycles", "recurring_pauses", "transactions",
        "entity_versions", "reminder_occurrences", "sync_state", "categories",
    ).map { }

    /**
     * False once a shown reminder of the cycle is out of date: paid, skipped, paused, deleted, replaced, or shown with
     * its name ([shownAsPrivate] false) while the entry is private now.
     */
    suspend fun stillApplies(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate): Boolean {
        val rule = recurring.reminderRule(ruleId, recurring.reminderPendingRaises()) ?: return false
        if (rule.isPrivate && !shownAsPrivate) return false
        return ReminderRules.mayRemind(rule, cycle, today)
    }

    /**
     * What a reminder of the cycle shown with its name would say now; null when it no longer applies, none was
     * delivered, or it was shown with the general words ([shownAsPrivate]), which never change.
     */
    suspend fun currentNotice(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate): ReminderNotice? {
        if (shownAsPrivate) return null
        val rule = recurring.reminderRule(ruleId, recurring.reminderPendingRaises()) ?: return null
        if (rule.isPrivate || !ReminderRules.mayRemind(rule, cycle, today)) return null
        val shown = dao.getForCycle(ruleId, cycle).shown()?.toRecord() ?: return null
        return notice(rule, DueReminder(ruleId, cycle, shown.kind, shown.fireOn), today, closedMonths())
    }

    /**
     * Puts off the reminder of cycle [cycle] of rule [ruleId] (current space) from [today]: the due-date record when
     * it was shown, else the bill-date one. Another waiting snooze of the cycle is cancelled, so one reminder follows.
     */
    suspend fun snooze(ruleId: Long, cycle: Int, option: SnoozeOption, today: LocalDate) {
        val pending = recurring.reminderPendingRaises()
        db.withTransaction {
            val privateSpace = spaceProvider.current.value == Space.PRIVATE
            val rule = recurring.reminderRule(ruleId, pending)?.takeIf { it.isPrivate == privateSpace }
                ?: throw IntegrityException("This repeating transaction no longer exists")
            val rows = dao.getForCycleInSpace(ruleId, cycle, privateSpace)
            val shown = rows.shown() ?: throw IntegrityException("Snooze is offered after a reminder of this item.")
            if (option !in options(rule, cycle, today)) throw IntegrityException("Choose another time to be reminded.")
            val now = clock.millis()
            dao.update(
                shown.copy(state = ReminderState.SNOOZED.name, fireOn = today.plusDays(option.days).toStoredDay(), updatedAt = now),
            )
            for (other in rows) {
                if (other.id != shown.id && other.state == ReminderState.SNOOZED.name) {
                    dao.update(other.copy(state = ReminderState.CANCELLED.name, updatedAt = now))
                }
            }
        }
    }

    /** The snoozes of [space] that are still to come: not passed, and of a cycle that may still remind on [today]. */
    fun observeSnoozed(space: Space, today: LocalDate): Flow<List<ReminderRecord>> =
        combine(
            recurring.observeCalendar(space, today, today, today),
            dao.observeInSpace(space == Space.PRIVATE),
            settings.observeRemindersCheckedUpTo(),
        ) { rules, rows, checkedUpTo -> waiting(rules, rows, checkedUpTo, today) }.distinctUntilChanged()

    /** The Snooze part of the details of cycle [cycle] of rule [ruleId] in the current space. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeCycleReminder(ruleId: Long, cycle: Int, today: LocalDate): Flow<CycleReminder> =
        spaceProvider.current.flatMapLatest { space ->
            combine(
                recurring.observeCalendar(space, today, today, today),
                dao.observeInSpace(space == Space.PRIVATE),
                settings.observeRemindersCheckedUpTo(),
            ) { rules, rows, checkedUpTo ->
                val rule = rules.firstOrNull { it.ruleId == ruleId } ?: return@combine CycleReminder()
                val own = rows.filter { it.ruleId == ruleId && it.cycle == cycle }
                CycleReminder(
                    options = if (own.shown() == null) emptyList() else options(rule, cycle, today),
                    snoozedUntil = waiting(rules, own, checkedUpTo, today).minOfOrNull { it.fireOn },
                )
            }
        }.distinctUntilChanged()

    /** Adds what was recorded to [notices]; false when a reminder failed. One failure doesn't hold up the others. */
    private suspend fun deliver(now: ZonedDateTime, notices: MutableList<ReminderNotice>): Boolean {
        // Never checked: nothing before now is sent.
        val checkedUpTo = settings.remindersCheckedUpTo() ?: return true
        val pending = recurring.reminderPendingRaises()
        val due = ReminderRules.dueNow(
            recurring.reminderRules(pending), dao.getAll().mapNotNull { it.toRecord() }, checkedUpTo, restoredAt(), now,
        )
        if (due.isEmpty()) return true
        val closed = closedMonths()
        var complete = true
        for (reminder in due) {
            val recorded = succeeds { db.withTransaction { record(reminder, now, pending, closed) }?.let(notices::add) }
            if (!recorded) complete = false
        }
        return complete
    }

    private suspend fun closedMonths(): Set<YearMonth> =
        monthLocks.observeLocks().first().mapTo(HashSet()) { it.month }

    private suspend fun succeeds(step: suspend () -> Unit): Boolean = try {
        step()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false // Nothing is logged.
    }

    /** Checks [reminder] again and writes DELIVERED, in the caller's transaction; null when it may no longer be shown. */
    private suspend fun record(
        reminder: DueReminder,
        now: ZonedDateTime,
        pending: Map<String, Set<Int>>,
        closed: Set<YearMonth>,
    ): ReminderNotice? {
        val today = now.toLocalDate()
        val fire = today.atTime(REMINDER_TIME).atZone(now.zone).toInstant()
        restoredAt()?.let { if (!fire.isAfter(it)) return null }
        val rule = recurring.reminderRule(reminder.ruleId, pending) ?: return null
        val n = reminder.cycle
        if (!ReminderRules.mayRemind(rule, n, today)) return null
        val rows = dao.getForCycle(rule.ruleId, n)
        val row = rows.firstOrNull { it.kind == reminder.kind.name }
        val allowed = if (row == null) {
            !rule.deleted && ReminderRules.plannedOn(rule, n, reminder.kind) == today
        } else {
            row.state == ReminderState.SNOOZED.name && row.fireOn == today.toStoredDay()
        }
        if (!allowed) return null

        val at = clock.millis()
        val day = today.toStoredDay()
        if (row == null) {
            dao.insert(
                ReminderOccurrenceEntity(
                    ruleId = rule.ruleId, cycle = n, kind = reminder.kind.name, state = ReminderState.DELIVERED.name,
                    fireOn = day, deliveredOn = day, createdAt = at, updatedAt = at,
                ),
            )
        } else {
            dao.update(row.copy(state = ReminderState.DELIVERED.name, deliveredOn = day, updatedAt = at))
        }
        if (reminder.kind == ReminderKind.DUE_DATE) {
            // A bill reminder snoozed to today is covered by this one.
            rows.filter {
                it.kind == ReminderKind.BILL_DATE.name && it.state == ReminderState.SNOOZED.name && it.fireOn == day
            }.forEach { dao.update(it.copy(state = ReminderState.CANCELLED.name, updatedAt = at)) }
        }
        return notice(rule, reminder, today, closed)
    }

    private suspend fun notice(rule: RuleFacts, reminder: DueReminder, today: LocalDate, closed: Set<YearMonth>): ReminderNotice {
        val n = reminder.cycle
        val version = CycleSchedule.versionFor(rule, n)
        val due = CycleSchedule.due(rule, n)
        val status = CycleStatusRules.cycleStatus(rule, n, today)
        // Private entries are posted only in Private mode, so no promise is made for them.
        val addsOnOpen = !rule.isPrivate && due == today && version.amountMode == AmountMode.FIXED &&
            AutoPostPlan.autoPostPlan(listOf(rule), today, closed).any { it is AutoPostDecision.Post && it.cycle == n }
        return ReminderNotice(
            ruleId = rule.ruleId,
            cycle = n,
            kind = reminder.kind,
            isPrivate = rule.isPrivate,
            type = version.type,
            payee = version.payee,
            note = version.note,
            categoryName = version.categoryId?.let { db.categoryDao().getById(it)?.name },
            due = due,
            billDate = CycleSchedule.billDate(rule, n),
            overdue = status == CycleStatus.OVERDUE || status == CycleStatus.LATE,
            addsOnOpen = addsOnOpen,
        )
    }

    private suspend fun restoredAt(): Instant? =
        db.syncStateDao().get(REMINDERS_NOT_BEFORE_KEY)?.value?.toLongOrNull()?.let(Instant::ofEpochMilli)

    private fun options(rule: RuleFacts, cycle: Int, today: LocalDate): List<SnoozeOption> {
        if (!ReminderRules.mayRemind(rule, cycle, today)) return emptyList()
        return ReminderRules.snoozeOptions(
            CycleStatusRules.cycleStatus(rule, cycle, today), CycleSchedule.due(rule, cycle), today,
        )
    }

    /** The record Snooze changes: the due-date one when it was shown, else the bill-date one; null when none was. */
    private fun List<ReminderOccurrenceEntity>.shown(): ReminderOccurrenceEntity? {
        val delivered = filter { it.deliveredOn != null }
        return delivered.firstOrNull { it.kind == ReminderKind.DUE_DATE.name }
            ?: delivered.firstOrNull { it.kind == ReminderKind.BILL_DATE.name }
    }

    private fun waiting(
        rules: List<RuleFacts>,
        rows: List<ReminderOccurrenceEntity>,
        checkedUpTo: Instant?,
        today: LocalDate,
    ): List<ReminderRecord> {
        val byId = rules.associateBy { it.ruleId }
        return rows.mapNotNull { it.toRecord() }.filter { record ->
            val rule = byId[record.ruleId]
            record.state == ReminderState.SNOOZED && !record.fireOn.isBefore(today) &&
                (checkedUpTo == null || record.fireOn.atTime(REMINDER_TIME).atZone(clock.zone).toInstant().isAfter(checkedUpTo)) &&
                rule != null && ReminderRules.mayRemind(rule, record.cycle, today)
        }
    }

    private fun ReminderOccurrenceEntity.toRecord(): ReminderRecord? {
        return ReminderRecord(
            ruleId = ruleId,
            cycle = cycle,
            kind = ReminderKind.entries.firstOrNull { it.name == kind } ?: return null,
            state = ReminderState.entries.firstOrNull { it.name == state } ?: return null,
            fireOn = fireOn.toStoredLocalDate(),
            deliveredOn = deliveredOn?.toStoredLocalDate(),
        )
    }
}

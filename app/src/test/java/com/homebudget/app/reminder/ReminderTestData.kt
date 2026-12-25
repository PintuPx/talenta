package com.homebudget.app.reminder

import com.homebudget.app.data.repository.ReminderNotice
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.ReminderKind
import kotlinx.coroutines.CompletableDeferred
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

internal val DUE: LocalDate = LocalDate.of(2027, 1, 5)

internal fun notice(
    ruleId: Long = 1,
    cycle: Int = 0,
    kind: ReminderKind = ReminderKind.DUE_DATE,
    isPrivate: Boolean = false,
    type: TransactionType = TransactionType.EXPENSE,
    payee: String = "Rent",
    due: LocalDate = DUE,
    billDate: LocalDate? = null,
    overdue: Boolean = false,
    addsOnOpen: Boolean = false,
) = ReminderNotice(
    ruleId = ruleId,
    cycle = cycle,
    kind = kind,
    isPrivate = isPrivate,
    type = type,
    payee = payee,
    note = "",
    categoryName = null,
    due = due,
    billDate = billDate,
    overdue = overdue,
    addsOnOpen = addsOnOpen,
)

/** Records what the platform asked for. */
internal class FakeReminderSource(
    var due: List<ReminderNotice> = emptyList(),
    var next: ZonedDateTime? = null,
    var checkedAt: Instant? = null,
    var failure: Exception? = null,
    var gate: CompletableDeferred<Unit>? = null,
    var current: ReminderNotice? = null,
) : ReminderSource {
    val checks = mutableListOf<Boolean>()
    val nextAskedFrom = mutableListOf<ZonedDateTime>()

    override suspend fun checkAndDeliver(now: ZonedDateTime, notificationsAllowed: Boolean): List<ReminderNotice> {
        checks += notificationsAllowed
        gate?.await()
        failure?.let { throw it }
        return if (notificationsAllowed) due else emptyList()
    }

    override suspend fun nextFire(now: ZonedDateTime): ZonedDateTime? {
        nextAskedFrom += now
        return next
    }

    override suspend fun checkedUpTo() = checkedAt

    override suspend fun stillApplies(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate) = true

    override suspend fun currentNotice(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate) = current
}

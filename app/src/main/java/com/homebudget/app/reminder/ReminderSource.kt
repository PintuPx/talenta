package com.homebudget.app.reminder

import com.homebudget.app.data.repository.ReminderNotice
import com.homebudget.app.data.repository.ReminderRepository
import com.homebudget.app.data.settings.SettingsRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import javax.inject.Inject

/** What the reminder platform needs from [ReminderRepository]; tests give a fake. */
interface ReminderSource {
    suspend fun checkAndDeliver(now: ZonedDateTime, notificationsAllowed: Boolean): List<ReminderNotice>

    suspend fun nextFire(now: ZonedDateTime): ZonedDateTime?

    /** The time of the last check; null = never checked. */
    suspend fun checkedUpTo(): Instant?

    suspend fun stillApplies(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate): Boolean

    /** What a shown reminder would say now; null = leave it as it is. */
    suspend fun currentNotice(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate): ReminderNotice? =
        null
}

class RepositoryReminderSource @Inject constructor(
    private val repository: ReminderRepository,
    private val settings: SettingsRepository,
) : ReminderSource {
    override suspend fun checkAndDeliver(now: ZonedDateTime, notificationsAllowed: Boolean) =
        repository.checkAndDeliver(now, notificationsAllowed)

    override suspend fun nextFire(now: ZonedDateTime) = repository.nextFire(now)

    override suspend fun checkedUpTo() = settings.remindersCheckedUpTo()

    override suspend fun stillApplies(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate) =
        repository.stillApplies(ruleId, cycle, shownAsPrivate, today)

    override suspend fun currentNotice(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate) =
        repository.currentNotice(ruleId, cycle, shownAsPrivate, today)
}

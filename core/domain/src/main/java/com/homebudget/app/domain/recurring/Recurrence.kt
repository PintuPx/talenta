package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.Frequency
import java.time.LocalDateTime

/** The repeat choices offered in the app. Each maps to a frequency and interval. */
enum class RepeatOption(val label: String, val frequency: Frequency, val interval: Int) {
    DAILY("Every day", Frequency.DAILY, 1),
    WEEKLY("Every week", Frequency.WEEKLY, 1),
    BIWEEKLY("Every 2 weeks", Frequency.WEEKLY, 2),
    MONTHLY("Every month", Frequency.MONTHLY, 1),
    BIMONTHLY("Every 2 months", Frequency.MONTHLY, 2),
    QUARTERLY("Every 3 months", Frequency.MONTHLY, 3),
    YEARLY("Every year", Frequency.YEARLY, 1),
    ;

    companion object {
        fun of(frequency: Frequency, interval: Int): RepeatOption? =
            entries.firstOrNull { it.frequency == frequency && it.interval == interval }

        /** "Every month", or a generic label for an interval the app does not offer (e.g. from a backup). */
        fun label(frequency: Frequency, interval: Int): String = of(frequency, interval)?.label ?: run {
            val unit = when (frequency) {
                Frequency.DAILY -> "days"
                Frequency.WEEKLY -> "weeks"
                Frequency.MONTHLY -> "months"
                Frequency.YEARLY -> "years"
            }
            "Every $interval $unit"
        }
    }
}

object Recurrence {
    /** Date-time of occurrence [n] (0-based). Always counted from the start, so month ends never drift. */
    fun occurrence(startAt: LocalDateTime, frequency: Frequency, interval: Int, n: Int): LocalDateTime {
        require(interval >= 1) { "interval must be at least 1" }
        require(n >= 0) { "n must not be negative" }
        val steps = n.toLong() * interval
        return when (frequency) {
            Frequency.DAILY -> startAt.plusDays(steps)
            Frequency.WEEKLY -> startAt.plusWeeks(steps)
            Frequency.MONTHLY -> startAt.plusMonths(steps)
            Frequency.YEARLY -> startAt.plusYears(steps)
        }
    }
}

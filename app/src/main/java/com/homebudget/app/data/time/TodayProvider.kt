package com.homebudget.app.data.time

import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/**
 * Today's local date as a flow (row 233, § 4.3 of the batch 3 design): screens and rules that depend on the date
 * (Home, Reports, Month close, Budgets per day left, Accounts due dates, the repeating calendar, posting) read
 * [today] instead of calling `LocalDate.now()`, so they move to the new day after midnight without a restart.
 * A month the person picked on purpose stays picked.
 */
interface TodayProvider {
    /** Today's date in the injected Clock's zone. Emits only when the date changes. */
    val today: StateFlow<LocalDate>

    /** Reads the clock again now (app back in the foreground, time or time-zone change); emits only if the date changed. */
    fun tick()
}

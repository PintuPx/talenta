package com.homebudget.app.data.time

import com.homebudget.app.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's [TodayProvider] (bound in `di/AppModule.kt`): starts with `LocalDate.now(clock)`, ticks by itself at
 * the next local midnight (a delay in [scope]), and when [tick] is called (MainActivity's LifecycleStartEffect and
 * the time, time-zone and date change broadcasts while the app is started).
 * 0.5.0 Batch A, A7.1 (row 233).
 */
@Singleton
class ClockTodayProvider @Inject constructor(
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
) : TodayProvider {
    private val _today = MutableStateFlow(LocalDate.now(clock))
    override val today: StateFlow<LocalDate> = _today.asStateFlow()

    private var timer: Job? = null

    init {
        schedule()
    }

    override fun tick() {
        // A StateFlow drops an equal value, so this emits only when the date changed.
        _today.value = LocalDate.now(clock)
        schedule()
    }

    /** Waits for the next local midnight, then ticks (which schedules the one after). A tick from outside restarts the wait. */
    @Synchronized
    private fun schedule() {
        timer?.cancel()
        timer = scope.launch {
            delay(millisUntilNextMidnight())
            tick()
        }
    }

    private fun millisUntilNextMidnight(): Long {
        val now = ZonedDateTime.now(clock)
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(clock.zone)
        return Duration.between(now, midnight).toMillis().coerceAtLeast(1L)
    }
}

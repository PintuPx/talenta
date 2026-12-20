package com.homebudget.app.data.time

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ClockTodayProviderTest {
    /** A clock that runs with the test's virtual time, so a delay and the date move together. */
    private class SchedulerClock(
        private val scheduler: TestCoroutineScheduler,
        private val base: Instant,
        private val zone: ZoneId = ZoneOffset.UTC,
    ) : Clock() {
        private var offsetMillis = 0L
        fun jump(by: Duration) {
            offsetMillis += by.toMillis()
        }
        override fun getZone(): ZoneId = zone
        override fun withZone(zone: ZoneId): Clock = SchedulerClock(scheduler, base, zone)
        override fun instant(): Instant = base.plusMillis(scheduler.currentTime + offsetMillis)
    }

    @Test
    fun startsWithTodayFromTheClock() = runTest {
        val clock = SchedulerClock(testScheduler, Instant.parse("2026-11-20T10:00:00Z"))
        val provider = ClockTodayProvider(clock, backgroundScope)
        assertEquals(LocalDate.of(2026, 11, 20), provider.today.value)
    }

    @Test
    fun ticksByItselfAtMidnightAndOnTheFirstOfTheMonth() = runTest {
        val clock = SchedulerClock(testScheduler, Instant.parse("2026-11-30T23:59:00Z"))
        val provider = ClockTodayProvider(clock, backgroundScope)
        assertEquals(LocalDate.of(2026, 11, 30), provider.today.value)

        advanceTimeBy(59_000)
        runCurrent()
        assertEquals("one second before midnight", LocalDate.of(2026, 11, 30), provider.today.value)

        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(LocalDate.of(2026, 12, 1), provider.today.value)

        advanceTimeBy(Duration.ofHours(24).toMillis())
        runCurrent()
        assertEquals("the next midnight is scheduled too", LocalDate.of(2026, 12, 2), provider.today.value)
    }

    @Test
    fun tickReadsTheClockAgainAfterATimeChange() = runTest {
        val clock = SchedulerClock(testScheduler, Instant.parse("2026-11-20T10:00:00Z"))
        val provider = ClockTodayProvider(clock, backgroundScope)

        clock.jump(Duration.ofDays(3))
        assertEquals("not read until a tick", LocalDate.of(2026, 11, 20), provider.today.value)
        provider.tick()
        assertEquals(LocalDate.of(2026, 11, 23), provider.today.value)
    }

    @Test
    fun midnightTimerFollowsTheClockAfterATimeChange() = runTest {
        val clock = SchedulerClock(testScheduler, Instant.parse("2026-11-20T10:00:00Z"))
        val provider = ClockTodayProvider(clock, backgroundScope)

        // The user sets the clock to 23:00; after the tick the next midnight is an hour away, not 14 hours.
        clock.jump(Duration.ofHours(13))
        provider.tick()
        advanceTimeBy(Duration.ofMinutes(61).toMillis())
        runCurrent()
        assertEquals(LocalDate.of(2026, 11, 21), provider.today.value)
    }

    @Test
    fun tickWithoutADateChangeEmitsNothing() = runTest {
        val clock = SchedulerClock(testScheduler, Instant.parse("2026-11-20T10:00:00Z"))
        val provider = ClockTodayProvider(clock, backgroundScope)
        val seen = mutableListOf<LocalDate>()
        backgroundScope.launch { provider.today.collect { seen.add(it) } }
        runCurrent()
        provider.tick()
        provider.tick()
        runCurrent()
        assertEquals(listOf(LocalDate.of(2026, 11, 20)), seen)
    }
}

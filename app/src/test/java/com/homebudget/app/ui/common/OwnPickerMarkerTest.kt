package com.homebudget.app.ui.common

import com.homebudget.app.applyBackgroundPrivateRule
import com.homebudget.app.applyForegroundPrivateRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class OwnPickerMarkerTest {
    private val start = Instant.parse("2026-12-14T10:00:00Z")
    private val marker = OwnPickerMarker(Clock.fixed(start, ZoneOffset.UTC))
    private var turnedOff = 0
    private val turnOff: suspend () -> Unit = { turnedOff++ }

    private fun background() = runBlocking { applyBackgroundPrivateRule(marker, turnOff) }
    private fun foreground() = runBlocking { applyForegroundPrivateRule(marker, turnOff) }

    @Test
    fun aMarkerIsActiveOnlyWithinTwoMinutes() {
        assertFalse(marker.isActive(start))
        marker.open(start)
        assertTrue(marker.isActive(start))
        assertTrue(marker.isActive(start.plus(Duration.ofSeconds(119))))
        assertFalse(marker.isActive(start.plus(Duration.ofMinutes(2))))
    }

    @Test
    fun clearingRemovesTheMarker() {
        marker.open(start)
        marker.clear()
        assertFalse(marker.isActive(start))
    }

    @Test
    fun anOpenPickerKeepsPrivateModeWhenTheActivityStops() {
        marker.open()
        background()
        assertEquals(0, turnedOff)
    }

    @Test
    fun aRealBackgroundTurnsPrivateModeOff() {
        background()
        assertEquals(1, turnedOff)
    }

    @Test
    fun anExpiredMarkerTurnsPrivateModeOffOnStop() {
        marker.open(start.minus(Duration.ofMinutes(3)))
        background()
        assertEquals(1, turnedOff)
    }

    @Test
    fun anExpiredMarkerTurnsPrivateModeOffOnReturn() {
        marker.open(start.minus(Duration.ofMinutes(3)))
        foreground()
        assertEquals(1, turnedOff)
        assertFalse(marker.isActive())
    }

    @Test
    fun returningInTimeKeepsPrivateModeAndClearsTheMarker() {
        marker.open()
        foreground()
        assertEquals(0, turnedOff)
        assertFalse(marker.isActive())
    }

    @Test
    fun aScreenOffWhilePickerIsOpenTurnsPrivateModeOff() {
        marker.open()
        marker.onScreenOff()
        background()
        foreground()
        assertEquals(2, turnedOff)
    }

    @Test
    fun aNormalStartWithoutAPickerTurnsPrivateModeOff() {
        foreground()
        assertEquals(1, turnedOff)
    }
}

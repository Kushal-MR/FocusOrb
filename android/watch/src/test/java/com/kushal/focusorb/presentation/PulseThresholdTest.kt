package com.kushal.focusorb.presentation

import org.junit.Assert.assertEquals
import org.junit.Test

class PulseThresholdTest {
    private val minuteMs = 60_000L

    @Test
    fun freshSessionUsesFirstBoundary() {
        assertEquals(10 * minuteMs, firstPulseThresholdMs(0))
        assertEquals(10 * minuteMs, firstPulseThresholdMs(1))
        assertEquals(10 * minuteMs, firstPulseThresholdMs(10 * minuteMs - 1))
    }

    @Test
    fun exactBoundaryAdvancesToNextBoundary() {
        assertEquals(20 * minuteMs, firstPulseThresholdMs(10 * minuteMs))
    }

    @Test
    fun resumedSessionSkipsPassedBoundaries() {
        assertEquals(30 * minuteMs, firstPulseThresholdMs(25 * minuteMs))
    }

    @Test
    fun customIntervalUsesNextMultiple() {
        assertEquals(15L, firstPulseThresholdMs(elapsedMs = 10, intervalMs = 5))
    }
}

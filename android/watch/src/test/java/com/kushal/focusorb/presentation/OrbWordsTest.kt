package com.kushal.focusorb.presentation

import org.junit.Assert.assertEquals
import org.junit.Test

class OrbWordsTest {
    @Test fun theClockStartsFullAndEndsAtZero() {
        assertEquals("20:00", clock(20 * 60_000L))
        assertEquals("00:01", clock(1))
        assertEquals("00:00", clock(0))
        assertEquals("60:00", clock(60 * 60_000L))
    }

    @Test fun minutesNeverSayZeroBeforeTheEnd() {
        assertEquals("20 min", minutesLeft(20 * 60_000L))
        assertEquals("1 min", minutesLeft(500))
        assertEquals("0 min", minutesLeft(0))
    }

    @Test fun onlyWholeMinutesCountAsDone() {
        assertEquals(0, minutesDone(20, 19 * 60_000L + 1))
        assertEquals(10, minutesDone(20, 10 * 60_000L))
        assertEquals(19, minutesDone(20, 500))
    }
}

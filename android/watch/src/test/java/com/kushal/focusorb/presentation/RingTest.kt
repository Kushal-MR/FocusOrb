package com.kushal.focusorb.presentation

import org.junit.Assert.assertEquals
import org.junit.Test

class RingTest {
    @Test fun theRingReadsLikeAClock() {
        assertEquals(15f, Ring.minutesAt(0.4f, 0f), 0.01f)
        assertEquals(30f, Ring.minutesAt(0f, 0.4f), 0.01f)
        assertEquals(45f, Ring.minutesAt(-0.4f, 0f), 0.01f)
    }

    @Test fun timesComeInFivesAndStayInRange() {
        assertEquals(45, Ring.snap(46.9f))
        assertEquals(50, Ring.snap(47.6f))
        assertEquals(5, Ring.snap(-30f))
        assertEquals(60, Ring.snap(90f))
    }

    @Test fun passingTheTopNeverJumps() {
        assertEquals(4f, Ring.step(58f, 2f), 0.01f)
        assertEquals(-4f, Ring.step(2f, 58f), 0.01f)
        assertEquals(6f, Ring.step(40f, 46f), 0.01f)
        // Turned on past an hour it stays there, and past nothing it stays at five minutes.
        assertEquals(60, Ring.snap(Ring.landing(1f, now = 55)))
        assertEquals(5, Ring.snap(Ring.landing(59f, now = 20)))
        assertEquals(5, Ring.snap(Ring.landing(1f, now = 20)))
        assertEquals(60, Ring.snap(Ring.landing(59f, now = 55)))
    }

    @Test fun longerSessionsNeverGiveASmallerStar() {
        val sizes = (Ring.LEAST..Ring.MOST step Ring.STEP).map { SessionDuration(it).starSize.ordinal }
        assertEquals(sizes.sorted(), sizes)
        assertEquals(listOf(0, 1, 2, 3), Ring.USUAL.map { SessionDuration(it).starSize.ordinal })
    }
}

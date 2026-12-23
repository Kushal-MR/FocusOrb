package com.kushal.focusorb.ui

import com.kushal.focusorb.SessionHistoryStore.Entry
import com.kushal.focusorb.insights.FocusDay
import com.kushal.focusorb.insights.NightRule
import com.kushal.focusorb.insights.SleepSession
import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.ui.orb.nearestTurn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ScreenLogicTest {
    private val start = 1_000_000_000L
    private val minute = 60_000L
    private val expiry = start + 20 * minute + WATCH_GRACE_MS

    private fun entry(outcome: Outcome? = null, pausedAt: Long? = null, minutes: Int = 20) =
        Entry(start, minutes, outcome, 0, emptyMap(), pausedAt)

    @Test
    fun shortOrSplitSleepIsNotReportedAsMissing() {
        fun day(vararg hours: Pair<Double, Double>) = NightRule.calendar(hours.mapIndexed { i, (from, to) ->
            val at = { h: Double -> Instant.parse("2026-12-09T00:00:00Z").plusSeconds((h * 3600).toLong()) }
            SleepSession("$i", at(from), at(to), 0, 0)
        }, 1, LocalDate.parse("2026-12-09")).single()
        assertNull(shortSleepMinutes(null))
        assertNull(shortSleepMinutes(day()))
        assertNull(shortSleepMinutes(day(0.0 to 7.0)))
        assertEquals(150L, shortSleepMinutes(day(0.0 to 2.5)))
        assertEquals(300L, shortSleepMinutes(day(0.0 to 2.5, 4.5 to 7.0)))
    }

    @Test
    fun countdownLeavesOutTheGracePeriod() {
        val live = liveSession(entry(), start, expiry, start)!!
        assertEquals(20 * minute, live.remainingMs(start))
        assertEquals(0.5f, live.progress(start + 10 * minute), 0.001f)
        // During the grace period the session is over but the watch hasn't said so.
        assertEquals(0L, live.remainingMs(expiry - 1))
    }

    @Test
    fun pausedCountdownStandsStillThenIsForgotten() {
        val pausedAt = start + 5 * minute
        val live = liveSession(entry(pausedAt = pausedAt), start, expiry, pausedAt)!!
        assertEquals(15 * minute, live.remainingMs(pausedAt + 30 * minute))
        assertNull(liveSession(entry(pausedAt = pausedAt), start, expiry, pausedAt + 61 * minute))
    }

    @Test
    fun endedExpiredOrUnknownSessionsAreNotLive() {
        assertNull(liveSession(null, start, expiry, start))
        assertNull(liveSession(entry(Outcome.COMPLETED), start, expiry, start))
        assertNull(liveSession(entry(), start, expiry, expiry))
        assertNull(liveSession(entry(), start + 1, expiry, start))
        // An old watch app sends no length: live, but nothing to count down.
        assertNull(liveSession(entry(minutes = 0), start, expiry, start)!!.remainingMs(start))
    }

    @Test
    fun clockRoundsUp() {
        assertEquals("20:00", clock(20 * minute))
        assertEquals("20:00", clock(20 * minute - 999))
        assertEquals("19:59", clock(20 * minute - 1000))
        assertEquals("00:01", clock(1))
        assertEquals("00:00", clock(0))
    }

    @Test
    fun wheelsTurnTheShortWay() {
        assertEquals(-1f, nearestTurn(0f, 9, 10), 0f)
        assertEquals(10f, nearestTurn(9f, 0, 10), 0f)
        assertEquals(-1f, nearestTurn(0f, 5, 6), 0f)
        assertEquals(-5f, nearestTurn(0f, 5, 10), 0f)
        assertEquals(23f, nearestTurn(23f, 3, 10), 0f)
    }

    @Test
    fun minutesDoneMatchesTheLightInTheOrb() {
        val live = liveSession(entry(), start, expiry, start)!!
        assertEquals("0 of 20 minutes done", minutesDone(live, start + 59_000))
        assertEquals("15 of 20 minutes done", minutesDone(live, start + 15 * minute))
        assertEquals("20 of 20 minutes done", minutesDone(live, start + 20 * minute))
    }

    @Test
    fun usualIgnoresDaysOffAndNeedsThreeDays() {
        fun day(minutes: Int) = FocusDay(LocalDate.of(2026, 12, 1), minutes, 1, 0)
        assertNull(usualMinutes(listOf(day(20), day(40), day(0))))
        assertEquals(40L, usualMinutes(listOf(day(20), day(0), day(40), day(60))))
    }

    @Test fun sessionsAreGroupedByTheDayTheyBegan() {
        // 20 December 23:30 and 21 December 00:30, both in India (UTC+5:30).
        val late = Entry(Instant.parse("2026-12-20T18:00:00Z").toEpochMilli(), 30, Outcome.COMPLETED, 0, emptyMap(), null, null, 19800)
        val early = late.copy(sessionId = Instant.parse("2026-12-20T19:00:00Z").toEpochMilli(), plannedMinutes = 60)
        val failed = early.copy(sessionId = Instant.parse("2026-12-21T06:00:00Z").toEpochMilli(), outcome = Outcome.SHATTERED)
        assertEquals(listOf(
            SessionLine.Day(LocalDate.of(2026, 12, 21), 60), SessionLine.Session(failed), SessionLine.Session(early),
            SessionLine.Day(LocalDate.of(2026, 12, 20), 30), SessionLine.Session(late)
        ), sessionLines(listOf(early, late, failed)))
        assertEquals("Yesterday", dayName(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 21)))
        assertEquals("Sunday 20 December", dayName(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 23)))
    }
}

package com.kushal.focusorb.ui

import com.kushal.focusorb.SessionHistoryStore.Entry
import com.kushal.focusorb.insights.FocusDay
import com.kushal.focusorb.insights.HeartRateLine
import com.kushal.focusorb.insights.NightRule
import com.kushal.focusorb.insights.SleepBlock
import com.kushal.focusorb.insights.SleepResult
import com.kushal.focusorb.insights.SleepSession
import com.kushal.focusorb.sync.core.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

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

    @Test fun heartRateWordsDistinguishSparseReadingsFromMissingData() {
        fun message(count: Int, average: Double?) = heartRateMessage(SleepResult.Available(HeartRateLine(emptyList(), null, average, count)))
        assertTrue(message(0, null)!!.startsWith("No heart rate was saved"))
        assertEquals("One reading: 60 beats a minute. Too few to draw a line.", message(1, 60.0))
        assertEquals("Two readings: 62 beats a minute on average. Too few to draw a line.", message(2, 62.0))
        assertNull(message(3, 62.0))
    }

    @Test fun heartRateAxisAndPlotShareTheirBounds() {
        val narrow = heartRateAxis(60.0, 64.0)
        assertEquals(HeartRateAxis(60.0, 70.0), narrow)
        assertEquals(0f, narrow.fractionFromTop(70.0), 0f)
        assertEquals(0.6f, narrow.fractionFromTop(64.0), 0.001f)
        val flat = heartRateAxis(62.0, 62.0)
        assertEquals(HeartRateAxis(62.0, 72.0), flat)
        assertEquals(1f, flat.fractionFromTop(62.0), 0f)
    }

    @Test fun timesUseTheDeviceFormatAndEachSourceOffset() {
        val session = entry().copy(sessionId = Instant.parse("2026-12-20T13:00:00Z").toEpochMilli(), offsetSeconds = 19800)
        assertEquals("18:30", sessionTime(session, true, Locale.ENGLISH))
        assertEquals("6:30 PM", sessionTime(session, false, Locale.ENGLISH))

        val night = SleepBlock(Instant.parse("2026-12-20T21:00:00Z"), Instant.parse("2026-12-21T06:00:00Z"),
            3600, 0, 1, emptyList())
        assertEquals("22:00 to 06:00", bedToWake(night, true, Locale.ENGLISH))
        assertEquals("10:00 PM to 6:00 AM", bedToWake(night, false, Locale.ENGLISH))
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

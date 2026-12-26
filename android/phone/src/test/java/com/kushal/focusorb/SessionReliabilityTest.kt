package com.kushal.focusorb

import com.kushal.focusorb.SessionSignalHandler.Transition
import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.sync.db.Session
import com.kushal.focusorb.ui.WATCH_GRACE_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class SessionReliabilityTest {
    @Test
    fun duplicatePauseCannotUndoResume() {
        assertEquals(Transition.APPLY, SessionSignalHandler.transition(null, 2))
        assertEquals(Transition.IGNORE, SessionSignalHandler.transition(2, 1))
        assertEquals(Transition.REPEAT, SessionSignalHandler.transition(2, 2))
        assertEquals(Transition.APPLY, SessionSignalHandler.transition(2, 3))
        assertEquals(Transition.IGNORE, SessionSignalHandler.transition(3, 2))
        assertEquals(Transition.REPEAT, SessionSignalHandler.transition(3, 3))
        assertEquals(Transition.IGNORE, SessionSignalHandler.transition(3, null))
        assertEquals(Transition.APPLY, SessionSignalHandler.transition(null, null))
    }

    @Test
    fun resumeReusesHistoryAndOnlyARealOutcomeCanFollowAGuessInTheQueue() {
        val row = Session("original", 100, 19_800, 20, hits = 2, apps = """{"app":2}""")
        for (guess in listOf(Outcome.EXPIRED, Outcome.UNFINISHED)) {
            val closed = row.copy(endedAt = 200, outcome = guess.name)
            assertEquals(row, SessionHistoryStore.reopen(closed))
            assertTrue(SessionHistoryStore.shouldQueue(row, guess, null))
            assertFalse(SessionHistoryStore.shouldQueue(row, guess, "100"))
            assertTrue(SessionHistoryStore.shouldQueue(row, guess, "99"))
        }
        assertTrue(SessionHistoryStore.shouldQueue(row, Outcome.COMPLETED, "100"))
        assertNull(SessionHistoryStore.reopen(row.copy(endedAt = 200, outcome = "COMPLETED")))
    }

    @Test
    fun endMessageUsesWatchTimeOnlyWithinBounds() {
        assertEquals(150L, SessionMessage.endTime(100, 150, 200))
        assertEquals(100L, SessionMessage.endTime(100, 100, 200))
        assertEquals(200L, SessionMessage.endTime(100, 99, 200))
        assertEquals(200L, SessionMessage.endTime(100, null, 200))
        assertEquals(300_200L, SessionMessage.endTime(100, 300_200, 200))
        assertEquals(200L, SessionMessage.endTime(100, 300_201, 200))
    }

    @Test
    fun futureResultWaitsAndFailedSaveDoesNotAcknowledgeIt() {
        val data = ByteBuffer.allocate(25).putLong(100).put(0.toByte()).putInt(20).putLong(400_000).putInt(19_800).array()
        val result = requireNotNull(SessionMessage.decodeResult(data))
        val saved = mutableListOf<SessionMessage.Result>()
        assertFalse(WatchResults.consume(result, 99_999) { saved.add(it) })
        assertTrue(saved.isEmpty())
        var acknowledged = false
        val attempt = runCatching { acknowledged = WatchResults.consume(result, 100_000) { error("Room unavailable") } }
        assertTrue(attempt.isFailure)
        assertFalse(acknowledged)
        assertTrue(WatchResults.consume(SessionMessage.decodeResult(ByteArray(3)), 200) { error("Unreadable") })
        assertTrue(WatchResults.consume(result, 100_000) { saved.add(it) })
        assertEquals(SessionMessage.Result(100, SessionMessage.Outcome.COMPLETED, 20, 400_000, 19_800), saved.single())
    }

    @Test
    fun firstContactUsesTheWatchOffsetWithinEighteenHours() {
        val fallback = SessionHistoryStore.offsetAt(100, null)
        for (offset in listOf(-64_800, 0, 19_800, 64_800)) {
            assertEquals(offset, SessionHistoryStore.offsetAt(100, offset))
        }
        assertEquals(fallback, SessionHistoryStore.offsetAt(100, -64_801))
        assertEquals(fallback, SessionHistoryStore.offsetAt(100, 64_801))
    }

    @Test
    fun movingTheClockBackRebuildsTheUsageWindow() {
        val now = 10_000_000L
        assertEquals(now - 3_600_000, ForegroundAppTracker.queryStart(null, now))
        assertEquals(now - 3_600_000, ForegroundAppTracker.queryStart(now + 1, now))
        assertEquals(now - 3_000, ForegroundAppTracker.queryStart(now - 1_000, now))
    }

    @Test
    fun blockedAppDuringGraceDoesNotCount() {
        val end = 1_200_000L
        val expiry = end + WATCH_GRACE_MS
        assertTrue(SessionStateStore.beforeDeadline(expiry, 20, end - 1))
        assertFalse(SessionStateStore.beforeDeadline(expiry, 20, end))
        assertFalse(SessionStateStore.beforeDeadline(expiry, 20, end + 15_000))
        assertTrue(SessionStateStore.beforeDeadline(expiry, 0, end)) // No planned end on old watches.
    }

    @Test
    fun visitsRestartOnPackageChangeExitOrNewSessionAndTicksUseElapsedTime() {
        val visits = ShieldVisits()
        assertEquals(ShieldVisits.Hit.VISIT, visits.poll(1, "a", 0))
        assertNull(visits.poll(1, "a", 1_000))
        assertEquals(ShieldVisits.Hit.VISIT, visits.poll(1, "b", 2_000))
        assertNull(visits.poll(1, "b", 6_999))
        assertEquals(ShieldVisits.Hit.TICK, visits.poll(1, "b", 7_000))
        assertEquals(ShieldVisits.Hit.VISIT, visits.poll(2, "b", 8_000))
        assertNull(visits.poll(2, null, 9_000))
        assertEquals(ShieldVisits.Hit.VISIT, visits.poll(2, "b", 10_000))
    }
}

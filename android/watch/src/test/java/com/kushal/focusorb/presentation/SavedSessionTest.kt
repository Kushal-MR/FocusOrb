package com.kushal.focusorb.presentation

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SavedSessionTest {
    private val now = SessionClock(40_000, 1_800_000_000_000, 7)
    private val running = SavedSession.start(now, 20, 1_200_000, 19_800).copy(health = 1)

    @Test
    fun runningSessionSurvivesProcessRecreationAndAWallClockJump() {
        val later = now.copy(elapsed = now.elapsed + 900, wall = now.wall + 86_400_000)
        val restored = requireNotNull(SavedSession.decode(running.encode())).restored(later)
        assertEquals(running.copy(wallDeadline = later.wall + 1_199_100), restored)
        assertEquals(1_199_100L, restored.remaining(later.elapsed))
        assertNull(restored.completedAt(later))
    }

    @Test
    fun rebootUsesWallTimeAndNeverGrantsMoreThanPlanned() {
        val reboot = SessionClock(200, now.wall + 300_000, 8)
        val restored = running.restored(reboot)
        assertEquals(900_000L, restored.remaining(reboot.elapsed))
        assertEquals(8, restored.boot)
        assertEquals(restored, restored.restored(reboot))
        assertEquals(running.plannedMs, running.restored(reboot.copy(wall = now.wall - 500_000)).remaining(200))
        assertEquals(900_000L, running.copy(boot = -1).restored(reboot.copy(boot = -1)).remaining(200))
    }

    @Test
    fun deadlineWinsEvenWithOneHealthAndALateWakeOnAnotherBoot() {
        val due = SessionClock(running.deadline, running.wallDeadline, now.boot)
        assertNull(running.completedAt(due.copy(elapsed = due.elapsed - 1)))
        assertEquals(running.wallDeadline, running.completedAt(due))
        val late = SessionClock(100, running.wallDeadline + 35_000, now.boot + 1)
        assertEquals(running.wallDeadline, running.restored(late).completedAt(late))
        val sameBoot = SessionClock(running.deadline + 35_000, late.wall, now.boot)
        assertEquals(running.wallDeadline, running.completedAt(sameBoot))
    }

    @Test
    fun repeatedSubsecondPausesPreserveExactActiveDuration() {
        var session = running
        var clock = now
        repeat(10) {
            val paused = session.pause(clock.elapsed + 900)
            clock = SessionClock(500, clock.wall + 3_600_000, clock.boot + 1)
            val loaded = requireNotNull(SavedSession.decode(paused.encode())).restored(clock)
            assertEquals(paused, loaded)
            assertNull(loaded.completedAt(clock))
            session = loaded.resume(clock)
        }
        assertEquals(running.id, session.id)
        assertEquals(21, session.revision)
        assertEquals(1_191_000L, session.remaining(clock.elapsed))
        assertEquals(1, session.health)
        assertEquals(19_800, session.offsetSeconds)
    }

    @Test
    fun aRestoredSessionTellsThePhoneItsNewDeadlineAndAPauseItsTime() {
        assertEquals(3, running.republished().revision)
        assertNull(running.pausedAt)
        val paused = running.pause(now.elapsed + 300_000)
        assertEquals(now.wall + 300_000, paused.pausedAt)
        assertEquals(paused, paused.republished())
    }

    @Test
    fun corruptAndUnknownRecordsAreIgnored() {
        for (record in listOf(null, "", "1:2", "2" + running.encode().drop(1), running.encode() + ":0",
            running.copy(health = 0).encode(), running.copy(minutes = 0).encode(),
            running.copy(revision = 2).encode(), running.copy(offsetSeconds = 64_801).encode(),
            running.pause(running.deadline).encode(), running.encode().replace(":20:", ":NaN:"))) {
            assertNull(SavedSession.decode(record))
        }
    }

    @Test
    fun failedResultSurvivesRestartAndAcknowledgingItKeepsLaterResults() {
        val first = SessionMessage.result(10, SessionMessage.Outcome.COMPLETED, 20, 100, 0)
        val second = SessionMessage.result(5, SessionMessage.Outcome.CANCELLED, 20, 6, 0)
        val stored = PendingResults(null).adding(first)
        val retry = PendingResults(stored)
        val entry = retry.entries.single()
        val (id, payload) = requireNotNull(retry.payload(entry))
        assertEquals(10L, id)
        assertArrayEquals(first, payload)
        val duringSend = PendingResults(retry.adding(second))
        assertEquals(entry, duringSend.entries.first())
        val remaining = PendingResults(duringSend.without(entry))
        assertArrayEquals(second, requireNotNull(remaining.payload(remaining.entries.single())).second)
    }
}

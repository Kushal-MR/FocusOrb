package com.kushal.focusorb

import java.nio.ByteBuffer
import com.kushal.focusorb.sync.db.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionMessageTest {
    private val sessionId = 1_800_000_000_123L

    @Test
    fun decodesStartedPayloadInWatchFormat() {
        val expiresAt = 1_800_001_860_123L
        val plannedMinutes = 30
        val payload = ByteBuffer.allocate(20)
            .putLong(sessionId)
            .putLong(expiresAt)
            .putInt(plannedMinutes)
            .array()

        assertEquals(
            SessionMessage.Started(sessionId, expiresAt, plannedMinutes),
            SessionMessage.decodeStarted(payload)
        )
    }

    @Test
    fun decodesAllEndedOutcomesInWatchFormat() {
        assertEquals(SessionMessage.Ended(sessionId, SessionMessage.Outcome.COMPLETED), decodeEnded(0))
        assertEquals(SessionMessage.Ended(sessionId, SessionMessage.Outcome.SHATTERED), decodeEnded(1))
        assertEquals(SessionMessage.Ended(sessionId, SessionMessage.Outcome.PAUSED), decodeEnded(2))
        assertEquals(SessionMessage.Ended(sessionId, SessionMessage.Outcome.CANCELLED), decodeEnded(3))
    }

    @Test
    fun rejectsEmptyAndShortStartedPayloads() {
        assertNull(SessionMessage.decodeStarted(byteArrayOf()))
        assertNull(SessionMessage.decodeStarted(ByteArray(19)))
    }

    @Test
    fun rejectsEmptyAndShortEndedPayloads() {
        assertNull(SessionMessage.decodeEnded(byteArrayOf()))
        assertNull(SessionMessage.decodeEnded(ByteArray(8)))
    }

    @Test
    fun rejectsImpossibleStarts() {
        fun start(id: Long, minutes: Int) = SessionMessage.decodeStarted(
            ByteBuffer.allocate(20).putLong(id).putLong(0).putInt(minutes).array())
        assertNull(start(sessionId, 0))
        assertNull(start(sessionId, -5))
        assertNull(start(sessionId, Int.MAX_VALUE))
        assertNull(start(0, 30))
    }

    @Test
    fun aWrongWatchClockCannotExtendASession() {
        val now = sessionId
        val planned = 20 * 60_000L
        val normal = SessionMessage.Started(sessionId, now + planned + 60_000, 20)
        assertEquals(normal.expiresAt, SessionMessage.safeExpiry(normal, now))
        assertEquals(now + planned + 5 * 60_000, SessionMessage.safeExpiry(normal.copy(expiresAt = Long.MAX_VALUE), now))
    }

    @Test
    fun ignoresStartsThatAreLateOrFromTheFuture() {
        val now = sessionId
        val start = SessionMessage.Started(now, now + 60_000, 20)
        assertEquals(true, SessionMessage.isCurrent(start, now, null))
        assertEquals(true, SessionMessage.isCurrent(start, now, now)) // Resuming keeps the ID.
        assertEquals(false, SessionMessage.isCurrent(start, now, now + 1))
        assertEquals(false, SessionMessage.isCurrent(start, now + 60_000, null))
        assertEquals(false, SessionMessage.isCurrent(start.copy(sessionId = now + 86_400_000), now, null))
    }

    @Test
    fun readsASessionResultAndRefusesImpossibleOnes() {
        // The watch's SessionMessageTest writes exactly these bytes.
        val bytes = byteArrayOf(0, 0, 1, -101, 49, 56, -8, 0, 1, 0, 0, 0, 20, 0, 0, 1, -101, 49, 75, 71, -128)
        val now = 1766058575744L
        val result = SessionMessage.Result(1766057375744L, SessionMessage.Outcome.SHATTERED, 20, now)
        assertEquals(result, SessionMessage.decodeResult(bytes, now))
        assertEquals(null, SessionMessage.decodeResult(bytes, now - 86_400_000)) // Ends in the future.
        assertEquals(null, SessionMessage.decodeResult(bytes.copyOf(20), now))
        assertEquals(null, SessionMessage.decodeResult(bytes.copyOf().also { it[8] = 2 }, now)) // A pause is not an end.
        assertEquals(null, SessionMessage.decodeResult(bytes.copyOf().also { it[8] = 9 }, now))
        assertEquals(null, SessionMessage.decodeResult(bytes.copyOf().also { it[2] = 2 }, now)) // Starts after it ends.
    }

    @Test
    fun theWatchsResultReplacesOnlyAGuess() {
        val result = SessionMessage.Result(1_000L, SessionMessage.Outcome.COMPLETED, 20, 2_000L)
        val row = Session("id", 1_000L, 0, 20, hits = 2)
        assertEquals(20, SessionHistoryStore.toSettle(null, result, 19_800)?.minutes) // Never heard of it.
        assertEquals(row, SessionHistoryStore.toSettle(row, result, 0))
        for (guess in listOf("EXPIRED", "UNFINISHED")) {
            assertEquals(row, SessionHistoryStore.toSettle(row.copy(endedAt = 9_000L, outcome = guess), result, 0))
        }
        for (real in listOf("COMPLETED", "SHATTERED", "CANCELLED")) {
            assertEquals(null, SessionHistoryStore.toSettle(row.copy(endedAt = 9_000L, outcome = real), result, 0))
        }
    }

    @Test
    fun onlyAnEmptyPayloadMeansAnOldWatchBuild() {
        val unknown = ByteArray(9).also { it[8] = 4 }
        assertEquals(true, SessionMessage.isUnreadable(unknown, SessionMessage.decodeEnded(unknown)))
        assertEquals(false, SessionMessage.isUnreadable(byteArrayOf(), null))
    }

    @Test
    fun rejectsUnknownOutcomeCode() {
        assertNull(decodeEnded(4))
    }

    private fun decodeEnded(outcomeCode: Byte): SessionMessage.Ended? {
        val payload = ByteBuffer.allocate(9)
            .putLong(sessionId)
            .put(outcomeCode)
            .array()
        return SessionMessage.decodeEnded(payload)
    }
}

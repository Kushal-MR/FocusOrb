package com.kushal.focusorb

import java.nio.ByteBuffer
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

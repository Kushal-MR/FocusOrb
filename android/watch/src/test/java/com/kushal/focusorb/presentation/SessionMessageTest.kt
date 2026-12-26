package com.kushal.focusorb.presentation

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionMessageTest {
    @Test
    fun writesTheResultThePhoneExpects() {
        // The phone's SessionMessageTest reads exactly these bytes.
        val bytes = byteArrayOf(0, 0, 1, -101, 49, 56, -8, 0, 1, 0, 0, 0, 20, 0, 0, 1, -101, 49, 75, 71, -128)
        assertArrayEquals(bytes + byteArrayOf(0, 0, 77, 88),
            SessionMessage.result(1766057375744L, SessionMessage.Outcome.SHATTERED, 20, 1766058575744L, 19_800))
    }

    @Test
    fun transitionsKeepTheirLegacyPrefixAndTheLiveItemAddsOnlyAStateByte() {
        val start = SessionMessage.started(5, 1_260_005, 20, 3, -18_000)
        val expected = ByteBuffer.allocate(28).putLong(5).putLong(1_260_005).putInt(20).putInt(3).putInt(-18_000)
        assertArrayEquals(expected.array(), start)
        assertArrayEquals(byteArrayOf(0) + start + ByteArray(8), SessionMessage.live(start, null))
        assertArrayEquals(byteArrayOf(1) + start + ByteArray(7) + 9, SessionMessage.live(start, 9))
        val pause = ByteBuffer.allocate(21).putLong(5).put(2.toByte()).putInt(4).putLong(900).array()
        assertArrayEquals(pause, SessionMessage.ended(5, SessionMessage.Outcome.PAUSED, 4, 900))
    }

    @Test
    fun aLateDistractionBelongsToAnEarlierSession() {
        val signal = SessionMessage.ended(5L, SessionMessage.Outcome.PAUSED, 2, 10L).copyOf(8) // Eight bytes: the ID.
        assertTrue(SessionMessage.isForSession(signal, 5L))
        assertFalse(SessionMessage.isForSession(signal, 6L))
        assertFalse(SessionMessage.isForSession(signal, null))
        assertTrue(SessionMessage.isForSession(ByteArray(0), 6L)) // A phone build before 1.1.
    }
}

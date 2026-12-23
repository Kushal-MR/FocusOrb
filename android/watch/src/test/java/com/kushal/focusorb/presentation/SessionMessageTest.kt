package com.kushal.focusorb.presentation

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionMessageTest {
    @Test
    fun writesTheResultThePhoneExpects() {
        // The phone's SessionMessageTest reads exactly these bytes.
        val bytes = byteArrayOf(0, 0, 1, -101, 49, 56, -8, 0, 1, 0, 0, 0, 20, 0, 0, 1, -101, 49, 75, 71, -128)
        assertArrayEquals(bytes, SessionMessage.result(1766057375744L, SessionMessage.Outcome.SHATTERED, 20, 1766058575744L))
    }

    @Test
    fun aLateDistractionBelongsToAnEarlierSession() {
        val signal = SessionMessage.ended(5L, SessionMessage.Outcome.PAUSED).copyOf(8) // Eight bytes: the ID.
        assertTrue(SessionMessage.isForSession(signal, 5L))
        assertFalse(SessionMessage.isForSession(signal, 6L))
        assertFalse(SessionMessage.isForSession(signal, null))
        assertTrue(SessionMessage.isForSession(ByteArray(0), 6L)) // A phone build before 1.1.
    }
}

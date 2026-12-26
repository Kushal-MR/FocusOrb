package com.kushal.focusorb.sync.http

import com.kushal.focusorb.sync.core.Action
import com.kushal.focusorb.sync.core.decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.io.InputStream

class TransportTest {
    private val id = "3c993602-7023-4a88-a770-1d1ea2363d37"
    private val token = "device-token"
    private val applied = """{"batchId":"$id","status":"applied"}"""

    @Test fun aFailedRefusalBodyKeepsTheHttpStatus() {
        for ((status, action) in listOf(400 to Action.PARK, 401 to Action.PAUSE, 403 to Action.PAUSE)) {
            val reply = readReply(status, id, token, null) { brokenBody() }
            assertEquals(status, reply.status)
            assertEquals(action, decision(reply.status))
        }
    }

    @Test fun anAcknowledgementNeedsTheWholeBody() {
        assertThrows(IOException::class.java) {
            readReply(200, id, token, null) { brokenBody() }
        }
        assertEquals(502, readReply(200, id, token, applied.length + 1L) { applied.byteInputStream() }.status)
        assertEquals(502, readReply(200, id, token, null) { applied.dropLast(1).byteInputStream() }.status)
        assertEquals(502, readReply(200, id, token, null) { "$applied extra".byteInputStream() }.status)
        assertEquals(502, readReply(200, id, token, null) { (applied + " ".repeat(4096)).byteInputStream() }.status)
        assertEquals(502, readReply(200, "other", token, null) { applied.byteInputStream() }.status)
        assertEquals(200, readReply(200, id, token, applied.length.toLong()) { applied.byteInputStream() }.status)
        assertEquals(200, readReply(200, id, token, null) { applied.replace("applied", "duplicate").byteInputStream() }.status)
    }

    private fun brokenBody() = object : InputStream() {
        override fun read(): Int = throw IOException("Connection dropped")
    }
}

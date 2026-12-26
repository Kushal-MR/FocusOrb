package com.kushal.focusorb

import java.nio.ByteBuffer

/**
 * Wire format for the session messages the watch sends.
 *
 * Mirror of `app/.../presentation/SessionMessage.kt` (the two apps share no
 * code) — keep the two in step.
 *
 * Decoding is lenient: an empty or short payload decodes to null rather than
 * throwing, so the phone still works with a watch build from before payloads
 * existed. Callers fall back to conservative defaults.
 */
object SessionMessage {

    enum class Outcome(val code: Byte) {
        COMPLETED(0), SHATTERED(1), PAUSED(2), CANCELLED(3);

        companion object {
            fun fromCode(code: Byte): Outcome? = entries.firstOrNull { it.code == code }
        }
    }

    /** Far above the watch's longest session (60). Anything more is a damaged message. */
    private const val MAX_MINUTES = 24 * 60
    private const val CLOCK_SLACK_MS = 5 * 60_000L

    /** Only an empty payload means "an old watch build". Other data we cannot read must be
     * ignored: treating it as old would end or start the wrong session. */
    fun isUnreadable(bytes: ByteArray, decoded: Any?): Boolean = bytes.isNotEmpty() && decoded == null

    /** A start from the future comes from a wrong clock, and the server would refuse its whole
     * batch. An expired one, or one older than the running session, arrived too late. */
    fun isCurrent(started: Started, now: Long, runningId: Long?): Boolean =
        started.sessionId <= now + CLOCK_SLACK_MS && started.expiresAt > now &&
            (runningId == null || started.sessionId >= runningId)

    /** The watch's expiry, but never later than the planned length allows. A wrong watch
     * clock must not keep the phone watching the foreground app for hours. */
    fun safeExpiry(started: Started, now: Long): Long =
        minOf(started.expiresAt, now + started.plannedMinutes * 60_000L + CLOCK_SLACK_MS)

    data class Started(val sessionId: Long, val expiresAt: Long, val plannedMinutes: Int,
        val revision: Int? = null, val offsetSeconds: Int? = null)
    data class Ended(val sessionId: Long, val outcome: Outcome, val revision: Int? = null, val endedAt: Long? = null)
    data class Live(val paused: Boolean, val started: Started, val pausedAt: Long? = null)
    data class Result(val sessionId: Long, val outcome: Outcome, val plannedMinutes: Int, val endedAt: Long,
        val offsetSeconds: Int? = null)

    fun decodeStarted(bytes: ByteArray): Started? {
        if (bytes.size != 20 && bytes.size < 28) return null
        val buffer = ByteBuffer.wrap(bytes)
        val started = Started(buffer.long, buffer.long, buffer.int,
            if (buffer.remaining() >= 4) buffer.int else null,
            if (buffer.remaining() >= 4) buffer.int else null)
        return started.takeIf { it.sessionId > 0 && it.plannedMinutes in 1..MAX_MINUTES && (it.revision ?: 1) > 0 }
    }

    fun decodeLive(bytes: ByteArray): Live? {
        if (bytes.size < 29 || bytes[0].toInt() !in 0..1) return null
        val started = decodeStarted(bytes.copyOfRange(1, bytes.size)) ?: return null
        val pausedAt = if (bytes.size >= 37) ByteBuffer.wrap(bytes, 29, 8).long.takeIf { it > 0 } else null
        return Live(bytes[0].toInt() == 1, started, pausedAt)
    }

    fun decodeEnded(bytes: ByteArray): Ended? {
        if (bytes.size != 9 && bytes.size < 21) return null
        val buffer = ByteBuffer.wrap(bytes)
        val id = buffer.long
        val outcome = Outcome.fromCode(buffer.get()) ?: return null
        val ended = Ended(id, outcome, if (buffer.remaining() >= 4) buffer.int else null,
            if (buffer.remaining() >= 8) buffer.long else null)
        return ended.takeIf { it.sessionId > 0 && (it.revision ?: 1) > 0 }
    }

    fun endTime(start: Long, endedAt: Long?, now: Long): Long =
        endedAt?.takeIf { it in start..(now + CLOCK_SLACK_MS) } ?: now

    fun plausibleEnd(result: Result, now: Long) = result.endedAt <= now + CLOCK_SLACK_MS

    fun plausibleStart(id: Long, now: Long) = id in 1..(now + CLOCK_SLACK_MS)

    /** Check structure separately from clock skew. A future result may be readable tomorrow. */
    fun decodeResult(bytes: ByteArray): Result? {
        if (bytes.size < 21) return null
        val buffer = ByteBuffer.wrap(bytes)
        val id = buffer.long
        val outcome = Outcome.fromCode(buffer.get())?.takeUnless { it == Outcome.PAUSED } ?: return null
        val result = Result(id, outcome, buffer.int, buffer.long, if (buffer.remaining() >= 4) buffer.int else null)
        return result.takeIf { id > 0 && it.plannedMinutes in 1..MAX_MINUTES && it.endedAt >= id }
    }

    fun distraction(sessionId: Long): ByteArray = ByteBuffer.allocate(8).putLong(sessionId).array()
}

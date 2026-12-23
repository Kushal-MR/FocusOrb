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

    data class Started(val sessionId: Long, val expiresAt: Long, val plannedMinutes: Int)
    data class Ended(val sessionId: Long, val outcome: Outcome)

    fun decodeStarted(bytes: ByteArray): Started? {
        if (bytes.size < 20) return null
        val buffer = ByteBuffer.wrap(bytes)
        val started = Started(
            sessionId = buffer.getLong(),
            expiresAt = buffer.getLong(),
            plannedMinutes = buffer.getInt()
        )
        return started.takeIf { it.sessionId > 0 && it.plannedMinutes in 1..MAX_MINUTES }
    }

    /** How a session really ended, delivered even if the phone was out of reach at the time. */
    data class Result(val sessionId: Long, val outcome: Outcome, val plannedMinutes: Int, val endedAt: Long)

    /** Null for anything damaged or impossible. The server would refuse a time in the future. */
    fun decodeResult(bytes: ByteArray, now: Long): Result? {
        if (bytes.size < 21) return null
        val buffer = ByteBuffer.wrap(bytes)
        val sessionId = buffer.getLong()
        val outcome = Outcome.fromCode(buffer.get())?.takeIf { it != Outcome.PAUSED } ?: return null
        val result = Result(sessionId, outcome, buffer.getInt(), buffer.getLong())
        return result.takeIf {
            sessionId > 0 && it.plannedMinutes in 1..MAX_MINUTES && it.endedAt in sessionId..(now + CLOCK_SLACK_MS)
        }
    }

    fun distraction(sessionId: Long): ByteArray = ByteBuffer.allocate(8).putLong(sessionId).array()

    fun decodeEnded(bytes: ByteArray): Ended? {
        if (bytes.size < 9) return null
        val buffer = ByteBuffer.wrap(bytes)
        val sessionId = buffer.getLong()
        val outcome = Outcome.fromCode(buffer.get()) ?: return null
        return Ended(sessionId, outcome)
    }
}

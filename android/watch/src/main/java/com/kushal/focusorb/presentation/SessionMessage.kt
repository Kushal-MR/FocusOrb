package com.kushal.focusorb.presentation

import java.nio.ByteBuffer

/**
 * Wire format of what the watch tells the phone. The phone has its own copy with the decoders, so change both.
 * Every number is big-endian. New fields only ever go at the end: an older phone reads the start and ignores the rest.
 *
 * "/session_started", 28 bytes:
 *   sessionId (Long)       when the session started, the same after a pause
 *   expiresAt (Long)       epoch ms after which the phone gives up on its own
 *   plannedMinutes (Int)
 *   revision (Int)         counts starts and pauses, so a late message can't undo a newer one
 *   offsetSeconds (Int)    the time zone it was started in
 *
 * "/session_ended", 21 bytes: sessionId (Long), outcome (Byte), revision (Int), endedAt (Long, epoch ms)
 *
 * Those two are messages: quick, but lost when the phone is out of reach. These two are data items, which wait:
 * "/session_live", 37 bytes: paused (Byte, 0 or 1), the same as started, pausedAt (Long, epoch ms, 0 while running).
 *   Deleted when the session is over.
 * "/session_result/<sessionId>", 25 bytes: sessionId (Long), outcome (Byte), plannedMinutes (Int), endedAt (Long),
 *   offsetSeconds (Int). The phone deletes it once the session is saved.
 *
 * "/distraction_triggered", phone to watch, 8 bytes: sessionId (Long).
 */
object SessionMessage {
    enum class Outcome(val code: Byte) {
        COMPLETED(0), SHATTERED(1), PAUSED(2), CANCELLED(3)
    }

    fun started(sessionId: Long, expiresAt: Long, plannedMinutes: Int, revision: Int, offsetSeconds: Int) =
        ByteBuffer.allocate(28).putLong(sessionId).putLong(expiresAt).putInt(plannedMinutes)
            .putInt(revision).putInt(offsetSeconds).array()

    fun live(started: ByteArray, pausedAt: Long?): ByteArray = ByteBuffer.allocate(started.size + 9)
        .put(if (pausedAt != null) 1 else 0).put(started).putLong(pausedAt ?: 0).array()

    fun ended(sessionId: Long, outcome: Outcome, revision: Int, endedAt: Long) =
        ByteBuffer.allocate(21).putLong(sessionId).put(outcome.code).putInt(revision).putLong(endedAt).array()

    fun result(sessionId: Long, outcome: Outcome, plannedMinutes: Int, endedAt: Long, offsetSeconds: Int) =
        ByteBuffer.allocate(25).putLong(sessionId).put(outcome.code).putInt(plannedMinutes)
            .putLong(endedAt).putInt(offsetSeconds).array()

    /** Whether a distraction signal is about the session running now. A signal can arrive late,
     * after the next session has begun. An old phone build sends no ID, so it gets the benefit of the doubt. */
    fun isForSession(payload: ByteArray, sessionId: Long?): Boolean =
        payload.size < 8 || ByteBuffer.wrap(payload).getLong() == sessionId
}

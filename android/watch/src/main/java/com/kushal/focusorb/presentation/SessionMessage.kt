package com.kushal.focusorb.presentation

import java.nio.ByteBuffer

/**
 * Wire format for the session messages the watch sends the phone.
 *
 * The phone module keeps an identical copy (the two apps share no code), so
 * any change here must be mirrored in `focusorb/.../SessionMessage.kt`.
 * Fixed-width big-endian fields via [ByteBuffer] keep it dependency-free.
 *
 * "/session_started" — 20 bytes:
 *   sessionId (Long)      start time of the session; survives pause/resume
 *   expiresAt (Long)      epoch ms after which the phone gives up on its own
 *   plannedMinutes (Int)
 *
 * "/session_ended" — 9 bytes:
 *   sessionId (Long)
 *   outcome (Byte)        one of [Outcome]
 *
 * "/session_result/<sessionId>" — 21 bytes, a synced data item instead of a message:
 *   sessionId (Long), outcome (Byte), plannedMinutes (Int), endedAt (Long, epoch ms)
 *   Messages are lost when the phone is out of reach. A data item waits on the watch
 *   and arrives later. The phone deletes it once the session is saved.
 *
 * "/distraction_triggered", phone to watch — 8 bytes: sessionId (Long).
 *   Empty from phone builds before 1.1.
 */
object SessionMessage {

    enum class Outcome(val code: Byte) {
        COMPLETED(0), SHATTERED(1), PAUSED(2), CANCELLED(3)
    }

    fun started(sessionId: Long, expiresAt: Long, plannedMinutes: Int): ByteArray =
        ByteBuffer.allocate(20)
            .putLong(sessionId)
            .putLong(expiresAt)
            .putInt(plannedMinutes)
            .array()

    fun ended(sessionId: Long, outcome: Outcome): ByteArray =
        ByteBuffer.allocate(9)
            .putLong(sessionId)
            .put(outcome.code)
            .array()

    fun result(sessionId: Long, outcome: Outcome, plannedMinutes: Int, endedAt: Long): ByteArray =
        ByteBuffer.allocate(21)
            .putLong(sessionId)
            .put(outcome.code)
            .putInt(plannedMinutes)
            .putLong(endedAt)
            .array()

    /** Whether a distraction signal is about the session running now. A signal can arrive late,
     * after the next session has begun. An old phone build sends no ID, so it gets the benefit of the doubt. */
    fun isForSession(payload: ByteArray, sessionId: Long?): Boolean =
        payload.size < 8 || ByteBuffer.wrap(payload).getLong() == sessionId
}

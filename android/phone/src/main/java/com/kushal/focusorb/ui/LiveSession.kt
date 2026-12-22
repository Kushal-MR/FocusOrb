package com.kushal.focusorb.ui

import com.kushal.focusorb.SessionHistoryStore

/** The watch asks the phone to wait this long past the planned end (`expiryGraceMs` in its FocusViewModel). */
internal const val WATCH_GRACE_MS = 60_000L

/** The watch can forget a paused session, and then no "ended" ever arrives. */
internal const val PAUSE_SHOWN_FOR_MS = 60 * 60_000L

/** The session happening now, worked out from what the watch last told the phone. */
internal data class LiveSession(
    val plannedMs: Long,
    /** Null for an old watch app that doesn't send a length. There is no countdown then. */
    val endsAt: Long?,
    val pausedAt: Long?,
    val distractions: Int
) {
    fun remainingMs(now: Long): Long? =
        endsAt?.let { (it - (pausedAt ?: now)).coerceIn(0, plannedMs) }

    /** How full the orb is, 0..1. */
    fun progress(now: Long): Float =
        remainingMs(now)?.let { 1f - it.toFloat() / plannedMs } ?: 0f
}

/**
 * @param expiry When the phone stops waiting for [currentId]: its planned end plus the grace
 *               period. The watch sends a new one on resume, so pauses are already included.
 */
internal fun liveSession(
    latest: SessionHistoryStore.Entry?, currentId: Long, expiry: Long, now: Long
): LiveSession? {
    if (latest == null || latest.outcome != null || latest.sessionId != currentId) return null
    val paused = latest.pausedAt
    if (if (paused == null) now >= expiry else now - paused > PAUSE_SHOWN_FOR_MS) return null
    val planned = latest.plannedMinutes * 60_000L
    return LiveSession(planned, if (planned > 0) expiry - WATCH_GRACE_MS else null, paused, latest.distractions)
}

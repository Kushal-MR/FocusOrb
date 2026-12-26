package com.kushal.focusorb

import android.content.Context
import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.sync.core.Wire
import com.kushal.focusorb.sync.core.sessionUuid
import com.kushal.focusorb.sync.db.*
import com.kushal.focusorb.sync.work.SyncWork
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/** The wearable listener and shield call these blocking writes on their background threads.
 * Room serializes their transactions before the callbacks return to Android.
 */
object SessionHistoryStore {
    private const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L

    data class Entry(
        /** The session's start time, as sent by the watch. */
        val sessionId: Long,
        val plannedMinutes: Int,
        /** Null while the session is still open — running or paused. */
        val outcome: Outcome?,
        /** Times a blocked app was opened. Poison ticks don't add to this. */
        val distractions: Int,
        /** Distraction count per package, for "most distracting app". */
        val perApp: Map<String, Int>,
        /** When the watch paused it, or null while running. */
        val pausedAt: Long?,
        /** When it ended, or null while it is open. */
        val endedAt: Long? = null,
        /** The time zone it was started in. */
        val offsetSeconds: Int = 0
    ) {
        val paused: Boolean get() = pausedAt != null
        val topApp: String? get() = perApp.maxByOrNull { it.value }?.key
    }

    data class WeekSummary(val completed: Int, val focusMinutes: Int, val distractions: Int)

    private fun box(context: Context) = Outbox(SyncDatabase.get(context), context.noBackupFilesDir)

    fun history(context: Context) = SyncDatabase.get(context).dao().history().map { rows ->
        rows.map { row ->
            val apps = JSONObject(row.apps)
            Entry(row.startedAt, row.minutes, row.outcome?.let(Outcome::valueOf), row.hits,
                apps.keys().asSequence().associateWith { apps.getInt(it) }, row.pause, row.endedAt, row.offset)
        }
    }

    fun weekSummary(entries: List<Entry>, now: Long = System.currentTimeMillis()): WeekSummary {
        val week = entries.filter { now - it.sessionId < WEEK_MS }
        val completed = week.filter { it.outcome == Outcome.COMPLETED }
        return WeekSummary(completed.size, completed.sumOf { it.plannedMinutes }, week.sumOf { it.distractions })
    }

    private const val GUESS_SENT = "guess_sent"

    internal fun offsetAt(id: Long, watch: Int?): Int =
        watch?.takeIf { it in -64_800..64_800 }
            ?: ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(id)).totalSeconds

    /** A guess can be corrected by a resume or by the watch's final word. */
    internal fun reopen(row: Session): Session? = when {
        row.endedAt == null -> row
        row.outcome?.let(Outcome::valueOf)?.isGuess == true -> row.copy(endedAt = null, outcome = null)
        else -> null
    }

    fun onSessionStarted(context: Context, sessionId: Long, plannedMinutes: Int, offsetSeconds: Int?,
                         pausedAt: Long? = null): Boolean {
        val box = box(context)
        var queued = false
        val accepted = box.transaction {
            val existing = box.dao.session(sessionId)
            val row = if (existing == null) {
                Session(sessionUuid(sessionId), sessionId, offsetAt(sessionId, offsetSeconds), plannedMinutes)
            } else reopen(existing) ?: return@transaction false
            queued = closeOthers(box, sessionId)
            // Rows closed by an older app already queued their guess without writing the marker.
            if (existing?.endedAt != null) box.dao.save(Status(GUESS_SENT, sessionId.toString()))
            box.dao.save(row.copy(pause = pausedAt))
            true
        }
        if (queued) SyncWork.send(context)
        return accepted
    }

    /** A newer session has begun, so the ones before it are over. A pause is the last thing known about an old one. */
    private fun closeOthers(box: Outbox, sessionId: Long): Boolean =
        box.dao.openSessions().filter { it.startedAt != sessionId }
            .map { close(box, it, Outcome.UNFINISHED, it.pause ?: sessionId) }.any { it }

    fun closeOthers(context: Context, sessionId: Long) {
        val box = box(context)
        if (box.transaction { closeOthers(box, sessionId) }) SyncWork.send(context)
    }

    fun onPause(context: Context, id: Long, pausedAt: Long) {
        val box = box(context)
        box.transaction {
            box.dao.session(id)?.takeIf { it.endedAt == null && it.pause == null }?.let {
                box.dao.save(it.copy(pause = pausedAt))
            }
        }
    }

    fun onDistraction(context: Context, sessionId: Long, packageName: String): Boolean {
        val box = box(context)
        return box.transaction {
            val row = box.dao.session(sessionId) ?: return@transaction false
            if (row.endedAt != null || row.pause != null || !SessionStateStore.monitoring(context, sessionId)) return@transaction false
            val apps = JSONObject(row.apps)
            apps.put(packageName, apps.optInt(packageName) + 1)
            box.dao.save(row.copy(hits = row.hits + 1, apps = apps.toString()))
            true
        }
    }

    fun onSessionEnded(context: Context, sessionId: Long, outcome: Outcome, end: Long = System.currentTimeMillis()) {
        val box = box(context)
        val queued = box.transaction {
            val row = box.dao.session(sessionId) ?: return@transaction false
            val open = if (outcome.isGuess) row else reopen(row) ?: return@transaction false
            close(box, open, outcome, end)
        }
        if (queued) SyncWork.send(context)
    }

    /** The watch's own word on how a session ended. It may arrive hours later, for a session the
     * phone closed with a guess, or never heard of because it was out of reach all along. */
    fun onResult(context: Context, result: SessionMessage.Result) {
        val box = box(context)
        val outcome = when (result.outcome) {
            SessionMessage.Outcome.COMPLETED -> Outcome.COMPLETED
            SessionMessage.Outcome.SHATTERED -> Outcome.SHATTERED
            else -> Outcome.CANCELLED
        }
        val queued = box.transaction {
            val offset = offsetAt(result.sessionId, result.offsetSeconds)
            toSettle(box.dao.session(result.sessionId), result, offset)?.let { close(box, it, outcome, result.endedAt) } ?: false
        }
        if (queued) SyncWork.send(context)
    }

    /** The row to close with the watch's outcome, or null when the real outcome is already known. */
    internal fun toSettle(row: Session?, result: SessionMessage.Result, offset: Int): Session? = when {
        row == null -> Session(sessionUuid(result.sessionId), result.sessionId, offset, result.plannedMinutes)
        else -> reopen(row)
    }

    internal fun shouldQueue(row: Session, outcome: Outcome, guessSent: String?): Boolean =
        row.minutes > 0 && (!outcome.isGuess || guessSent != row.startedAt.toString())

    internal fun close(box: Outbox, row: Session, outcome: Outcome, end: Long): Boolean {
        if (row.endedAt != null) return false
        val ended = maxOf(end, row.startedAt)
        box.dao.save(row.copy(endedAt = ended, outcome = outcome.name))
        val guessSent = if (outcome.isGuess) box.dao.status(GUESS_SENT) else null
        if (!shouldQueue(row, outcome, guessSent)) return false
        if (outcome.isGuess) box.dao.save(Status(GUESS_SENT, row.startedAt.toString()))
        box.enqueue(Wire.focus(row.startedAt, ended, row.offset, row.minutes,
            outcome, row.hits, JSONObject(row.apps)), "event")
        return true
    }
}

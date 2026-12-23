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

    fun onSessionStarted(context: Context, sessionId: Long, plannedMinutes: Int) {
        val box = box(context)
        val queued = box.transaction {
            val existing = box.dao.session(sessionId)
            if (existing != null) {
                if (existing.endedAt == null) box.dao.save(existing.copy(pause = null))
                return@transaction false
            }
            var queued = false
            for (old in box.dao.openSessions()) {
                // A pause is the last observed active boundary. Otherwise the new
                // watch start is the first evidence the previous session ended.
                queued = close(box, old, Outcome.UNFINISHED, old.pause ?: sessionId) || queued
            }
            val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(sessionId))
            box.dao.save(Session(sessionUuid(sessionId), sessionId, offset.totalSeconds, plannedMinutes))
            queued
        }
        if (queued) SyncWork.send(context)
    }

    fun onPause(context: Context, id: Long) {
        val box = box(context)
        box.transaction {
            box.dao.session(id)?.takeIf { it.endedAt == null && it.pause == null }?.let {
                box.dao.save(it.copy(pause = System.currentTimeMillis()))
            }
        }
    }

    fun onDistraction(context: Context, sessionId: Long, packageName: String) {
        val box = box(context)
        box.transaction {
            val row = box.dao.session(sessionId) ?: return@transaction
            if (row.endedAt != null || row.pause != null) return@transaction
            val apps = JSONObject(row.apps)
            apps.put(packageName, apps.optInt(packageName) + 1)
            box.dao.save(row.copy(hits = row.hits + 1, apps = apps.toString()))
        }
    }

    fun onSessionEnded(context: Context, sessionId: Long, outcome: Outcome, end: Long = System.currentTimeMillis()) {
        val box = box(context)
        val queued = box.transaction { box.dao.session(sessionId)?.let { close(box, it, outcome, end) } ?: false }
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
            val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(result.sessionId)).totalSeconds
            toSettle(box.dao.session(result.sessionId), result, offset)?.let { close(box, it, outcome, result.endedAt) } ?: false
        }
        if (queued) SyncWork.send(context)
    }

    /** The row to close with the watch's outcome, or null when the real outcome is already known. */
    internal fun toSettle(row: Session?, result: SessionMessage.Result, offset: Int): Session? = when {
        row == null -> Session(sessionUuid(result.sessionId), result.sessionId, offset, result.plannedMinutes)
        row.endedAt == null -> row
        row.outcome?.let(Outcome::valueOf)?.isGuess == true -> row.copy(endedAt = null, outcome = null)
        else -> null
    }

    internal fun close(box: Outbox, row: Session, outcome: Outcome, end: Long): Boolean {
        if (row.endedAt != null) return false
        val ended = maxOf(end, row.startedAt)
        box.dao.save(row.copy(endedAt = ended, outcome = outcome.name))
        if (row.minutes <= 0) return false // Legacy watches sent no planned length.
        box.enqueue(Wire.focus(row.startedAt, ended, row.offset, row.minutes,
            outcome, row.hits, JSONObject(row.apps)), "event")
        return true
    }
}

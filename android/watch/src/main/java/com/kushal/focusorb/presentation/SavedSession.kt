package com.kushal.focusorb.presentation

/** Both clocks sampled together. A missing boot count cannot establish that boots match. */
internal data class SessionClock(val elapsed: Long, val wall: Long, val boot: Int)

internal data class SavedSession(
    val id: Long,
    val minutes: Int,
    val paused: Boolean,
    val deadline: Long,
    val boot: Int,
    val wallDeadline: Long,
    val pausedMs: Long,
    val health: Int,
    val revision: Int,
    val offsetSeconds: Int
) {
    val plannedMs get() = minutes * 60_000L

    /** Keep negative time until settlement so a late wake-up still has the true end. */
    fun restored(now: SessionClock): SavedSession {
        if (paused) return this
        val left = if (boot >= 0 && boot == now.boot) deadline - now.elapsed else wallDeadline - now.wall
        return running(now, left.coerceAtMost(plannedMs), revision)
    }

    fun remaining(elapsed: Long) = if (paused) pausedMs else deadline - elapsed

    fun completedAt(now: SessionClock): Long? {
        val left = remaining(now.elapsed)
        return if (paused || left > 0) null else maxOf(id, now.wall + left)
    }

    fun pause(elapsed: Long) = copy(paused = true, pausedMs = remaining(elapsed), revision = revision + 1)

    fun resume(now: SessionClock) = running(now, pausedMs, revision + 1)

    /** The watch's clock may have been corrected, so the phone must take the new deadline. Even still means paused. */
    fun republished() = if (paused) this else copy(revision = revision + 2)

    /** When it was paused, on the clock the deadline was written with. Null while running. */
    val pausedAt: Long? get() = if (paused) wallDeadline - pausedMs else null

    private fun running(now: SessionClock, left: Long, revision: Int) = copy(
        paused = false, deadline = now.elapsed + left, boot = now.boot, wallDeadline = now.wall + left,
        pausedMs = 0, revision = revision
    )

    fun encode() = listOf(1, id, minutes, if (paused) 1 else 0, deadline, boot, wallDeadline,
        pausedMs, health, revision, offsetSeconds).joinToString(":")

    companion object {
        fun start(now: SessionClock, minutes: Int, left: Long, offsetSeconds: Int) =
            SavedSession(now.wall, minutes, false, now.elapsed + left, now.boot, now.wall + left,
                0, 3, 1, offsetSeconds)

        fun decode(record: String?): SavedSession? {
            val fields = record?.split(':') ?: return null
            if (fields.size != 11 || fields[0] != "1" || fields[3] !in listOf("0", "1")) return null
            val saved = try {
                SavedSession(fields[1].toLong(), fields[2].toInt(), fields[3] == "1",
                    fields[4].toLong(), fields[5].toInt(), fields[6].toLong(), fields[7].toLong(),
                    fields[8].toInt(), fields[9].toInt(), fields[10].toInt())
            } catch (_: NumberFormatException) {
                return null
            }
            return saved.takeIf {
                it.id > 0 && it.minutes in Ring.LEAST..Ring.MOST && it.health in 1..3 &&
                    it.deadline > 0 && it.boot >= -1 && it.wallDeadline > 0 &&
                    it.revision in 1 until Int.MAX_VALUE && (it.revision % 2 == 0) == it.paused &&
                    it.offsetSeconds in -64_800..64_800 &&
                    (if (it.paused) it.pausedMs in 1..it.plannedMs else it.pausedMs == 0L)
            }
        }
    }
}

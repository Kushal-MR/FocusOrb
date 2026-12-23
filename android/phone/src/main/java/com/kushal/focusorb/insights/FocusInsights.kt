package com.kushal.focusorb.insights

import com.kushal.focusorb.sync.core.Outcome
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

data class FocusSession(
    val id: UUID,
    val start: Instant,
    val offsetSeconds: Int,
    val plannedMinutes: Int,
    val outcome: Outcome?,
    val distractions: Int,
    val distractionsByApp: Map<String, Int>,
    val end: Instant? = null
) {
    val date: LocalDate get() = start.atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds)).toLocalDate()
}

data class FocusDay(val date: LocalDate, val focusedMinutes: Int, val completedCount: Int, val distractions: Int)
enum class StarTier { SMALL, MEDIUM, LARGE, EPIC }
data class FocusStar(val sessionId: UUID, val tier: StarTier, val x: Double, val y: Double,
    val minutes: Int = 0, val flawless: Boolean = false, val day: LocalDate? = null)
data class AppDistractions(val packageName: String, val count: Int)

data class FocusInsights(
    val days: List<FocusDay>,
    val stars: List<FocusStar>,
    /** The sessions behind [stars], in the same order. */
    val completed: List<FocusSession>,
    val mostDistractingApps: List<AppDistractions>
)

fun focusInsights(sessions: List<FocusSession>, startDate: LocalDate, endDateExclusive: LocalDate): FocusInsights {
    require(startDate <= endDateExclusive)
    val byDate = sessions.groupBy { it.date }
    val appCounts = mutableMapOf<String, Int>()
    val finished = mutableListOf<FocusSession>()
    val days = mutableListOf<FocusDay>()
    var date = startDate
    while (date < endDateExclusive) {
        val day = byDate[date].orEmpty()
        val completed = day.filter { it.outcome == Outcome.COMPLETED }
        days.add(FocusDay(date, completed.sumOf { it.plannedMinutes }, completed.size, day.sumOf { it.distractions }))
        finished.addAll(completed)
        for (session in day) {
            for ((name, count) in session.distractionsByApp) {
                appCounts[name] = (appCounts[name] ?: 0) + count
            }
        }
        date = date.plusDays(1)
    }
    val apps = appCounts.map { (name, count) -> AppDistractions(name, count) }
        .sortedWith(compareByDescending<AppDistractions> { it.count }.thenBy { it.packageName })
    return FocusInsights(days, finished.map(::star), finished, apps)
}

/** The reward for a long finished session without a single distraction. */
fun isFlawless(minutes: Int, distractions: Int) = minutes >= 40 && distractions == 0

fun starTier(minutes: Int) = when {
    minutes >= 60 -> StarTier.EPIC
    minutes >= 40 -> StarTier.LARGE
    minutes >= 30 -> StarTier.MEDIUM
    else -> StarTier.SMALL
}

private fun star(session: FocusSession): FocusStar {
    // Hash the full UUID so both axes are spread even when UUIDs have similar prefixes.
    val digest = MessageDigest.getInstance("SHA-256").digest(session.id.toString().toByteArray(Charsets.UTF_8))
    val bytes = ByteBuffer.wrap(digest)
    return FocusStar(session.id, starTier(session.plannedMinutes), unitCoordinate(bytes.int), unitCoordinate(bytes.int),
        session.plannedMinutes, isFlawless(session.plannedMinutes, session.distractions), session.date)
}

private fun unitCoordinate(bits: Int): Double = (bits.toLong() and 0xffff_ffffL) / 4_294_967_296.0

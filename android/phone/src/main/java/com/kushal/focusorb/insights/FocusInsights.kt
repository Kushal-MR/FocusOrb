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
    val distractionsByApp: Map<String, Int>
) {
    val date: LocalDate get() = start.atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds)).toLocalDate()
}

data class FocusDay(val date: LocalDate, val focusedMinutes: Int, val completedCount: Int, val distractions: Int)
enum class StarTier { SMALL, MEDIUM, LARGE, EPIC }
data class FocusStar(val sessionId: UUID, val tier: StarTier, val x: Double, val y: Double)
data class AppDistractions(val packageName: String, val count: Int)

data class FocusInsights(
    val days: List<FocusDay>,
    val stars: List<FocusStar>,
    val mostDistractingApps: List<AppDistractions>
)

fun focusInsights(sessions: List<FocusSession>, startDate: LocalDate, endDateExclusive: LocalDate): FocusInsights {
    require(startDate <= endDateExclusive)
    val byDate = sessions.groupBy { it.date }
    val appCounts = mutableMapOf<String, Int>()
    val stars = mutableListOf<FocusStar>()
    val days = mutableListOf<FocusDay>()
    var date = startDate
    while (date < endDateExclusive) {
        val day = byDate[date].orEmpty()
        val completed = day.filter { it.outcome == Outcome.COMPLETED }
        days.add(FocusDay(date, completed.sumOf { it.plannedMinutes }, completed.size, day.sumOf { it.distractions }))
        completed.forEach { stars.add(star(it)) }
        for (session in day) {
            for ((name, count) in session.distractionsByApp) {
                appCounts[name] = (appCounts[name] ?: 0) + count
            }
        }
        date = date.plusDays(1)
    }
    val apps = appCounts.map { (name, count) -> AppDistractions(name, count) }
        .sortedWith(compareByDescending<AppDistractions> { it.count }.thenBy { it.packageName })
    return FocusInsights(days, stars, apps)
}

private fun star(session: FocusSession): FocusStar {
    val tier = when {
        session.plannedMinutes >= 60 -> StarTier.EPIC
        session.plannedMinutes >= 40 -> StarTier.LARGE
        session.plannedMinutes >= 30 -> StarTier.MEDIUM
        else -> StarTier.SMALL
    }
    // Hash the full UUID so both axes are spread even when UUIDs have similar prefixes.
    val digest = MessageDigest.getInstance("SHA-256").digest(session.id.toString().toByteArray(Charsets.UTF_8))
    val bytes = ByteBuffer.wrap(digest)
    return FocusStar(session.id, tier, unitCoordinate(bytes.int), unitCoordinate(bytes.int))
}

private fun unitCoordinate(bits: Int): Double = (bits.toLong() and 0xffff_ffffL) / 4_294_967_296.0

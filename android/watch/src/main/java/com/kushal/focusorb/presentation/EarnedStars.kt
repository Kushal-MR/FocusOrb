package com.kushal.focusorb.presentation

import com.kushal.focusorb.insights.FocusStar
import com.kushal.focusorb.insights.focusStar
import com.kushal.focusorb.insights.starTier
import com.kushal.focusorb.sync.core.sessionUuid
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

/**
 * A star the watch has collected.
 *
 * @param session When its session started, which is also the session's name. Null for stars from before the watch
 *   remembered this.
 * @param distractions Null for the same old stars.
 * @param exact How many minutes. Null for old stars, which had one of four lengths, so their size tells.
 */
data class EarnedStar(val size: StarSize, val session: Long? = null, val distractions: Int? = null, val exact: Int? = null) {
    val minutes get() = exact ?: intArrayOf(20, 30, 40, 60)[size.ordinal]

    /** @param index Its place among all stars. It gives an old star a shape and a spot that stay the same. */
    fun inTheSky(index: Int): FocusStar = focusStar(
        UUID.fromString(sessionUuid(session ?: -(index + 1L))), minutes, distractions ?: 1)
}

/**
 * How the stars are kept. The list of sizes is what every version of the app has written, and these stars exist
 * nowhere else, so it stays exactly as it was. What is known about newer stars is in a second list beside it.
 * An older or broken second list can then never cost a star.
 */
internal object StarStorage {
    fun sizes(stars: List<EarnedStar>): String = stars.joinToString(",") { it.size.name }

    /** For each star with a session: its place in the list, the session, how many distractions it had, and its minutes. */
    fun sessions(stars: List<EarnedStar>): String = stars.withIndex().filter { it.value.session != null }
        .joinToString(",") { (i, star) -> "$i:${star.session}:${star.distractions ?: 0}:${star.minutes}" }

    fun read(sizes: String?, sessions: String?): List<EarnedStar> {
        val known = sessions.orEmpty().split(",").mapNotNull { entry ->
            val parts = entry.split(":").mapNotNull { it.toLongOrNull() }
            if (parts.size == 4) parts[0].toInt() to parts else null
        }.toMap()
        return sizes.orEmpty().split(",").mapNotNull { name -> StarSize.entries.firstOrNull { it.name == name } }
            .mapIndexed { i, size ->
                // Minutes that don't fit the size belong to another star, so nothing else in that entry is right either.
                val more = known[i]?.takeIf { it[3] in 1..1440 && starTier(it[3].toInt()).ordinal == size.ordinal }
                EarnedStar(size, more?.get(1), more?.get(2)?.toInt(), more?.get(3)?.toInt())
            }
    }
}

/** The stars of one month, or older ones of which the date isn't known. */
data class Sky(val title: String, val stars: List<Pair<EarnedStar, FocusStar>>) {
    val minutes = stars.sumOf { it.first.minutes }
}

/** More than this in one sky would be a crowd. It only matters for the stars without a date. */
private const val MOST = 30

/** All skies, oldest first. A new star never moves an older one to another sky. */
fun skies(stars: List<EarnedStar>, now: Instant, zone: ZoneId): List<Sky> {
    val placed = stars.mapIndexed { i, star -> star to star.inTheSky(i) }
    val earlier = placed.filter { it.first.session == null }.chunked(MOST).map { Sky("Earlier", it) }
    val thisYear = YearMonth.from(now.atZone(zone)).year
    val months = placed.filter { it.first.session != null }
        .groupBy { YearMonth.from(Instant.ofEpochMilli(it.first.session!!).atZone(zone)) }.toSortedMap()
        .map { (month, own) ->
            val name = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            Sky(if (month.year == thisYear) name else "$name ${month.year}", own)
        }
    return earlier + months
}

internal fun hoursAndMinutes(minutes: Int): String = listOfNotNull(
    (minutes / 60).takeIf { it > 0 }?.let { "$it h" }, (minutes % 60).takeIf { it > 0 || minutes == 0 }?.let { "$it min" }).joinToString(" ")

package com.kushal.focusorb.ui

import com.kushal.focusorb.SessionHistoryStore.Entry
import com.kushal.focusorb.sync.core.Outcome
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One line of the list under the sky. */
internal sealed interface SessionLine {
    /** @param focused Minutes of the sessions finished that day. */
    data class Day(val date: LocalDate, val focused: Int) : SessionLine
    data class Session(val entry: Entry) : SessionLine
}

/** The clock time where the session was started, also when the phone has travelled since. */
internal val Entry.began: LocalDateTime
    get() = Instant.ofEpochMilli(sessionId).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds)).toLocalDateTime()

/** Newest day first, and the newest session first within a day. */
internal fun sessionLines(entries: List<Entry>): List<SessionLine> =
    entries.sortedByDescending { it.sessionId }.groupBy { it.began.toLocalDate() }.toSortedMap(reverseOrder())
        .flatMap { (date, sessions) ->
            listOf(SessionLine.Day(date, sessions.filter { it.outcome == Outcome.COMPLETED }.sumOf { it.plannedMinutes })) +
                sessions.map(SessionLine::Session)
        }

internal fun dayName(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> date.format(DateTimeFormatter.ofPattern(if (date.year == today.year) "EEEE d MMMM" else "d MMMM yyyy"))
}

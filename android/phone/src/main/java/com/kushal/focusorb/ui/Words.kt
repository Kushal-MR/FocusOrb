package com.kushal.focusorb.ui

import com.kushal.focusorb.insights.FocusDay

internal fun duration(minutes: Long): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0L -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

internal fun count(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"

/** Rounded up, so a fresh 20 minutes reads 20:00 and 00:00 means it is really over. */
internal fun clock(remainingMs: Long): String {
    val seconds = (remainingMs + 999) / 1000
    return "${(seconds / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
}

/**
 * Average focus on the days you focused at all. Days off are left out: they
 * would pull "your usual" down to a number you never actually do.
 * Null until there are three such days, because two aren't a habit.
 */
internal fun usualMinutes(pastDays: List<FocusDay>): Long? {
    val active = pastDays.map { it.focusedMinutes }.filter { it > 0 }
    return if (active.size < 3) null else Math.round(active.average())
}

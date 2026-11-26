package com.kushal.focusorb.spike

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A stretch of time. A sleep session reduced to the only thing the maths needs. */
data class Span(val start: Instant, val end: Instant) {
    val duration: Duration get() = Duration.between(start, end)
    operator fun contains(t: Instant): Boolean = !t.isBefore(start) && !t.isAfter(end)
}

/** How evenly heart-rate samples are spread. The spike's pass criteria are read from this. */
data class SampleStats(
    val count: Int,
    /** Longest silence between two consecutive samples. Null with fewer than 2 samples. */
    val largestGap: Duration?,
    /** When that longest silence began — so you can see *where* in the night the watch went quiet. */
    val largestGapAt: Instant?,
    /** The typical spacing. Should be ~2 min if OHealth samples every 2 minutes. */
    val medianInterval: Duration?,
    /** How many silences were longer than the threshold (15 min). */
    val longGaps: Int,
)

/**
 * The spike's maths, kept free of any Android or Health Connect types.
 *
 * Why separate: everything here is deterministic — same input, same output —
 * so it can be unit-tested on the PC in milliseconds (see NightReportTest).
 * The Health Connect code is the opposite: it needs a phone, permissions and
 * real data. Keeping the two apart means bugs in the maths get caught by tests
 * instead of by squinting at a phone screen. The real app will use the same split.
 */
object NightReport {

    val LONG_GAP: Duration = Duration.ofMinutes(15)

    /**
     * The window that counts as "the night ending on the morning of [date]":
     * 18:00 the evening before → 14:00 on [date], in local time.
     *
     * Deliberately wide so late nights and lie-ins are caught. A nap after
     * 14:00 falls outside it, which is what we want. Computed in *local* time
     * and only then turned into instants — that is the time-zone lesson from
     * the design review in miniature.
     */
    fun nightWindow(date: LocalDate, zone: ZoneId): Span = Span(
        start = date.minusDays(1).atTime(LocalTime.of(18, 0)).atZone(zone).toInstant(),
        end = date.atTime(LocalTime.of(14, 0)).atZone(zone).toInstant(),
    )

    fun sampleStats(times: List<Instant>, longGap: Duration = LONG_GAP): SampleStats {
        // Sort because Health Connect gives no ordering guarantee *across*
        // records, and distinct because two records can repeat a sample.
        val sorted = times.distinct().sorted()

        // zipWithNext pairs each element with the next: [a,b,c] → (a,b),(b,c).
        // Each pair is one gap; we keep its start time alongside its length.
        val gaps = sorted.zipWithNext { a, b -> a to Duration.between(a, b) }

        val largest = gaps.maxByOrNull { it.second }
        val lengths = gaps.map { it.second }.sorted()
        // Upper median for even counts — fine for "what's the typical spacing".
        val median = lengths.getOrNull(lengths.size / 2)

        return SampleStats(
            count = sorted.size,
            largestGap = largest?.second,
            largestGapAt = largest?.first,
            medianInterval = median,
            longGaps = gaps.count { it.second > longGap },
        )
    }

    /**
     * Gaps *between* sessions — the brief wake-ups that split one night into
     * several Health Connect records. Overlapping sessions count as zero gap.
     */
    fun sessionGaps(sessions: List<Span>): List<Duration> =
        sessions.sortedBy { it.start }.zipWithNext { a, b ->
            Duration.between(a.end, b.start).let { if (it.isNegative) Duration.ZERO else it }
        }

    /** Earliest start → latest end: the whole night, wake-ups included. */
    fun envelope(sessions: List<Span>): Span? =
        if (sessions.isEmpty()) null
        else Span(sessions.minOf { it.start }, sessions.maxOf { it.end })
}

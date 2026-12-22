package com.kushal.focusorb.insights

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

data class SleepSession(
    val id: String,
    val start: Instant,
    val end: Instant,
    val startOffsetSeconds: Int?,
    val endOffsetSeconds: Int?
) {
    internal val resolvedEndOffset: Int get() = endOffsetSeconds ?: startOffsetSeconds ?: 0
    internal val resolvedStartOffset: Int get() = startOffsetSeconds ?: resolvedEndOffset
}

data class SleepInterval(val start: Instant, val end: Instant)

data class SleepBlock(
    val start: Instant,
    val end: Instant,
    val startOffsetSeconds: Int,
    val endOffsetSeconds: Int,
    val sessionCount: Int,
    val intervals: List<SleepInterval>
) {
    val date: LocalDate get() = end.atOffset(ZoneOffset.ofTotalSeconds(endOffsetSeconds)).toLocalDate()
    val span: Duration get() = Duration.between(start, end)
    val inBedMinutes: Long get() = span.toMinutes()

    // Round after summing so short intervals don't each lose a partial minute.
    val asleepMinutes: Long
        get() = intervals.fold(Duration.ZERO) { total, interval ->
            total.plus(Duration.between(interval.start, interval.end))
        }.toMinutes()
}

data class SleepDay(val date: LocalDate, val night: SleepBlock?, val naps: List<SleepBlock>)

/** Keep grouping and tie-breaking in step with the backend NightRule. */
object NightRule {
    internal val splitGap: Duration = Duration.ofMinutes(90)
    private val minNight = Duration.ofHours(3)

    // Nobody sleeps this long. One broken session spanning months would otherwise swallow
    // every real night inside it.
    private val maxSession = Duration.ofHours(24)

    fun blocks(sessions: List<SleepSession>): List<SleepBlock> {
        val sorted = sessions.filter { Duration.between(it.start, it.end) <= maxSession }.sortedWith(
            compareBy<SleepSession> { it.start }.thenByDescending { it.end }.thenBy { it.id }
        )
        val blocks = mutableListOf<SleepBlock>()
        var index = 0
        while (index < sorted.size) {
            val blockStartIndex = index
            val first = sorted[index++]
            var last = first
            val intervals = mutableListOf(SleepInterval(first.start, first.end))
            while (index < sorted.size) {
                val next = sorted[index]
                // A nested session can't shorten the block or move the split threshold.
                if (next.start >= last.end.plus(splitGap)) break
                index++

                val tail = intervals.last()
                if (next.start > tail.end) {
                    intervals.add(SleepInterval(next.start, next.end))
                } else if (next.end > tail.end) {
                    intervals[intervals.lastIndex] = SleepInterval(tail.start, next.end)
                }
                if (next.end > last.end) last = next
            }
            blocks.add(
                SleepBlock(
                    first.start, last.end, first.resolvedStartOffset, last.resolvedEndOffset,
                    index - blockStartIndex, intervals.toList()
                )
            )
        }
        return blocks
    }

    fun days(blocks: List<SleepBlock>): Map<LocalDate, SleepDay> =
        blocks.groupBy { it.date }.toSortedMap().mapValues { (date, candidates) ->
            // maxByOrNull keeps the first maximum, so equal spans favor the earlier block.
            val night = candidates.filter { it.span >= minNight }.maxByOrNull { it.span }
            val naps = candidates.toMutableList()
            if (night != null) naps.remove(night)
            SleepDay(date, night, naps.toList())
        }

    fun calendar(sessions: List<SleepSession>, days: Int, today: LocalDate): List<SleepDay> {
        require(days >= 0)
        val byDate = days(blocks(sessions))
        return List(days) { index ->
            val date = today.minusDays((days - 1 - index).toLong())
            byDate[date] ?: SleepDay(date, null, emptyList())
        }
    }
}

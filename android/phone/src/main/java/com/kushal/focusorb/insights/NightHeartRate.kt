package com.kushal.focusorb.insights

import java.time.Duration
import java.time.Instant

data class HeartRatePoint(val time: Instant, val bpm: Double)

/** Heart rate during a night, or during a focus session. */
data class HeartRateLine(
    val segments: List<List<HeartRatePoint>>,
    val minBpm: Double?,
    val averageBpm: Double?,
    val count: Int
)

fun summarizeHeartRate(intervals: List<SleepInterval>, readings: List<HeartRatePoint>): HeartRateLine {
    val merged = readings.groupBy { it.time }.toSortedMap().map { (time, duplicates) ->
        HeartRatePoint(time, duplicates.map { it.bpm }.average())
    }
    val segments = mutableListOf<List<HeartRatePoint>>()
    val maxGap = Duration.ofMinutes(10)
    var index = 0
    for (interval in intervals) {
        var segment = mutableListOf<HeartRatePoint>()
        while (index < merged.size && merged[index].time < interval.start) index++
        while (index < merged.size && merged[index].time < interval.end) {
            val point = merged[index++]
            val previous = segment.lastOrNull()
            if (previous != null && Duration.between(previous.time, point.time) > maxGap) {
                segments.add(segment)
                segment = mutableListOf()
            }
            segment.add(point)
        }
        // Even a short wake break must break the line.
        if (segment.isNotEmpty()) segments.add(segment)
    }
    val points = segments.flatten()
    return HeartRateLine(
        segments, points.minOfOrNull { it.bpm },
        if (points.isEmpty()) null else points.map { it.bpm }.average(), points.size
    )
}

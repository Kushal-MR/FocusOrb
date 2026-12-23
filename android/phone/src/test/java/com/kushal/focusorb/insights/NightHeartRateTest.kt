package com.kushal.focusorb.insights

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class NightHeartRateTest {
    private fun time(minute: Int) = Instant.EPOCH.plusSeconds(minute * 60L)
    private fun point(minute: Int, bpm: Double) = HeartRatePoint(time(minute), bpm)
    private val night = SleepBlock(
        time(0), time(60), 0, 0, 2,
        listOf(SleepInterval(time(0), time(35)), SleepInterval(time(39), time(60)))
    )

    @Test fun emptyOrOutsideReadingsHaveNoStats() {
        val empty = HeartRateLine(emptyList(), null, null, 0)
        assertEquals(empty, summarizeHeartRate(night.intervals, emptyList()))
        assertEquals(empty, summarizeHeartRate(night.intervals, listOf(point(-1, 40.0), point(60, 45.0))))
    }

    @Test fun mergesDuplicateTimesBeforeStatsAndSplitsOnlyAtLongGapsOrWakeBreaks() {
        val readings = listOf(
            point(39, 65.0), point(34, 75.0), point(0, 57.0), point(10, 70.0),
            point(21, 72.0), point(0, 58.0), point(35, 15.0), point(60, 200.0), point(-1, 20.0)
        )
        val result = summarizeHeartRate(night.intervals, readings)
        assertEquals(
            listOf(
                listOf(point(0, 57.5), point(10, 70.0)),
                listOf(point(21, 72.0)),
                listOf(point(34, 75.0)),
                listOf(point(39, 65.0))
            ),
            result.segments
        )
        assertEquals(5, result.count)
        assertEquals(57.5, requireNotNull(result.minBpm), 0.0)
        assertEquals(67.9, requireNotNull(result.averageBpm), 1e-9)
    }
}

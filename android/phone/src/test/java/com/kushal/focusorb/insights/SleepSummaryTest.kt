package com.kushal.focusorb.insights

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class SleepSummaryTest {
    @Test fun emptyAndNapOnlyDaysHaveNoSleepAverages() {
        assertEquals(SleepSummary(null, 0, 0, null, null, null), summarizeSleep(emptyList()))
        val night = night(8, "23:30", "06:00", 0, 0)
        assertEquals(
            SleepSummary(null, 0, 1, null, null, null),
            summarizeSleep(listOf(SleepDay(night.date, null, listOf(night))))
        )
    }

    @Test fun oneNightUsesItsOwnOffsetsAndIgnoresMissingDays() {
        val night = night(8, "23:30", "07:00", 19_800, 23_400)
        assertEquals(
            SleepSummary(390.0, 1, 2, LocalTime.of(23, 30), LocalTime.of(7, 0), null),
            summarizeSleep(listOf(SleepDay(night.date, night, emptyList()), SleepDay(night.date.plusDays(1), null, emptyList())))
        )
    }

    @Test fun averagesAcrossMidnightAndUsesShorterClockDistance() {
        val first = night(8, "23:30", "06:00", 0, 0)
        val second = night(10, "00:30", "08:00", 19_800, 19_800)
        val third = night(11, "00:00", "07:00", -18_000, -18_000)
        fun day(night: SleepBlock) = SleepDay(night.date, night, emptyList())
        assertEquals(
            SleepSummary(420.0, 2, 2, LocalTime.MIDNIGHT, LocalTime.of(7, 0), null),
            summarizeSleep(listOf(day(first), day(second)))
        )
        assertEquals(
            SleepSummary(420.0, 3, 3, LocalTime.MIDNIGHT, LocalTime.of(7, 0), 20.0),
            summarizeSleep(listOf(day(first), day(second), day(third)))
        )
    }

    @Test fun opposingClockTimesHaveNoMeanDirection() {
        val first = night(8, "00:00", "06:00", 0, 0)
        val second = night(9, "12:00", "18:00", 0, 0)
        val days = listOf(first, second).map { SleepDay(it.date, it, emptyList()) }
        assertEquals(SleepSummary(360.0, 2, 2, null, null, null), summarizeSleep(days))
    }

    private fun night(day: Int, bed: String, wake: String, bedOffset: Int, wakeOffset: Int): SleepBlock {
        val date = LocalDate.of(2026, 12, day)
        val bedtime = LocalTime.parse(bed)
        val wakeTime = LocalTime.parse(wake)
        val wakeDate = if (wakeTime < bedtime) date.plusDays(1) else date
        val start = date.atTime(bedtime).toInstant(ZoneOffset.ofTotalSeconds(bedOffset))
        val end = wakeDate.atTime(wakeTime).toInstant(ZoneOffset.ofTotalSeconds(wakeOffset))
        return SleepBlock(start, end, bedOffset, wakeOffset, 1, listOf(SleepInterval(start, end)))
    }
}

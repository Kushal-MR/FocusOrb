package com.kushal.focusorb.insights

import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

data class SleepSummary(
    val averageAsleepMinutes: Double?,
    val recordedNights: Int,
    val daysAsked: Int,
    val averageBedtime: LocalTime?,
    val averageWakeTime: LocalTime?,
    val bedtimeRegularityMinutes: Double?
)

fun summarizeSleep(days: List<SleepDay>): SleepSummary {
    val nights = days.mapNotNull { it.night }
    val bedtimes = nights.map {
        it.start.atOffset(ZoneOffset.ofTotalSeconds(it.startOffsetSeconds)).toLocalTime()
    }
    val wakeTimes = nights.map {
        it.end.atOffset(ZoneOffset.ofTotalSeconds(it.endOffsetSeconds)).toLocalTime()
    }
    val bedtime = averageClockTime(bedtimes)
    val regularity = if (bedtime != null && nights.size >= 3) {
        bedtimes.map { time ->
            val seconds = abs(time.toSecondOfDay() - bedtime.toSecondOfDay())
            min(seconds, SECONDS_PER_DAY - seconds) / 60.0
        }.average()
    } else null

    return SleepSummary(
        if (nights.isEmpty()) null else nights.map { it.asleepMinutes }.average(),
        nights.size, days.size, bedtime, averageClockTime(wakeTimes), regularity
    )
}

private const val SECONDS_PER_DAY = 86_400
private const val FULL_CIRCLE = 2 * PI

private fun averageClockTime(times: List<LocalTime>): LocalTime? {
    // A clock wraps at midnight, so average directions on a circle instead of hours on a line.
    val angles = times.map { it.toSecondOfDay() * FULL_CIRCLE / SECONDS_PER_DAY }
    val x = angles.sumOf { cos(it) }
    val y = angles.sumOf { sin(it) }
    // Opposing clock times can cancel, leaving no average direction.
    if (hypot(x, y) < 1e-9) return null
    val seconds = (atan2(y, x) * SECONDS_PER_DAY / FULL_CIRCLE).roundToLong()
    return LocalTime.ofSecondOfDay((seconds + SECONDS_PER_DAY) % SECONDS_PER_DAY)
}

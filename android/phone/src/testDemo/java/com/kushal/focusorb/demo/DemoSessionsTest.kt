package com.kushal.focusorb.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DemoSessionsTest {
    @Test fun allThreeStartsStillBelongToTodayJustAfterMidnight() {
        val zone = ZoneId.of("Asia/Kolkata")
        val date = LocalDate.of(2026, 12, 25)
        val midnight = date.atStartOfDay(zone).toInstant()
        val now = midnight.plusSeconds(30 * 60)
        val starts = todaySessionStarts(now, zone)
        assertEquals(3, starts.map { it.toEpochMilli() }.distinct().size)
        assertTrue(starts.all { it.atZone(zone).toLocalDate() == date && it <= now })
        assertTrue(todaySessionStarts(midnight, zone).isEmpty())
        assertEquals(3, todaySessionStarts(midnight.plusMillis(2), zone).size)
    }
}

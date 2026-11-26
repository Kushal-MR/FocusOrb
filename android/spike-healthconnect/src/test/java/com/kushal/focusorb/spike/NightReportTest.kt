package com.kushal.focusorb.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class NightReportTest {

    private val t0 = Instant.parse("2026-11-25T18:00:00Z")
    private fun min(m: Long): Instant = t0.plus(Duration.ofMinutes(m))

    @Test
    fun `regular 2-minute samples have a 2-minute median and no long gaps`() {
        val stats = NightReport.sampleStats((0L..20L step 2).map(::min))

        assertEquals(11, stats.count)
        assertEquals(Duration.ofMinutes(2), stats.medianInterval)
        assertEquals(Duration.ofMinutes(2), stats.largestGap)
        assertEquals(0, stats.longGaps)
    }

    @Test
    fun `largest gap is found with its start time even when input is unsorted`() {
        // 30-minute silence starting at minute 4, input deliberately shuffled.
        val stats = NightReport.sampleStats(listOf(min(36), min(0), min(4), min(2), min(34)))

        assertEquals(Duration.ofMinutes(30), stats.largestGap)
        assertEquals(min(4), stats.largestGapAt)
        assertEquals(1, stats.longGaps)
    }

    @Test
    fun `duplicate samples from overlapping records are counted once`() {
        val stats = NightReport.sampleStats(listOf(min(0), min(2), min(2), min(4)))
        assertEquals(3, stats.count)
    }

    @Test
    fun `fewer than two samples have no gaps`() {
        val stats = NightReport.sampleStats(listOf(min(0)))
        assertEquals(1, stats.count)
        assertNull(stats.largestGap)
        assertNull(stats.medianInterval)
    }

    @Test
    fun `session gaps are measured between sorted sessions and overlaps are zero`() {
        val sessions = listOf(
            Span(min(300), min(420)),   // second chunk, given first
            Span(min(0), min(280)),     // 20-min wake-up before the next one
            Span(min(410), min(500)),   // overlaps the previous one
        )
        assertEquals(
            listOf(Duration.ofMinutes(20), Duration.ZERO),
            NightReport.sessionGaps(sessions),
        )
        assertEquals(Span(min(0), min(500)), NightReport.envelope(sessions))
    }

    @Test
    fun `night window spans 18h the evening before to 14h local`() {
        val zone = ZoneId.of("Asia/Kolkata") // UTC+5:30
        val w = NightReport.nightWindow(LocalDate.of(2026, 11, 26), zone)

        assertEquals(Instant.parse("2026-11-25T12:30:00Z"), w.start)
        assertEquals(Instant.parse("2026-11-26T08:30:00Z"), w.end)
    }
}

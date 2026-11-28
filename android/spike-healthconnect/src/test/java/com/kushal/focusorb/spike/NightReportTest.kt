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
    fun `a nested session cannot open a gap inside the surrounding session`() {
        val sessions = listOf(
            Span(min(240), min(720)), // 22:00 to 06:00
            Span(min(300), min(360)), // 23:00 to midnight
            Span(min(660), min(780)), // 05:00 to 07:00
        )
        assertEquals(listOf(Duration.ZERO, Duration.ZERO), NightReport.sessionGaps(sessions))
    }

    @Test
    fun `merge joins overlapping and touching spans but preserves awake gaps`() {
        val spans = listOf(Span(min(10), min(20)), Span(min(30), min(35)),
            Span(min(0), min(10)), Span(min(5), min(12)))
        assertEquals(listOf(Span(min(0), min(20)), Span(min(30), min(35))), NightReport.mergeSpans(spans))
    }

    @Test
    fun `inAnySpan includes session boundaries and excludes awake samples`() {
        val spans = listOf(Span(min(0), min(5)), Span(min(3), min(7)), Span(min(10), min(12)))
        val times = listOf(-1L, 0, 4, 7, 9, 10, 12, 13).map(::min)
        assertEquals(listOf(0L, 4, 7, 10, 12).map(::min), NightReport.inAnySpan(times, spans))
    }

    @Test
    fun `sleep stats combine all intra-session intervals and skip the awake gap`() {
        val spans = listOf(Span(min(0), min(6)), Span(min(4), min(24)), Span(min(120), min(150)))
        val times = listOf(150L, 120, 60, 24, 6, 4, 4, 2, 0).map(::min)
        val stats = NightReport.sampleStats(times, spans)

        // In-sleep intervals are 2, 2, 2, 18 and 30 minutes. The 96-minute break is awake.
        assertEquals(7, stats.count)
        assertEquals(Duration.ofMinutes(2), stats.medianInterval)
        assertEquals(Duration.ofMinutes(30), stats.largestGap)
        assertEquals(min(120), stats.largestGapAt)
        assertEquals(2, stats.longGaps)
    }

    @Test
    fun `night window spans 18h the evening before to 14h local`() {
        val zone = ZoneId.of("Asia/Kolkata") // UTC+5:30
        val w = NightReport.nightWindow(LocalDate.of(2026, 11, 26), zone)

        assertEquals(Instant.parse("2026-11-25T12:30:00Z"), w.start)
        assertEquals(Instant.parse("2026-11-26T08:30:00Z"), w.end)
    }
}

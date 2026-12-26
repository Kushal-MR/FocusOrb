package com.kushal.focusorb.sync.core

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class PlanningTest {
    private val id = sessionUuid(1)
    private fun row(i: Int) = Candidate(i.toLong(), "health", 100, 1)

    @Test fun burstBoundaries() {
        for ((count, sizes) in listOf(1000 to listOf(1000), 1001 to listOf(1000, 1),
            13040 to (List(13) { 1000 } + listOf(40)))) {
            var remaining = (1..count).map(::row)
            val observed = mutableListOf<Int>()
            while (remaining.isNotEmpty()) {
                val batch = plan(id, remaining)
                assertEquals(remaining.take(batch.size), batch)
                observed += batch.size
                remaining = remaining.drop(batch.size)
            }
            assertEquals(sizes, observed)
        }
    }

    @Test fun limitsIncludeEnvelopeCommasAndSamples() {
        val room = BYTE_LIMIT - prefix(id).length - 2
        val first = row(1).copy(bytes = room - 101)
        assertEquals(2, plan(id, listOf(first, row(2))).size)
        assertEquals(1, plan(id, listOf(first.copy(bytes = first.bytes + 1), row(2))).size)
        assertEquals(1, plan(id, listOf(first.copy(bytes = BYTE_LIMIT + 1), row(2))).size)
        assertEquals(5, plan(id, (1..6).map { row(it).copy(samples = 10_000) }).size)
        val invalid = row(2).copy(samples = 10_001)
        assertEquals(listOf(row(1)), plan(id, listOf(row(1), invalid)))
        assertEquals(listOf(invalid), plan(id, listOf(invalid, row(3))))
    }

    @Test fun lanesKeepTheirOwnOrder() {
        assertEquals(listOf(row(1), row(3)), plan(id, listOf(row(1), row(2).copy(lane = "event"), row(3))))
    }

    @Test fun aRewrittenRecordIsNotDeleted() {
        assertEquals(listOf("gone"), realDeletions(setOf("rewritten"), listOf("rewritten", "gone")))
    }

    @Test fun aDeletionIsDatedFromTheLastTimeWeLooked() {
        val scan = Instant.parse("2026-12-01T00:00:00Z")
        val later = scan.plusSeconds(60)
        val observed = later.plusSeconds(60)
        assertEquals(scan, deletedAfter(scan, null, observed))
        assertEquals(later, deletedAfter(scan, later, observed))
        assertEquals(later, deletedAfter(later, scan, observed))
    }

    @Test fun settingTheClockBackCapsDeletionsAtTheObservation() {
        val scan = Instant.parse("2026-12-01T08:00:00Z")
        val previous = Instant.parse("2026-12-01T20:00:00Z")
        val observed = Instant.parse("2026-12-01T09:00:00Z")
        assertEquals(observed, deletedAfter(scan, previous, observed))
        assertEquals(observed, deletedAfter(previous, null, observed))
        assertTrue(Instant.parse("2026-12-01T10:00:00Z") > deletedAfter(scan, previous, observed))
    }

    @Test fun httpActions() {
        for (code in 100..599) {
            val expected = when {
                code == 200 -> Action.ACCEPT
                code == 401 || code == 403 -> Action.PAUSE
                code in listOf(400, 409, 413, 415) -> Action.PARK
                else -> Action.RETRY // Includes 404 and redirects: a wrong address, not a bad batch.
            }
            assertEquals("HTTP $code", expected, decision(code))
        }
    }

    @Test fun windowsAndExpiryAfter45Days() {
        val oldest = Instant.parse("2025-09-26T00:00:00Z")
        val last = Instant.parse("2026-01-01T00:00:00Z")
        val end = Instant.parse("2026-02-15T00:00:00Z")
        assertEquals(Instant.parse("2025-12-30T00:00:00Z"), recoveryStart(last, oldest, end))
        assertEquals(oldest, recoveryStart(null, oldest, end))
        assertEquals(last.plusSeconds(7 * 86400), windowEnd(last, end))
        assertEquals(end, windowEnd(end.minusSeconds(1), end))
    }
}

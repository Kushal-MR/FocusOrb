package com.kushal.focusorb.insights

import com.kushal.focusorb.sync.core.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class FocusInsightsTest {
    private val day = LocalDate.of(2026, 12, 9)
    private val start = Instant.parse("2026-12-08T20:00:00Z")

    @Test fun emptyInputZeroFillsTheRange() {
        val result = focusInsights(emptyList(), day, day.plusDays(2))
        assertEquals(listOf(FocusDay(day, 0, 0, 0), FocusDay(day.plusDays(1), 0, 0, 0)), result.days)
        assertTrue(result.stars.isEmpty())
        assertTrue(result.mostDistractingApps.isEmpty())
        assertTrue(focusInsights(emptyList(), day, day).days.isEmpty())
    }

    @Test fun onlyCompletedSessionsCountAsFocusButAllInRangeContributeDistractions() {
        val done = session(1, 30, apps = mapOf("app.z" to 1, "app.a" to 1))
        val unfinished = session(2, 40, Outcome.UNFINISHED, mapOf("app.z" to 2))
        val open = session(3, 60, null, mapOf("app.b" to 3, "app.a" to 2))
        val canceled = session(4, 60, Outcome.CANCELLED, mapOf("app.last" to 1))
        // Same UTC day, but these starts have local dates outside the range.
        val excluded = session(5, 60, apps = mapOf("app.z" to 99)).copy(offsetSeconds = 0)
        val atExclusiveEnd = session(6, 60).copy(start = Instant.parse("2026-12-09T18:30:00Z"))
        val result = focusInsights(listOf(done, unfinished, open, canceled, excluded, atExclusiveEnd), day, day.plusDays(1))
        assertEquals(listOf(FocusDay(day, 30, 1, 10)), result.days)
        assertEquals(listOf(done.id), result.stars.map { it.sessionId })
        assertEquals(
            listOf(AppDistractions("app.a", 3), AppDistractions("app.b", 3), AppDistractions("app.z", 3), AppDistractions("app.last", 1)),
            result.mostDistractingApps
        )
    }

    @Test fun tiersRoundDownAndPositionsDependOnlyOnTheSessionUuid() {
        val lengths = listOf(0, 19, 20, 29, 30, 39, 40, 59, 60, 75)
        val sessions = lengths.mapIndexed { index, minutes -> session(index.toLong(), minutes) }
        val result = focusInsights(sessions, day, day.plusDays(1))
        assertEquals(
            listOf(
                StarTier.SMALL, StarTier.SMALL, StarTier.SMALL, StarTier.SMALL,
                StarTier.MEDIUM, StarTier.MEDIUM, StarTier.LARGE, StarTier.LARGE, StarTier.EPIC, StarTier.EPIC
            ),
            result.stars.map { it.tier }
        )
        assertEquals(result.stars.size, result.stars.map { it.x to it.y }.toSet().size)
        for ((index, star) in result.stars.withIndex()) {
            assertTrue(star.x in 0.0..1.0 && star.y in 0.0..1.0)
            assertEquals(star, focusInsights(listOf(sessions[index]), day, day.plusDays(1)).stars.single())
        }
        val changedLength = sessions[0].copy(plannedMinutes = 60)
        assertEquals(
            result.stars.first().copy(tier = StarTier.EPIC, minutes = 60, flawless = true),
            focusInsights(listOf(changedLength), day, day.plusDays(1)).stars.single()
        )
    }

    private fun session(id: Long, minutes: Int, outcome: Outcome? = Outcome.COMPLETED, apps: Map<String, Int> = emptyMap()) =
        FocusSession(UUID(0, id), start.plusSeconds(id), 19_800, minutes, outcome, apps.values.sum(), apps)

    @Test fun aFlawlessStarNeedsFortyMinutesAndNoDistractions() {
        assertTrue(isFlawless(40, 0))
        assertTrue(!isFlawless(39, 0) && !isFlawless(60, 1))
    }
}

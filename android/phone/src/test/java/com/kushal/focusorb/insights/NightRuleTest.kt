package com.kushal.focusorb.insights

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class NightRuleTest {
    @Test fun matchesSharedCases() {
        val json = requireNotNull(javaClass.getResourceAsStream("/night-rule-cases.json"))
            .bufferedReader().use { it.readText() }
        val cases = JSONArray(json).objects()
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val sessions = case.getJSONArray("sessions").objects().map {
                SleepSession(
                    it.getString("id"), Instant.parse(it.getString("start")), Instant.parse(it.getString("end")),
                    it.nullableInt("startOffsetSeconds"), it.nullableInt("endOffsetSeconds")
                )
            }
            val actual = JSONArray(NightRule.days(NightRule.blocks(sessions)).values.map { day ->
                JSONObject().put("date", day.date.toString())
                    .put("night", day.night?.toJson() ?: JSONObject.NULL)
                    .put("naps", JSONArray(day.naps.map { it.toJson() }))
            })
            val expected = case.getJSONArray("days")
            assertEquals(case.getString("name"), plain(expected), plain(actual))
        }
    }

    @Test fun calendarPadsMissingDatesAndGroupsBeforeTrimming() {
        val first = SleepSession(
            "first", Instant.parse("2026-12-08T22:00:00Z"), Instant.parse("2026-12-08T23:40:00Z"), 0, 0
        )
        val last = SleepSession(
            "last", Instant.parse("2026-12-09T00:30:00Z"), Instant.parse("2026-12-09T03:00:00Z"), 0, 0
        )
        val outside = SleepSession(
            "outside", Instant.parse("2026-12-11T01:00:00Z"), Instant.parse("2026-12-11T05:00:00Z"), 0, 0
        )
        val today = LocalDate.of(2026, 12, 10)
        val result = NightRule.calendar(listOf(outside, last, first), 2, today)
        assertEquals(listOf(today.minusDays(1), today), result.map { it.date })
        assertEquals(first.start, result[0].night?.start)
        assertEquals(SleepDay(today, null, emptyList()), result[1])
        assertEquals(emptyList<SleepDay>(), NightRule.calendar(emptyList(), 0, today))
    }

    // Android's JSON classes have no content comparison, so compare ordinary maps
    // and lists. Numbers become Long because JSON has no Int or Long of its own.
    private fun plain(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
        is JSONArray -> List(value.length()) { plain(value.get(it)) }
        is Number -> value.toLong()
        else -> value
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    private fun JSONObject.nullableInt(key: String): Int? = if (isNull(key)) null else getInt(key)

    private fun SleepBlock.toJson(): JSONObject = JSONObject()
        .put("start", start.toString())
        .put("end", end.toString())
        .put("startOffsetSeconds", startOffsetSeconds)
        .put("endOffsetSeconds", endOffsetSeconds)
        .put("asleepMinutes", asleepMinutes)
        .put("inBedMinutes", inBedMinutes)
        .put("sessionCount", sessionCount)
        .put("intervals", JSONArray(intervals.map {
            JSONObject().put("start", it.start.toString()).put("end", it.end.toString())
        }))
}

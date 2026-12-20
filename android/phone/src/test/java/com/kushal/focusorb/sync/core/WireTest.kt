package com.kushal.focusorb.sync.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WireTest {
    @Test fun precisionIdentityAndOutcomes() {
        assertEquals("2026-01-01T00:00:00.123456Z", timestamp(Instant.parse("2026-01-01T00:00:00.123456999Z")))
        assertEquals("fbf83b7a-3851-36e6-8e40-933cf4b85a97", sessionUuid(1))
        assertNotEquals(sessionUuid(1), sessionUuid(2))
        assertEquals(listOf("completed", "shattered", "cancelled", "expired", "unfinished"), Outcome.entries.map { it.wire })
    }

    @Test fun apiExample() {
        val expected = JSONArray(requireNotNull(javaClass.getResource("/ingestion-items.json")).readText())
        fun t(text: String) = Instant.parse(text)
        val modified = t("2026-12-09T01:03:00Z")
        val origin = "com.heytap.health.international"
        val reading = t("2026-12-08T23:00:00Z")
        val focusStart = t("2026-12-09T04:00:00Z").toEpochMilli()
        val actual = listOf(
            Wire.sleep(Metadata("sleep-241", origin, modified), Interval(t("2026-12-08T18:00:00Z"),
                t("2026-12-09T01:00:00Z"), 19800, 19800), null),
            Wire.heart(Metadata("hr-921", origin, modified), Interval(reading, reading, 19800, 19800), listOf(reading to 58L)),
            Wire.resting(Metadata("rest-18", origin, t("2026-12-09T03:01:00Z")), t("2026-12-09T03:00:00Z"), 19800, 61),
            Wire.delete("heart_rate", "hr-920", t("2026-12-09T03:02:00Z")),
            Wire.gap("sleep", t("2026-11-09T00:00:00Z"), t("2026-12-09T00:00:00Z")),
            Wire.focus(focusStart, t("2026-12-09T04:25:00Z").toEpochMilli(), 19800, 25, Outcome.COMPLETED, 1,
                JSONObject().put("com.instagram.android", 1)))
        actual.forEachIndexed { index, item ->
            assertEquals("Item $index", plain(expected.getJSONObject(index)), plain(JSONObject(item.toString())))
        }
    }

    /** Plain maps and lists compare by content. Android's JSONObject has no such comparison. */
    private fun plain(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { plain(value.get(it)) }
        is Number -> value.toLong()
        else -> value
    }

    @Test fun deletionsUseCursorType() {
        for (type in listOf("sleep", "heart_rate", "resting_heart_rate"))
            assertEquals(type, Wire.delete(type, "x", Instant.EPOCH).getString("recordType"))
    }
}

package com.kushal.focusorb.sync.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

fun timestamp(time: Instant): String = time.truncatedTo(ChronoUnit.MICROS).toString()
fun sessionUuid(id: Long): String = UUID.nameUUIDFromBytes("focusorb:watch-session:$id".toByteArray()).toString()

enum class Outcome { COMPLETED, SHATTERED, CANCELLED, EXPIRED, UNFINISHED;
    val wire: String get() = name.lowercase()
    /** The phone lost contact with the watch and could only assume how the session ended. */
    val isGuess: Boolean get() = this == EXPIRED || this == UNFINISHED
}

fun obj(vararg fields: Pair<String, Any?>) = JSONObject().apply {
    for ((key, value) in fields) put(key, value ?: JSONObject.NULL)
}

data class Metadata(val id: String, val origin: String, val modified: Instant) {
    fun fields() = obj("hcId" to id, "dataOrigin" to origin, "hcLastModified" to timestamp(modified))
}

data class Interval(val start: Instant, val end: Instant, val startOffset: Int?, val endOffset: Int?) {
    fun fields(meta: Metadata): JSONObject = meta.fields()
        .put("startTime", timestamp(start)).put("endTime", timestamp(end))
        .put("startZoneOffsetS", startOffset ?: JSONObject.NULL)
        .put("endZoneOffsetS", endOffset ?: JSONObject.NULL)
}

object Wire {
    fun sleep(meta: Metadata, interval: Interval, stages: JSONArray?) = interval.fields(meta)
        .put("type", "hc_sleep_upsert").put("stages", stages ?: JSONObject.NULL)

    fun heart(meta: Metadata, interval: Interval, samples: List<Pair<Instant, Long>>) =
        obj("type" to "hc_heart_rate_upsert", "record" to interval.fields(meta),
            "samples" to JSONArray().apply {
                samples.forEach { (time, bpm) -> put(obj("sampleTime" to timestamp(time), "bpm" to bpm)) }
            })

    fun resting(meta: Metadata, time: Instant, offset: Int?, bpm: Long) = meta.fields()
        .put("type", "hc_resting_heart_rate_upsert").put("time", timestamp(time))
        .put("zoneOffsetS", offset ?: JSONObject.NULL).put("bpm", bpm)

    fun delete(type: String, id: String, observed: Instant) = obj("type" to "hc_delete",
        "recordType" to type, "hcId" to id, "observedAt" to timestamp(observed))

    fun gap(type: String, start: Instant, end: Instant) = obj("type" to "sync_gap",
        "recordType" to type, "windowStart" to timestamp(start), "windowEnd" to timestamp(end))

    fun focus(id: Long, end: Long, offset: Int, minutes: Int, outcome: Outcome, hits: Int, apps: JSONObject) =
        obj("type" to "focus_session", "sessionId" to sessionUuid(id),
            "startedAt" to timestamp(Instant.ofEpochMilli(id)), "endedAt" to timestamp(Instant.ofEpochMilli(end)),
            "zoneOffsetS" to offset, "plannedMinutes" to minutes, "outcome" to outcome.wire,
            "distractions" to hits, "distractionsPerApp" to apps, "startedBy" to "watch")
}

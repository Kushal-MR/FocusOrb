package com.kushal.focusorb.spike

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Glue: reads Health Connect through [HealthReader], runs the numbers through
 * [NightReport], and turns the result into text for the screen and a JSON line
 * for the log file. Both the screen and [MorningWorker] use it, so a manual run
 * and a background run measure exactly the same thing.
 */
class Reporter(private val context: Context) {

    companion object {
        const val OHEALTH = "com.heytap.health.international"
        private const val LOG_FILE = "spike-log.jsonl"
        private const val PREFS = "spike"
        private const val KEY_TOKEN = "changes_token"
        // The worker and the screen have separate reporters but advance the same token.
        private val changesMutex = Mutex()

        fun appendLog(context: Context, entry: JSONObject) {
            File(context.filesDir, LOG_FILE).appendText(entry.toString() + "\n")
        }
    }

    private val zone: ZoneId = ZoneId.systemDefault()
    private val reader = HealthReader(context)

    // ── One night ───────────────────────────────────────────────────────

    /** The night ending on the morning of [date]: human-readable text + JSON. */
    suspend fun night(date: LocalDate): Pair<String, JSONObject> {
        val window = NightReport.nightWindow(date, zone)
        val data = reader.readNight(window)

        val sessions = data.sessions.sortedBy { it.startTime }
        val spans = sessions.map { Span(it.startTime, it.endTime) }
        val gaps = NightReport.sessionGaps(spans)
        val byOrigin = data.heartRate.groupBy { it.metadata.dataOrigin.packageName }
        val origins = byOrigin.keys.sortedWith(compareBy<String> { it != OHEALTH }.thenBy { it })
        val hrByOrigin = JSONObject()

        val text = buildString {
            appendLine("NIGHT ending ${date} (window ${fmt(window.start)} → ${fmt(window.end)})")
            appendLine("Sleep sessions: ${sessions.size}")
            sessions.forEach {
                appendLine(
                    "  ${fmt(it.startTime)} → ${fmt(it.endTime)}  ${hm(Duration.between(it.startTime, it.endTime))}" +
                        "  stages=${it.stages.size}  from=${it.metadata.dataOrigin.packageName}" +
                        "  written=${fmt(it.metadata.lastModifiedTime)}"
                )
            }
            if (gaps.isNotEmpty()) appendLine("  gaps between sessions: ${gaps.joinToString { hm(it) }}")
            NightReport.envelope(spans)?.let {
                appendLine("  sleep envelope (includes awake gaps): ${fmt(it.start)} → ${fmt(it.end)}")
            }
            appendLine()
            appendLine("Heart rate: ${data.heartRate.size} records")
            if (OHEALTH !in byOrigin) appendLine("  OHealth (pass criteria): no HR records")
            for (origin in origins) {
                val records = byOrigin.getValue(origin)
                // One record can hold many samples. Another app's samples could hide an OHealth gap.
                val samples = records.flatMap { record -> record.samples.map { it.time } }
                val inWindow = NightReport.sampleStats(samples.filter { it in window })
                val inSleep = if (spans.isEmpty()) null else NightReport.sampleStats(samples, spans)
                val lastWritten = records.maxOf { it.metadata.lastModifiedTime }
                val label = if (origin == OHEALTH) "OHealth (pass criteria): $origin" else origin
                appendLine("  $label: ${records.size} records")
                appendLine("    in window: ${statsLine(inWindow)}")
                appendLine("    during sleep: ${inSleep?.let(::statsLine) ?: "no sleep session"}")
                appendLine("    last HR write: ${fmt(lastWritten)}")
                hrByOrigin.put(origin, JSONObject()
                    .put("records", records.size)
                    .put("window", statsJson(inWindow))
                    .put("sleep", inSleep?.let(::statsJson) ?: JSONObject.NULL)
                    .put("lastWritten", lastWritten.toString()))
            }
            appendLine("Resting HR: ${data.resting.map { it.beatsPerMinute }}")
        }

        val json = JSONObject()
            .put("night", date.toString())
            .put("sessions", JSONArray(sessions.map { sessionJson(it) }))
            .put("sessionGapsMin", JSONArray(gaps.map { it.toMinutes() }))
            .put("hrRecords", data.heartRate.size)
            .put("hrByOrigin", hrByOrigin)
            .put("restingHr", JSONArray(data.resting.map { it.beatsPerMinute }))
        return text to json
    }

    // ── Environment: availability, features, permissions, history depth ─

    suspend fun environment(): String = buildString {
        appendLine("Health Connect: ${HealthReader.sdkStatusName(context)}")
        if (!HealthReader.isAvailable(context)) return@buildString
        val granted = reader.granted()
        appendLine("Feature history: ${reader.historyFeature()}  background: ${reader.backgroundFeature()}")
        appendLine("Granted: ${granted.joinToString { it.substringAfterLast('.') }.ifEmpty { "nothing" }}")
        appendLine("Usage access (OHealth opens): ${hasUsageAccess()}")
        if (HealthReader.CORE_PERMISSIONS.all { it in granted }) {
            appendLine("Oldest sleep: ${reader.oldest(SleepSessionRecord::class) { it.startTime }?.let(::fmt)}")
            appendLine("Oldest HR: ${reader.oldest(HeartRateRecord::class) { it.startTime }?.let(::fmt)}")
            appendLine("Oldest resting HR: ${reader.oldest(RestingHeartRateRecord::class) { it.time }?.let(::fmt)}")
        }
    }

    fun permissionsToRequest(): Set<String> = reader.permissionsToRequest()

    // ── The morning check (what the background job logs every day) ─────

    /**
     * Last night's report + what changed since yesterday's token + when OHealth
     * was opened, appended as one JSON line. [mode] is "background" or "manual",
     * so the log shows which runs happened without the app being opened.
     */
    suspend fun morningCheck(mode: String): JSONObject {
        val runAt = Instant.now()
        val entry = JSONObject().put("runAt", runAt.toString()).put("mode", mode)
        try {
            val today = LocalDate.now(zone)
            entry.put("report", night(today).second)
            entry.put("changes", changesJson())
            // If OHealth's data was written *before* OHealth was ever opened
            // this morning, the sync happened in the background on its own.
            val since = NightReport.nightWindow(today, zone).start
            entry.put("ohealthOpenedAt", ohealthOpens(since, runAt)?.let { JSONArray(it.map(Instant::toString)) } ?: JSONObject.NULL)
        } catch (e: Exception) {
            // Log failures too — "background read threw SecurityException"
            // is a result worth recording, not something to hide.
            entry.put("error", "${e::class.simpleName}: ${e.message}")
        }
        appendLog(context, entry)
        return entry
    }

    private suspend fun changesJson(): JSONObject = changesMutex.withLock {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = prefs.getString(KEY_TOKEN, null)
        val json = JSONObject()
        val next: String = if (old == null) {
            json.put("note", "first run — token created")
            reader.newChangesToken()
        } else {
            val c = reader.changesSince(old)
            json.put("upserts", JSONObject(c.upserts as Map<*, *>))
                .put("deletions", c.deletions)
                .put("tokenExpired", c.tokenExpired)
            c.nextToken ?: reader.newChangesToken()
        }
        prefs.edit().putString(KEY_TOKEN, next).apply()
        json
    }

    fun log(): String = File(context.filesDir, LOG_FILE).takeIf { it.exists() }?.readText() ?: ""

    // ── Usage access: when was OHealth opened? ──────────────────────────

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    /** Times OHealth came to the foreground, or null if usage access isn't granted. */
    private fun ohealthOpens(from: Instant, to: Instant): List<Instant>? {
        if (!hasUsageAccess()) return null
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val events = usm.queryEvents(from.toEpochMilli(), to.toEpochMilli())
        val event = UsageEvents.Event()
        val opens = mutableListOf<Instant>()
        while (events.getNextEvent(event)) {
            if (event.packageName == OHEALTH && event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                opens += Instant.ofEpochMilli(event.timeStamp)
            }
        }
        return opens
    }

    // ── Formatting ──────────────────────────────────────────────────────

    private val timeFmt = DateTimeFormatter.ofPattern("yyyy MMM d HH:mm")
    private fun fmt(t: Instant): String = timeFmt.format(t.atZone(zone))
    private fun hm(d: Duration): String = "%dh%02dm".format(d.toHours(), d.toMinutes() % 60)

    private fun statsLine(s: SampleStats): String =
        "${s.count} samples, median every ${s.medianInterval?.let(::minSec)}, " +
            "largest gap ${s.largestGap?.let(::minSec)} at ${s.largestGapAt?.let(::fmt)}, " +
            "${s.longGaps} gaps >15m"

    private fun minSec(d: Duration): String = "${d.toMinutes()}m${d.seconds % 60}s"

    private fun statsJson(s: SampleStats) = JSONObject()
        .put("count", s.count)
        .put("medianSec", s.medianInterval?.seconds ?: JSONObject.NULL)
        .put("largestGapSec", s.largestGap?.seconds ?: JSONObject.NULL)
        .put("largestGapAt", s.largestGapAt?.toString() ?: JSONObject.NULL)
        .put("longGaps", s.longGaps)

    private fun sessionJson(s: SleepSessionRecord) = JSONObject()
        .put("start", s.startTime.toString())
        .put("end", s.endTime.toString())
        .put("offset", s.startZoneOffset?.toString() ?: JSONObject.NULL)
        .put("stages", s.stages.size)
        .put("origin", s.metadata.dataOrigin.packageName)
        .put("id", s.metadata.id)
        .put("written", s.metadata.lastModifiedTime.toString())
}

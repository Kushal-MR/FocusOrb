package com.kushal.focusorb.sync.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.kushal.focusorb.sync.core.*
import com.kushal.focusorb.sync.db.*
import com.kushal.focusorb.sync.work.SyncWork
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import kotlin.reflect.KClass

val types: Map<String, KClass<out Record>> = mapOf("sleep" to SleepSessionRecord::class, "heart_rate" to HeartRateRecord::class,
    "resting_heart_rate" to RestingHeartRateRecord::class)
val historyPermission = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
val backgroundPermission = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

fun permissions(client: HealthConnectClient) = buildSet {
    types.values.forEach { add(HealthPermission.getReadPermission(it)) }
    fun available(feature: Int) = client.features.getFeatureStatus(feature) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    if (available(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)) add(historyPermission)
    if (available(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) add(backgroundPermission)
}

private fun encode(record: Record): JSONObject {
    val meta = Metadata(record.metadata.id, record.metadata.dataOrigin.packageName, record.metadata.lastModifiedTime)
    return when (record) {
        is HeartRateRecord -> Wire.heart(meta, Interval(record.startTime, record.endTime,
            record.startZoneOffset?.totalSeconds, record.endZoneOffset?.totalSeconds),
            record.samples.map { it.time to it.beatsPerMinute })
        is SleepSessionRecord -> Wire.sleep(meta, Interval(record.startTime, record.endTime,
            record.startZoneOffset?.totalSeconds, record.endZoneOffset?.totalSeconds),
            if (record.stages.isEmpty()) null else JSONArray().apply {
                record.stages.forEach { put(obj("startTime" to timestamp(it.startTime),
                    "endTime" to timestamp(it.endTime), "stage" to it.stage)) }
            })
        is RestingHeartRateRecord -> Wire.resting(meta, record.time, record.zoneOffset?.totalSeconds, record.beatsPerMinute)
        else -> error("Unexpected Health Connect record")
    }
}

class Collector(private val context: Context, private val client: HealthConnectClient, private val box: Outbox) {
    suspend fun collect() {
        val granted = client.permissionController.getGrantedPermissions()
        if (backgroundPermission !in granted) {
            box.dao.save(Status("health", "Background Health Connect access required"))
            return
        }
        val missing = mutableListOf<String>()
        for ((name, type) in types) {
            if (box.dao.count() > PRESSURE_LIMIT) {
                SyncWork.send(context)
                break
            }
            val cursor = box.dao.cursor(name)
            if (HealthPermission.getReadPermission(type) !in granted ||
                (cursor?.phase != "incremental" && historyPermission !in granted)) {
                missing += name
                continue
            }
            if (!drain(name, type, cursor, historyPermission in granted)) missing += name
        }
        box.dao.save(Status("health", if (missing.isEmpty()) "" else "Read or history permission required for " + missing.joinToString()))
    }

    private suspend fun <T : Record> begin(name: String, type: KClass<T>, old: Cursor?): Cursor {
        // A record rewritten during the scan is picked up again by this token.
        val token = client.getChangesToken(ChangesTokenRequest(setOf(type)))
        val end = Instant.now()
        val last = old?.lastSuccess?.let(Instant::parse)
        val oldest = if (last != null) end else {
            val first = client.readRecords(ReadRecordsRequest(recordType = type,
                timeRangeFilter = TimeRangeFilter.before(end), ascendingOrder = true, pageSize = 1)).records.firstOrNull()
            when (first) {
                is HeartRateRecord -> first.startTime
                is SleepSessionRecord -> first.startTime
                is RestingHeartRateRecord -> first.time
                else -> end
            }
        }
        val start = recoveryStart(last, oldest, end).toString()
        return Cursor(name, token, if (old == null) "backfill" else "recovery", start, start,
            end.toString(), old?.lastSuccess).also { box.checkpoint(it, emptyList()) }
    }

    private suspend fun <T : Record> drain(name: String, type: KClass<T>, initial: Cursor?, history: Boolean): Boolean {
        var cursor = initial ?: begin(name, type, null)
        while (true) {
            if (box.dao.count() > PRESSURE_LIMIT) {
                SyncWork.send(context)
                return true
            }
            val items = mutableListOf<JSONObject>()
            if (cursor.phase == "incremental") {
                val observed = Instant.now() // Before the read: whatever is deleted during it was still there now.
                val page = client.getChanges(cursor.token)
                if (page.changesTokenExpired) {
                    if (!history) return false
                    cursor = begin(name, type, cursor)
                    continue
                }
                val upserts = page.changes.filterIsInstance<UpsertionChange>()
                val deletions = page.changes.filterIsInstance<DeletionChange>().map { it.recordId }
                upserts.forEach { items += encode(it.record) }
                val since = deletedAfter(Instant.parse(cursor.end), cursor.lastSuccess?.let(Instant::parse), observed)
                realDeletions(upserts.map { it.record.metadata.id }.toSet(), deletions)
                    .forEach { items += Wire.delete(name, it, since) }
                cursor = cursor.copy(token = page.nextChangesToken,
                    lastSuccess = if (page.hasMore) cursor.lastSuccess else observed.toString())
                box.checkpoint(cursor, items)
                if (items.isNotEmpty()) SyncWork.send(context)
                if (!page.hasMore) return true
            } else {
                val start = Instant.parse(cursor.position)
                val limit = Instant.parse(cursor.end)
                val end = windowEnd(start, limit)
                if (start < end) {
                    var pageToken: String? = null
                    do {
                        val page = client.readRecords(ReadRecordsRequest(recordType = type,
                            timeRangeFilter = TimeRangeFilter.between(start, end), pageToken = pageToken, pageSize = 1000))
                        page.records.forEach { items += encode(it) }
                        pageToken = page.pageToken
                    } while (pageToken != null)
                }
                if (end == limit && cursor.phase == "recovery") {
                    items += Wire.gap(name, Instant.parse(cursor.start), limit)
                }
                // Page tokens stay in this loop. After process death repeat only this window.
                cursor = cursor.copy(position = end.toString(), phase = if (end == limit) "incremental" else cursor.phase)
                box.checkpoint(cursor, items)
                if (items.isNotEmpty()) SyncWork.send(context)
            }
        }
    }
}

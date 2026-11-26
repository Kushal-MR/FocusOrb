package com.kushal.focusorb.spike

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import kotlin.reflect.KClass

/** Raw Health Connect records for one night window, untouched. */
class NightData(
    val sessions: List<SleepSessionRecord>,
    val heartRate: List<HeartRateRecord>,
    val resting: List<RestingHeartRateRecord>,
)

/** What changed since the last changes token — the incremental-sync preview. */
data class ChangeSummary(
    val upserts: Map<String, Int>,
    val deletions: Int,
    /** True when the token was too old (~30 days). Real sync must then re-read a window. */
    val tokenExpired: Boolean,
    val nextToken: String?,
)

/**
 * Every Health Connect call the spike makes, in one place.
 *
 * Health Connect is a database on the phone that OHealth writes into and we
 * read from. All calls are `suspend` because they cross into another process
 * (the Health Connect system service) — never call them on the main thread
 * without a coroutine.
 */
class HealthReader(context: Context) {

    private val client = HealthConnectClient.getOrCreate(context)

    companion object {
        /** One read permission per record type. */
        val CORE_PERMISSIONS = setOf(
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        )
        /** Without this, reads stop ~30 days before the first permission grant. */
        const val HISTORY = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        /** Without this, any read from a background worker throws SecurityException. */
        const val BACKGROUND = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

        /** Is Health Connect installed/usable at all? Call before anything else. */
        fun isAvailable(context: Context): Boolean =
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

        fun sdkStatusName(context: Context): String = when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> "available"
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "needs update"
            else -> "unavailable"
        }
    }

    // ── Features & permissions ──────────────────────────────────────────

    /**
     * History and background reads are *features* that older Health Connect
     * versions lack. Requesting a permission the device can't honour just
     * fails silently, so check first.
     */
    fun historyFeature(): Boolean = feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)
    fun backgroundFeature(): Boolean = feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)

    private fun feature(f: Int): Boolean =
        client.features.getFeatureStatus(f) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    fun permissionsToRequest(): Set<String> = buildSet {
        addAll(CORE_PERMISSIONS)
        if (historyFeature()) add(HISTORY)
        if (backgroundFeature()) add(BACKGROUND)
    }

    suspend fun granted(): Set<String> = client.permissionController.getGrantedPermissions()

    // ── Reads ───────────────────────────────────────────────────────────

    suspend fun readNight(window: Span): NightData = NightData(
        sessions = readAll(SleepSessionRecord::class, window),
        heartRate = readAll(HeartRateRecord::class, window),
        resting = readAll(RestingHeartRateRecord::class, window),
    )

    /**
     * Reads *every* record in the window, following page tokens.
     *
     * Health Connect returns at most [pageSize] records per call plus a
     * `pageToken` if there are more — the same cursor pattern most APIs use.
     * Forgetting the loop is a classic bug: it works in testing with little
     * data, then silently drops records once there is a lot.
     */
    private suspend fun <T : Record> readAll(type: KClass<T>, window: Span): List<T> {
        val out = mutableListOf<T>()
        var pageToken: String? = null
        do {
            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(window.start, window.end),
                    pageSize = 1000,
                    pageToken = pageToken,
                )
            )
            out += response.records
            pageToken = response.pageToken
        } while (pageToken != null)
        return out
    }

    /**
     * The oldest record of [type] this app is allowed to see. Run it before and
     * after granting the history permission: the difference *is* the history test.
     */
    suspend fun <T : Record> oldest(type: KClass<T>, timeOf: (T) -> Instant): Instant? {
        val response = client.readRecords(
            ReadRecordsRequest(
                recordType = type,
                timeRangeFilter = TimeRangeFilter.after(Instant.parse("2015-01-01T00:00:00Z")),
                ascendingOrder = true,
                pageSize = 1,
            )
        )
        // The library's shared "has a start time" interfaces are internal, so
        // the caller says how to get a time out of its record type.
        return response.records.firstOrNull()?.let(timeOf)
    }

    // ── Changes API (preview of Milestone 3's incremental sync) ─────────

    private val changeTypes = setOf(SleepSessionRecord::class, HeartRateRecord::class)

    suspend fun newChangesToken(): String =
        client.getChangesToken(ChangesTokenRequest(recordTypes = changeTypes))

    /**
     * Drains every change since [token]. Like paging, changes arrive in batches
     * (`hasMore`), and each batch hands back the token to continue from.
     */
    suspend fun changesSince(token: String): ChangeSummary {
        val upserts = mutableMapOf<String, Int>()
        var deletions = 0
        var current = token
        while (true) {
            val response = client.getChanges(current)
            if (response.changesTokenExpired) return ChangeSummary(upserts, deletions, true, null)
            for (change in response.changes) {
                when (change) {
                    is UpsertionChange -> {
                        val name = change.record::class.simpleName ?: "?"
                        upserts[name] = (upserts[name] ?: 0) + 1
                    }
                    is DeletionChange -> deletions++
                }
            }
            current = response.nextChangesToken
            if (!response.hasMore) break
        }
        return ChangeSummary(upserts, deletions, false, current)
    }
}

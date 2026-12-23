package com.kushal.focusorb.insights

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

sealed interface SleepResult<out T> {
    /** A history limit can leave the first readable date only partly covered. */
    data class Available<T>(val value: T, val earliestReadableDate: LocalDate? = null) : SleepResult<T>
    data class PermissionMissing(val permissions: Set<String>) : SleepResult<Nothing>
    object Unavailable : SleepResult<Nothing>
    data class Failed(val cause: Exception) : SleepResult<Nothing>
}

class SleepRepository(context: Context) {
    private val context = context.applicationContext

    /** One row per wake date, ending on [today], oldest first. */
    suspend fun nights(days: Int, today: LocalDate): SleepResult<List<SleepDay>> {
        require(days >= 0)
        return read(SleepSessionRecord::class) { client, granted ->
            val cutoff = historyCutoff(granted)
            val earliestDate = cutoff?.atZone(ZoneId.systemDefault())?.toLocalDate()

            // Even at UTC-18, a block ending on today's wake date ends before this boundary.
            // Include one split gap after it so an unseen session can't extend a returned block.
            val end = today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.MIN).plus(NightRule.splitGap)
            val sessions = when {
                days == 0 || (earliestDate != null && today < earliestDate) -> emptyList()
                else -> {
                    // A chain of sessions can extend arbitrarily far back. Read the accessible
                    // past before trimming wake dates so there's no artificial split at the start.
                    val filter = if (cutoff == null) TimeRangeFilter.before(end)
                        else TimeRangeFilter.between(cutoff, end)
                    client.readAll(SleepSessionRecord::class, filter).map { record ->
                        SleepSession(
                            record.metadata.id, record.startTime, record.endTime,
                            record.startZoneOffset?.totalSeconds, record.endZoneOffset?.totalSeconds
                        )
                    }
                }
            }
            SleepResult.Available(NightRule.calendar(sessions, days, today), earliestDate)
        }
    }

    suspend fun heartRate(night: SleepBlock) = heartRate(night.start, night.end, night.intervals)

    /** Heart rate during a focus session. The watch saves about one reading every two minutes. */
    suspend fun heartRate(start: Instant, end: Instant): SleepResult<HeartRateLine> {
        val during = listOf(SleepInterval(start, end))
        sampleHeartRate?.let { return SleepResult.Available(summarizeHeartRate(during, it(start, end))) }
        return heartRate(start, end, during)
    }

    private suspend fun heartRate(from: Instant, to: Instant, intervals: List<SleepInterval>): SleepResult<HeartRateLine> =
        read(HeartRateRecord::class) { client, granted ->
            val cutoff = historyCutoff(granted)
            if (cutoff != null && from < cutoff) {
                SleepResult.PermissionMissing(setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY))
            } else {
                // A series record can start before bedtime and still contain samples during sleep.
                // Keep the lookback bounded so one chart doesn't page through days of heart rate.
                val lookback = from.minus(Duration.ofHours(1))
                val start = if (cutoff == null) lookback else maxOf(cutoff, lookback)
                val readings = client.readAll(
                    HeartRateRecord::class, TimeRangeFilter.between(start, to)
                ).flatMap { record ->
                    record.samples.map { HeartRatePoint(it.time, it.beatsPerMinute.toDouble()) }
                }
                SleepResult.Available(summarizeHeartRate(intervals, readings))
            }
        }

    private suspend fun <T> read(
        type: KClass<out Record>,
        block: suspend (HealthConnectClient, Set<String>) -> SleepResult<T>
    ): SleepResult<T> = withContext(Dispatchers.IO) {
        try {
            if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) {
                return@withContext SleepResult.Unavailable
            }
            val client = HealthConnectClient.getOrCreate(context)
            val required = HealthPermission.getReadPermission(type)
            val granted = client.permissionController.getGrantedPermissions()
            if (required !in granted) {
                return@withContext SleepResult.PermissionMissing(setOf(required))
            }
            try {
                block(client, granted)
            } catch (e: SecurityException) {
                // Permission can be revoked while a multi-page read is underway.
                if (required !in client.permissionController.getGrantedPermissions()) {
                    SleepResult.PermissionMissing(setOf(required))
                } else SleepResult.Failed(e)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SleepResult.Failed(e)
        }
    }

    companion object {
        /** Set only by the demo app, whose made-up sessions have no real heart rate. */
        var sampleHeartRate: ((Instant, Instant) -> List<HeartRatePoint>)? = null
    }

    private fun historyCutoff(granted: Set<String>): Instant? =
        if (HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in granted) null
        // Health Connect anchors its limit to the first grant but exposes no public grant date.
        // The last 30 days from now are a conservative window on every installation.
        else Instant.now().minus(Duration.ofDays(30))

    private suspend fun <T : Record> HealthConnectClient.readAll(
        type: KClass<T>,
        filter: TimeRangeFilter
    ): List<T> {
        val records = mutableListOf<T>()
        var token: String? = null
        do {
            val page = readRecords(ReadRecordsRequest(recordType = type, timeRangeFilter = filter, pageToken = token))
            records.addAll(page.records)
            token = page.pageToken?.takeIf { it.isNotEmpty() }
        } while (token != null)
        return records
    }
}

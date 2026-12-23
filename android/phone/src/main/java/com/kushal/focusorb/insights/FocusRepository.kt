package com.kushal.focusorb.insights

import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.sync.db.SyncDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class FocusRepository(private val dao: SyncDao) {
    /** Observe local start dates, including [startDate] and excluding [endDateExclusive]. */
    fun observe(startDate: LocalDate, endDateExclusive: LocalDate): Flow<FocusInsights> {
        require(startDate <= endDateExclusive)
        if (startDate == endDateExclusive) {
            return flowOf(focusInsights(emptyList(), startDate, endDateExclusive))
        }
        // The indexed query admits every possible source offset. The reducer uses each row's
        // actual offset to decide which dates to include, even if the phone has since moved.
        val start = startDate.atStartOfDay().toInstant(ZoneOffset.MAX).toEpochMilli()
        val end = endDateExclusive.atStartOfDay().toInstant(ZoneOffset.MIN).toEpochMilli()
        return dao.sessionsInRange(start, end).map { rows ->
            val sessions = rows.map { row ->
                val apps = JSONObject(row.apps)
                FocusSession(
                    UUID.fromString(row.id), Instant.ofEpochMilli(row.startedAt), row.offset,
                    row.minutes, row.outcome?.let(Outcome::valueOf), row.hits,
                    apps.keys().asSequence().associateWith { apps.getInt(it) },
                    row.endedAt?.let(Instant::ofEpochMilli)
                )
            }
            focusInsights(sessions, startDate, endDateExclusive)
        }.flowOn(Dispatchers.Default)
    }
}

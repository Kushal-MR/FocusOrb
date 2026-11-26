package com.kushal.focusorb.spike

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Runs the morning check once a day without the app being opened.
 *
 * WorkManager is Android's "run this eventually, even after a reboot" scheduler.
 * It does NOT promise an exact time: Doze and battery savers can delay a
 * periodic job by hours. That's fine here — and worth seeing in the log, because
 * the real sync will live under the same rules.
 */
class MorningWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        Reporter(applicationContext).morningCheck(mode = "background")
        // Always "success": a failed read is logged as data. Returning failure
        // would only make WorkManager retry and clutter the log.
        return Result.success()
    }

    companion object {
        private const val NAME = "morning-check"
        private val RUN_AT: LocalTime = LocalTime.of(9, 30)

        /** Daily, first run at the next 09:30. Re-scheduling replaces, never duplicates. */
        fun schedule(context: Context) {
            val now = LocalDateTime.now()
            var next = now.toLocalDate().atTime(RUN_AT)
            if (!next.isAfter(now)) next = next.plusDays(1)

            val request = PeriodicWorkRequestBuilder<MorningWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}

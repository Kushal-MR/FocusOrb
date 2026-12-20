package com.kushal.focusorb.sync.work

import android.app.Application
import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.work.*
import com.kushal.focusorb.sync.core.*
import com.kushal.focusorb.sync.db.*
import com.kushal.focusorb.sync.health.Collector
import com.kushal.focusorb.sync.http.post
import com.kushal.focusorb.sync.settings.ServerSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

class SyncApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SyncWork.schedule(this)
    }
}

object SyncWork {
    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork("hc-collect", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CollectWorker>(6, TimeUnit.HOURS).build())
        wm.enqueueUniquePeriodicWork("outbox-sweep", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SweepWorker>(6, TimeUnit.HOURS).build())
    }
    fun collect(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork("hc-now", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<CollectWorker>().build())
    }
    /** Background triggers append, so an item queued while the sender is finishing is never missed. */
    fun send(context: Context) = send(context, ExistingWorkPolicy.APPEND_OR_REPLACE)

    /** The owner pressed a button. Appending would wait behind a sender whose retry
     * delay can reach five hours. Replacing it mid-upload is safe: the batch is frozen,
     * and the server recognises a repeat. */
    fun syncNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork("hc-now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<CollectWorker>().build())
        sendNow(context)
    }
    fun sendNow(context: Context) = send(context, ExistingWorkPolicy.REPLACE)

    private fun send(context: Context, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<SendWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork("outbox-send", policy, request)
    }
}

class CollectWorker(val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private companion object { val lock = Mutex() }
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        lock.withLock {
            val box = Outbox(SyncDatabase.get(ctx), ctx.noBackupFilesDir)
            try {
                if (HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE) {
                    Collector(ctx, HealthConnectClient.getOrCreate(ctx), box).collect()
                } else box.dao.save(Status("health", "Health Connect unavailable"))
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                box.dao.save(Status("health", "Check Health Connect permissions"))
                Result.success()
            } catch (e: Exception) {
                // Binder and provider quota failures can both clear on the next attempt.
                box.dao.save(Status("health", "Collection interrupted. Retrying from the saved position."))
                Result.retry()
            }
        }
    }
}

class SweepWorker(val ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Outbox(SyncDatabase.get(ctx), ctx.noBackupFilesDir).cleanUnusedFiles()
        SyncWork.send(ctx)
        return Result.success()
    }
}

class SendWorker(val ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val settings = ServerSettings(ctx)
        val box = Outbox(SyncDatabase.get(ctx), ctx.noBackupFilesDir)
        while (!isStopped) {
            val credentials = settings.load() ?: return Result.success()
            // Associate 401 with the credential actually sent. A late response
            // to an old request cannot pause a newly saved token.
            if (box.dao.status("paused") == credentials.revision) return Result.success()
            val batch = box.next() ?: return Result.success()
            if (batch.state == "parked") continue
            val reply = try { post(credentials, batch, box) } catch (e: IOException) {
                box.dao.save(Status("send_error", "Could not reach the server: " + (e.message ?: e.javaClass.simpleName)))
                return Result.retry()
            }
            when (decision(reply.status)) {
                Action.ACCEPT -> {
                    if (box.accept(batch)) SyncWork.collect(ctx)
                }
                Action.RETRY -> {
                    box.dao.save(Status("send_error", reply.detail))
                    return Result.retry()
                }
                Action.PAUSE -> {
                    box.dao.save(Status("paused", credentials.revision))
                    return Result.success()
                }
                Action.PARK -> box.dao.park(batch.id, reply.detail)
            }
        }
        return Result.retry()
    }
}

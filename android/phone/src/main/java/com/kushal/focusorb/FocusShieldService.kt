package com.kushal.focusorb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * FocusShieldService — the phone's referee for the length of a focus session.
 *
 * A foreground service that polls [ForegroundAppTracker] once a second and,
 * when a blocked app is in front, signals the watch through
 * [WatchBridgeManager]. It only exists while a session is running: the watch's
 * "/session_started" message starts it, and it stops itself within a second of
 * [SessionStateStore] reporting that the session is over. Nothing stops it from
 * outside: stopping it before startForeground has run makes Android kill the app.
 *
 * Penalty rules, carried over unchanged from the accessibility version:
 *  - Opening a blocked app costs a hit immediately.
 *  - Staying in it costs another hit every five seconds (the "poison tick").
 *  - Leaving resets the clock, so coming back costs an immediate hit again.
 */
class FocusShieldService : Service() {

    companion object {
        private const val TAG = "FocusShield"
        private const val CHANNEL_ID = "focus_shield"
        private const val NOTIFICATION_ID = 2001

        private const val POLL_INTERVAL_MS = 1_000L

        /** Starts the shield. Safe to call when it is already running. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, FocusShieldService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    @Volatile private var latestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground must run on every start, before any early return:
        // a service launched with startForegroundService that fails to call it
        // within a few seconds crashes the app.
        try {
            enterForeground()
        } catch (e: RuntimeException) {
            // Android can also refuse promotion after accepting the start request.
            Log.e(TAG, "Could not promote the shield", e)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        latestStartId = startId

        if (pollJob?.isActive != true) pollJob = scope.launch { pollLoop() }
        return if (SessionStateStore.isSessionActive(this)) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        Log.d(TAG, "Shield down.")
        super.onDestroy()
    }

    // ── Detection loop ───────────────────────────────────────────────────

    private suspend fun kotlinx.coroutines.CoroutineScope.pollLoop() {
        val tracker = ForegroundAppTracker(this@FocusShieldService)
        val visits = ShieldVisits()
        val service = this@FocusShieldService
        while (isActive) {
            val startId = latestStartId
            if (!SessionStateStore.isSessionActive(service)) {
                SessionSignalHandler.expireIfNeeded(service)
                // Serialize exit with onStartCommand. A restart must never inherit a dying job.
                val stopped = withContext(Dispatchers.Main.immediate) {
                    if (startId == latestStartId && !SessionStateStore.isSessionActive(service) && stopSelfResult(startId)) {
                        pollJob = null
                        true
                    } else false
                }
                if (stopped) return
                delay(POLL_INTERVAL_MS)
                continue
            }

            val id = SessionStateStore.currentSessionId(service)
            // During grace only wait for the outcome. No usage queries or penalties.
            val app = if (SessionStateStore.monitoring(service, id)) {
                tracker.currentForegroundPackage()?.takeIf { it in BlocklistStore.getBlockedPackages(service) }
            } else null
            val hit = visits.poll(id, app, SystemClock.elapsedRealtime())
            if (app != null && hit != null) {
                val allowed = when (hit) {
                    ShieldVisits.Hit.VISIT -> SessionSignalHandler.onDistraction(service, id, app)
                    ShieldVisits.Hit.TICK -> SessionStateStore.monitoring(service, id)
                }
                if (allowed) launch {
                    if (SessionStateStore.monitoring(service, id)) WatchBridgeManager.sendDistractionSignal(service, id)
                }
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    // ── Foreground notification ──────────────────────────────────────────

    private fun enterForeground() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Focus shield", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while a focus session is running on your watch"
                    setShowBadge(false)
                }
            )
        }

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("Focus session active")
            .setContentText("Distracting apps will cost your orb health.")
            .setOngoing(true)
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}

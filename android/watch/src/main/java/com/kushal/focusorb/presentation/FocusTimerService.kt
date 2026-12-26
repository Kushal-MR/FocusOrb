package com.kushal.focusorb.presentation

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

/** Keep the process runnable behind the watch face. The activity still owns the timer. */
class FocusTimerService : Service() {
    companion object {
        // Main thread only. A quick cancel can beat delivery of onStartCommand.
        private var wanted = false
        private var promoted: FocusTimerService? = null

        fun start(context: Context) {
            wanted = true
            try {
                val service = context.startForegroundService(Intent(context, FocusTimerService::class.java))
                if (service == null) OngoingActivityManager.post(context)
            } catch (e: RuntimeException) {
                Log.w("FocusTimer", "Foreground start refused", e)
                OngoingActivityManager.post(context)
            }
        }

        fun stop(context: Context) {
            wanted = false
            promoted?.standDown()
            OngoingActivityManager.stopOngoingActivity(context)
        }
    }

    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = OngoingActivityManager.notification(this)
        val id = OngoingActivityManager.NOTIFICATION_ID
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(id, notification)
            }
        } catch (e: RuntimeException) {
            Log.w("FocusTimer", "Foreground promotion refused", e)
            stopSelfResult(startId)
            if (wanted) OngoingActivityManager.post(this)
            return START_NOT_STICKY
        }

        lastStart = startId
        promoted = this
        if (!wanted) standDown()
        return START_NOT_STICKY
    }

    private fun standDown() {
        if (stopSelfResult(lastStart)) promoted = null
    }

    override fun onDestroy() {
        if (promoted === this) promoted = null
        super.onDestroy()
    }
}

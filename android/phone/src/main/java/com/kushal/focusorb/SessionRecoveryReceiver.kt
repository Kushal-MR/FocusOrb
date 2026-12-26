package com.kushal.focusorb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/** Neither a reboot nor replacing the app guarantees a sticky service restart. */
class SessionRecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                try {
                    SessionSignalHandler.recover(app)
                } catch (e: Exception) {
                    Log.w("SessionRecovery", "Could not restore the shield", e)
                }
                // Several slow Data Layer calls must not hold the broadcast open indefinitely.
                withTimeoutOrNull(8_000L) { runInterruptible { WatchResults.collect(app) } }
            } finally {
                pending.finish()
            }
        }
    }
}

package com.kushal.focusorb.presentation

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable

/**
 * DistractionMessageReceiver — Bluetooth signal listener for the watch side.
 *
 * Registers itself on the Wearable [MessageClient] and listens for the
 * "/distraction_triggered" path sent by the phone's [WatchBridgeManager].
 *
 * When the signal is caught:
 *  1. Invokes the provided [onDistractionCaught] callback (typically
 *     wired to [FocusViewModel.takeDamage]) to deduct orb health. It
 *     returns false when no session is running, and the signal stops there.
 *     The view model also makes the wrist feel it (see Feel.kt).
 *  2. Wakes the screen.
 *
 * Lifecycle:
 *  - Call [register] in onResume / DisposableEffect setup.
 *  - Call [unregister] in onPause / DisposableEffect disposal.
 */
class DistractionMessageReceiver(
    private val context: Context,
    private val onDistractionCaught: (ByteArray) -> Boolean
) : MessageClient.OnMessageReceivedListener {

    companion object {
        private const val TAG = "DistractionReceiver"
        const val PATH_DISTRACTION_TRIGGERED = "/distraction_triggered"
    }

    // ── Listener registration ────────────────────────────────────────────

    fun register() {
        Wearable.getMessageClient(context).addListener(this)
        Log.d(TAG, "Message listener registered — watching for distraction signals.")
    }

    fun unregister() {
        Wearable.getMessageClient(context).removeListener(this)
        Log.d(TAG, "Message listener unregistered.")
    }

    // ── Message handling ─────────────────────────────────────────────────

    override fun onMessageReceived(messageEvent: MessageEvent) {
        // ── Path filter — ignore anything that isn't our distraction signal ──
        if (messageEvent.path != PATH_DISTRACTION_TRIGGERED) return

        Log.d(TAG, "DISTRACTION SIGNAL RECEIVED from node: ${messageEvent.sourceNodeId}")

        // ── 1. Orb damage callback ───────────────────────────────────────
        // A late signal from a paused or cancelled session does no damage,
        // so it must not wake the screen or buzz the wrist either.
        if (!onDistractionCaught(messageEvent.data)) {
            Log.d(TAG, "No session running — late signal ignored.")
            return
        }

        // ── 2. Force screen wake up from ambient ──────────────────────────
        wakeUpScreen()
    }

    private fun wakeUpScreen() {
        val activity = context as? android.app.Activity ?: return
        activity.runOnUiThread {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                activity.setTurnScreenOn(true)
            } else {
                @Suppress("DEPRECATION")
                activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
            }
        }
    }
}

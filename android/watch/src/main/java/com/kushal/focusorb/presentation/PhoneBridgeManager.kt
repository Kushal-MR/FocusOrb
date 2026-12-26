package com.kushal.focusorb.presentation

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/**
 * Tells the phone about the session, in the format described in [SessionMessage].
 *
 * It has its own scope, because closing the app cancels the view model's, and with it the very message that says
 * the session is over.
 */
internal object PhoneBridgeManager {
    private const val TAG = "PhoneBridge"
    private const val LIVE = "/session_live"
    private const val RESULTS = "/session_result"
    private const val PENDING = "pending_results_v1"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sendLock = Mutex()

    // One at a time, in the order they were asked for. Otherwise a quick pause and resume could arrive the wrong way round.
    private fun send(block: suspend () -> Unit): Job = scope.launch { sendLock.withLock { block() } }

    fun publish(context: Context, session: SavedSession, now: Long, restored: Boolean) {
        val started = SessionMessage.started(session.id, session.wallDeadline + 60_000L, session.minutes,
            session.revision, session.offsetSeconds)
        send {
            put(context, LIVE, SessionMessage.live(started, session.pausedAt))
            if (!restored) {
                if (session.paused) {
                    broadcast(context, "/session_ended", SessionMessage.ended(session.id,
                        SessionMessage.Outcome.PAUSED, session.revision, now))
                } else broadcast(context, "/session_started", started)
            }
        }
    }

    // Both the terminal edit and acknowledgements run on main, so neither can lose the other's changes.
    private fun pending(prefs: SharedPreferences) = PendingResults(prefs.getString(PENDING, null))

    fun enqueue(prefs: SharedPreferences, edit: SharedPreferences.Editor, result: ByteArray) {
        edit.putString(PENDING, pending(prefs).adding(result))
    }

    fun flush(context: Context, prefs: SharedPreferences, idle: Boolean, ended: ByteArray? = null,
              after: () -> Unit = {}) {
        // Snapshot now. A later session may finish before this gets the lock.
        val waiting = pending(prefs)
        val sending = send {
            var latestStored = true
            for (entry in waiting.entries) {
                if (entry !in pending(prefs).entries) continue
                val (id, bytes) = waiting.payload(entry) ?: continue
                latestStored = put(context, "$RESULTS/$id", bytes)
                if (latestStored) prefs.edit().putString(PENDING, pending(prefs).without(entry)).commit()
            }
            if (idle && latestStored) {
                // Also cleans up after a crash between storing the result and deleting the live item.
                try {
                    val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(LIVE).build()
                    Wearable.getDataClient(context).deleteDataItems(uri).await()
                } catch (e: Exception) {
                    Log.w(TAG, "Could not clear the live session", e)
                }
            }
            if (ended != null) broadcast(context, "/session_ended", ended)
        }
        scope.launch {
            withTimeoutOrNull(10_000) { sending.join() }
            after()
        }
    }

    private suspend fun put(context: Context, path: String, payload: ByteArray): Boolean = try {
        val request = PutDataRequest.create(path).setData(payload).setUrgent()
        Wearable.getDataClient(context).putDataItem(request).await()
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not store $path", e)
        false
    }

    private suspend fun broadcast(context: Context, path: String, payload: ByteArray) {
        try {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            val client = Wearable.getMessageClient(context)
            for (node in nodes) {
                try {
                    client.sendMessage(node.id, path, payload).await()
                } catch (e: Exception) {
                    Log.w(TAG, "Could not send $path", e)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Node discovery failed for $path", e)
        }
    }
}

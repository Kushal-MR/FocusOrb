package com.kushal.focusorb.presentation

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * PhoneBridgeManager — Watch-to-phone session signaling.
 *
 * Sends "/session_started" and "/session_ended" messages to all connected
 * phone nodes so the phone's FocusShieldService knows when to activate and
 * deactivate monitoring. Payloads are built by [SessionMessage].
 *
 * All I/O runs on [Dispatchers.IO].
 */
object PhoneBridgeManager {

    private const val TAG = "PhoneBridge"

    const val PATH_SESSION_STARTED = "/session_started"
    const val PATH_SESSION_ENDED = "/session_ended"
    const val PATH_SESSION_RESULT = "/session_result"

    /**
     * Sends go out one at a time, in the order they were requested.
     *
     * Each send is launched in its own coroutine, so without this a quick
     * pause-then-resume could race and deliver "started" before "ended" —
     * leaving the phone convinced the session is over while the watch runs.
     * [Mutex] is fair, so waiters are served first-come, first-served, and the
     * lock is taken before any suspension so call order is preserved.
     */
    private val sendLock = Mutex()

    /**
     * Sends outlive the screen. Closing the app cancels the view model's own scope, and with it
     * the very message that says the session is over.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun launch(block: suspend PhoneBridgeManager.() -> Unit) {
        scope.launch { block() }
    }

    /**
     * Leaves a finished session for the phone as a data item. Unlike a message it is stored on
     * the watch, arrives whenever the phone is next in reach, and stays until the phone deletes it.
     */
    suspend fun saveResult(context: Context, sessionId: Long, payload: ByteArray) {
        try {
            val request = PutDataRequest.create("$PATH_SESSION_RESULT/$sessionId").setData(payload).setUrgent()
            Wearable.getDataClient(context).putDataItem(request).await()
        } catch (e: Exception) {
            Log.e(TAG, "Could not store the result of session $sessionId: ${e.message}")
        }
    }

    /** Tells the phone to START monitoring for distractions. */
    suspend fun sendSessionStarted(context: Context, payload: ByteArray) {
        broadcastMessage(context, PATH_SESSION_STARTED, payload)
    }

    /** Tells the phone to STOP monitoring for distractions. */
    suspend fun sendSessionEnded(context: Context, payload: ByteArray) {
        broadcastMessage(context, PATH_SESSION_ENDED, payload)
    }

    /** Broadcasts [payload] on [path] to every connected node. */
    private suspend fun broadcastMessage(context: Context, path: String, payload: ByteArray) {
        sendLock.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val nodes = Wearable.getNodeClient(context)
                        .connectedNodes
                        .await()

                    if (nodes.isEmpty()) {
                        Log.w(TAG, "No connected nodes — '$path' signal dropped.")
                        return@withContext
                    }

                    val messageClient = Wearable.getMessageClient(context)

                    for (node in nodes) {
                        try {
                            messageClient
                                .sendMessage(node.id, path, payload)
                                .await()
                            Log.d(TAG, "Sent '$path' → ${node.displayName} (${node.id})")
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to send '$path' to ${node.displayName}: ${e.message}")
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Node discovery failed for '$path': ${e.message}")
                }
            }
        }
    }
}

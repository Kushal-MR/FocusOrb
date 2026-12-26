package com.kushal.focusorb

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.TimeUnit

/**
 * Finished sessions the watch has left for the phone.
 *
 * The watch writes each result as a synced data item. It waits there while the phone is out of
 * reach, and deleting it is how the phone says "saved". Reading every waiting item each time,
 * rather than only the one just announced, also picks up any that an earlier attempt missed.
 */
object WatchResults {
    private const val TAG = "WatchResults"
    const val PATH = "/session_result"
    private const val TIMEOUT_S = 10L

    private const val LIVE = "/session_live"

    /** Only acknowledge a readable result after the save returns successfully. */
    internal fun consume(result: SessionMessage.Result?, now: Long, save: (SessionMessage.Result) -> Unit): Boolean {
        if (result == null) return true
        // Two clocks never agree to the second. Only a real difference has to wait, and until then nothing is deleted.
        if (!SessionMessage.plausibleEnd(result, now)) return false
        save(result)
        return true
    }

    /** Blocks, so call it from a background thread. */
    fun collect(context: Context) {
        try {
            val client = Wearable.getDataClient(context)
            // There are only ever a few items, all of them this app's own.
            val items = Tasks.await(client.dataItems, TIMEOUT_S, TimeUnit.SECONDS)
            val waiting = try {
                items.mapNotNull { item ->
                    try {
                        item.uri to (item.data ?: ByteArray(0))
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not read a watch item", e)
                        null
                    }
                }
            } finally {
                items.release()
            }

            // A stale live item must never re-arm a session whose result arrived with it.
            val finished = mutableSetOf<Long>()
            for ((item, data) in waiting) {
                if (item.path?.startsWith("$PATH/") != true) continue
                try {
                    val result = SessionMessage.decodeResult(data)
                    if (result != null) finished.add(result.sessionId)
                    val remove = consume(result, System.currentTimeMillis()) { SessionSignalHandler.onResult(context, it) }
                    if (remove) Tasks.await(client.deleteDataItems(item), TIMEOUT_S, TimeUnit.SECONDS)
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not save or acknowledge a watch result", e)
                }
            }
            for ((item, data) in waiting) {
                if (item.path != LIVE) continue
                val live = SessionMessage.decodeLive(data) ?: continue
                val start = live.started
                if (start.sessionId in finished) continue
                try {
                    if (live.paused) {
                        val pause = SessionMessage.Ended(start.sessionId, SessionMessage.Outcome.PAUSED,
                            start.revision, live.pausedAt)
                        SessionSignalHandler.onEnded(context, pause, start)
                    } else SessionSignalHandler.onStarted(context, start)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not apply a live session", e)
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            Log.w(TAG, "Could not collect watch sessions", e)
        }
    }
}

package com.kushal.focusorb

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.PutDataRequest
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

    /** Blocks, so call it from a background thread. */
    fun collect(context: Context) {
        try {
            val client = Wearable.getDataClient(context)
            val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(PATH).build()
            val items = Tasks.await(client.getDataItems(uri, DataClient.FILTER_PREFIX), TIMEOUT_S, TimeUnit.SECONDS)
            // Copied out first: the buffer must be released, also when saving fails.
            val waiting = try { items.map { it.uri to it.data } } finally { items.release() }
            for ((item, data) in waiting) {
                val result = SessionMessage.decodeResult(data ?: ByteArray(0), System.currentTimeMillis())
                if (result != null) SessionSignalHandler.onResult(context, result)
                else Log.w(TAG, "Dropping an unreadable session result")
                Tasks.await(client.deleteDataItems(item), TIMEOUT_S, TimeUnit.SECONDS)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            // No watch, or Play services is busy. The items stay where they are for next time.
            Log.w(TAG, "Could not collect session results", e)
        }
    }
}

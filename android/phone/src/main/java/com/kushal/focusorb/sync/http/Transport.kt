package com.kushal.focusorb.sync.http

import com.kushal.focusorb.sync.db.Batch
import com.kushal.focusorb.sync.db.Outbox
import com.kushal.focusorb.sync.settings.Credentials
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import org.json.JSONObject
import org.json.JSONTokener

data class Reply(val status: Int, val detail: String)

private const val REPLY_LIMIT = 4096

fun post(credentials: Credentials, batch: Batch, box: Outbox): Reply {
    val connection = URL(credentials.url + "/api/v1/batches").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Authorization", "Bearer " + credentials.token)
        val body = batch.body
        val file = batch.file?.let(box::file)
        connection.setFixedLengthStreamingMode(body?.size?.toLong() ?: requireNotNull(file).length())
        connection.outputStream.use { stream ->
            if (body != null) stream.write(body) else requireNotNull(file).inputStream().use { it.copyTo(stream) }
        }
        val status = connection.responseCode
        return readReply(status, batch.id, credentials.token, connection.getHeaderField("Content-Length")?.toLongOrNull()) {
            if (status < 400) connection.inputStream else connection.errorStream
        }
    } finally {
        connection.disconnect()
    }
}

internal fun readReply(status: Int, batchId: String, token: String, contentLength: Long?, body: () -> InputStream?): Reply {
    // Read one extra byte on success so a valid prefix can't pass as a complete reply.
    val buffer = ByteArray(if (status == 200) REPLY_LIMIT + 1 else REPLY_LIMIT)
    var size = 0
    try {
        body()?.use { stream ->
            while (size < buffer.size) {
                val read = stream.read(buffer, size, buffer.size - size)
                if (read < 0) break
                size += read
            }
        }
    } catch (e: IOException) {
        if (status == 200) throw e
        // The headers already say what happened. The body is only a detail.
        return Reply(status, "HTTP $status")
    }
    val text = if (status == 200) {
        if (size > REPLY_LIMIT || (contentLength != null && size.toLong() != contentLength))
            return Reply(502, "Unrecognized acknowledgement")
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(buffer, 0, size)).toString()
    } else {
        String(buffer, 0, size, Charsets.UTF_8)
    }
    if (status == 200 && !acknowledges(text, batchId)) return Reply(502, "Unrecognized acknowledgement")
    return Reply(status, "HTTP $status " + text.replace(token, "[redacted]"))
}

private fun acknowledges(text: String, batchId: String): Boolean = runCatching {
    if ('\u0000' in text) return@runCatching false
    val json = JSONTokener(text)
    val response = json.nextValue() as? JSONObject ?: return@runCatching false
    var trailing = json.next()
    while (trailing in " \t\r\n") trailing = json.next()
    trailing == '\u0000' && response.optString("batchId") == batchId &&
        response.optString("status") in setOf("applied", "duplicate")
}.getOrDefault(false)

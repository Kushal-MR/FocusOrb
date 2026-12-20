package com.kushal.focusorb.sync.http

import com.kushal.focusorb.sync.db.Batch
import com.kushal.focusorb.sync.db.Outbox
import com.kushal.focusorb.sync.settings.Credentials
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

data class Reply(val status: Int, val detail: String)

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
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        val buffer = ByteArray(4096)
        var size = 0
        stream?.use {
            while (size < buffer.size) {
                val read = it.read(buffer, size, buffer.size - size)
                if (read < 0) break
                size += read
            }
        }
        val text = String(buffer, 0, size, Charsets.UTF_8)
        if (status == 200) {
            val response = runCatching { JSONObject(text) }.getOrNull()
            if (response?.optString("batchId") != batch.id ||
                response.optString("status") !in setOf("applied", "duplicate"))
                return Reply(502, "Unrecognized acknowledgement")
        }
        return Reply(status, "HTTP $status " + text.replace(credentials.token, "[redacted]"))
    } finally {
        connection.disconnect()
    }
}

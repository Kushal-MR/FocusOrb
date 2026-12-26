package com.kushal.focusorb.presentation

import java.nio.ByteBuffer
import java.util.Base64

/** Keep insertion order even if the watch clock moved backwards between sessions. */
internal class PendingResults(record: String?) {
    val entries = record.orEmpty().split('\n').filter { it.isNotEmpty() }

    fun adding(payload: ByteArray): String =
        (entries + Base64.getEncoder().encodeToString(payload)).joinToString("\n")

    fun without(entry: String): String = (entries - entry).joinToString("\n")

    fun payload(entry: String): Pair<Long, ByteArray>? {
        val bytes = try {
            Base64.getDecoder().decode(entry)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (bytes.size < 21) return null
        return ByteBuffer.wrap(bytes).long to bytes
    }
}

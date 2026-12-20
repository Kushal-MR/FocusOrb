package com.kushal.focusorb.sync.core

import java.time.Instant
import java.time.temporal.ChronoUnit

const val BYTE_LIMIT = 1024 * 1024
const val PRESSURE_LIMIT = 20_000

data class Candidate(val seq: Long, val lane: String, val bytes: Int, val samples: Int)

fun prefix(id: String) = """{"batchId":"$id","items":["""

// A single oversized record must remain whole: an HR revision replaces all samples.
fun plan(id: String, candidates: List<Candidate>): List<Candidate> {
    val selected = mutableListOf<Candidate>()
    var bytes = prefix(id).length + 2
    var samples = 0
    for (item in candidates) {
        if (item.lane != candidates.first().lane) continue
        val extra = item.bytes + if (selected.isEmpty()) 0 else 1
        if (selected.isNotEmpty() && (bytes + extra > BYTE_LIMIT || item.samples > 10_000 ||
                samples + item.samples > 50_000 || selected.size == 1000)) break
        selected += item
        bytes += extra
        samples += item.samples
        if (item.samples > 10_000) break // Park this item alone for owner review.
    }
    return selected
}

enum class Action { ACCEPT, RETRY, PAUSE, PARK }
/** Park only when our API says this batch's content is at fault. Anything else
 * unexpected, like a 404 or a redirect, means the address or proxy is wrong. Every
 * batch would fail the same way, so parking would set the whole queue aside one by one. */
fun decision(status: Int) = when (status) {
    200 -> Action.ACCEPT
    401 -> Action.PAUSE
    400, 409, 413, 415 -> Action.PARK
    else -> Action.RETRY
}

fun windowEnd(start: Instant, end: Instant): Instant = minOf(start.plus(7, ChronoUnit.DAYS), end)
fun recoveryStart(lastSuccess: Instant?, oldest: Instant, end: Instant): Instant =
    minOf(end, lastSuccess?.minus(2, ChronoUnit.DAYS) ?: oldest)

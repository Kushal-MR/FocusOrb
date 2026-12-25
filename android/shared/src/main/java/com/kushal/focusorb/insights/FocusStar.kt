package com.kushal.focusorb.insights

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

enum class StarTier { SMALL, MEDIUM, LARGE, EPIC }

/** @param x and [y] are the first place in the sky this star tries, 0..1. */
data class FocusStar(val sessionId: UUID, val tier: StarTier, val x: Double, val y: Double,
    val minutes: Int = 0, val flawless: Boolean = false)

fun starTier(minutes: Int) = when {
    minutes >= 60 -> StarTier.EPIC
    minutes >= 40 -> StarTier.LARGE
    minutes >= 30 -> StarTier.MEDIUM
    else -> StarTier.SMALL
}

fun focusStar(session: UUID, minutes: Int, distractions: Int): FocusStar {
    // Hash the full UUID so both axes are spread even when UUIDs have similar prefixes.
    val digest = MessageDigest.getInstance("SHA-256").digest(session.toString().toByteArray(Charsets.UTF_8))
    val bytes = ByteBuffer.wrap(digest)
    return FocusStar(session, starTier(minutes), unitCoordinate(bytes.int), unitCoordinate(bytes.int), minutes, isFlawless(minutes, distractions))
}

private fun unitCoordinate(bits: Int): Double = (bits.toLong() and 0xffff_ffffL) / 4_294_967_296.0

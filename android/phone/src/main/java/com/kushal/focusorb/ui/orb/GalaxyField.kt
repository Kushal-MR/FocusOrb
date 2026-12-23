package com.kushal.focusorb.ui.orb

import com.kushal.focusorb.insights.FocusStar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * The maths of the sky, with no Android code, so it can be tested on its own.
 *
 * The background is adapted from "Galaxy" by React Bits, Copyright (c) 2026 David Haz,
 * MIT + Commons Clause. See docs/third-party.md.
 * That one is a shader: every pixel asks which stars shine on it. Here every star is worked
 * out once and drawn as a small picture, which gives the same look for far less work on a
 * phone's large screen.
 *
 * Lengths are shares of the screen's height, measured from its middle, y pointing down.
 */

private const val LAYERS = 4
private const val PUSH = 0.10f
private const val PUSH_RADIUS = 0.24f
/** A star's picture reaches this share of its cell at full brightness. */
private const val REACH = 0.6f
/** How bright a star is at a given distance: GLOW / distance, in cells. */
internal const val GLOW = 0.0135f

/** Something the stars keep away from. */
internal class Push(var x: Float = 0f, var y: Float = 0f, var strength: Float = 0f)

internal class GalaxyField {
    private var time = 0f
    private var depth = 0.35f
    private var angle = 0f

    fun advance(seconds: Float) {
        time += seconds
        depth = (depth + seconds * 0.03f) % 1f
        angle = (angle + seconds * 0.03f) % (2 * PI.toFloat())
    }

    /**
     * Calls [draw] with the place, radius and tint (0..2) of every star on screen.
     *
     * @param focalY The point the sky slowly turns around and drifts out of.
     * @param finger Strength 0..1.
     * @param orb Strength is the orb's radius, or 0 when there is none.
     * @param brightness Of a star at this place, 0..1.
     */
    inline fun forEach(aspect: Float, focalY: Float, finger: Push, orb: Push,
        brightness: (Float, Float) -> Float, draw: (x: Float, y: Float, radius: Float, tint: Int) -> Unit) {
        val cosA = cos(angle)
        val sinA = sin(angle)
        // Far enough from the focal point to cover every corner at any angle.
        val span = hypot(aspect / 2, 0.5f + abs(focalY))
        for (layer in 0 until LAYERS) {
            val near = (layer / LAYERS.toFloat() + depth) % 1f
            // Cells per screen height: a layer starts far away and small, and grows as it nears.
            val scale = 20f + (0.5f - 20f) * near
            val fade = near * (1f - smooth(0.9f, 1f, near))
            if (fade < 0.01f) continue
            val cells = (span * scale).toInt() + 2
            for (cy in -cells..cells) for (cx in -cells..cells) {
                val seed = hash(cx, cy, layer)
                val size = (seed * 345.32f) % 1f
                val light = size * fade * (1f + 0.3f * 0.5f * (2f * bump(time + seed * 6.2831f) - 1f))
                if (light * REACH / scale < 0.0006f) continue
                // Each star wanders slowly inside its own cell.
                val px = (cx + bump(seed * 34f + time / 10f)) / scale
                val py = (cy + bump(seed * 38f + time / 30f)) / scale
                var x = px * cosA - py * sinA
                var y = px * sinA + py * cosA + focalY

                val fx = x - finger.x
                val fy = y - finger.y
                val fd = hypot(fx, fy).coerceAtLeast(0.0001f)
                val f = PUSH * finger.strength * scale * exp(-(fd / PUSH_RADIUS) * (fd / PUSH_RADIUS))
                var sx = fx / fd * f
                var sy = fy / fd * f
                if (orb.strength > 0f) {
                    val ox = x - orb.x
                    val oy = y - orb.y
                    val od = hypot(ox, oy).coerceAtLeast(0.0001f)
                    val q = od / (orb.strength * 1.5f)
                    val o = orb.strength * scale * exp(-q * q)
                    sx += ox / od * o
                    sy += oy / od * o
                }
                // A star never leaves its cell by much, however hard it is pushed.
                val soft = 1f / (sqrt(1f + (sx * sx + sy * sy) * 2.78f) * scale)
                x += sx * soft
                y += sy * soft

                val radius = REACH * light * brightness(x, y) / scale
                if (radius < 0.0006f || abs(x) > aspect / 2 + radius || abs(y) > 0.5f + radius) continue
                draw(x, y, radius, (seed * 9973f).toInt() % 3)
            }
        }
    }
}

/** Brightness of a background star's picture at [d], where 1 is its edge. */
internal fun fieldGlow(d: Float) = (GLOW / REACH / d.coerceAtLeast(0.001f)).coerceAtMost(1f) * (1f - smooth(0.2f, 1f, d))

/** Brightness of a session's star at x, y, where its cell reaches 1 in every direction. */
internal fun sessionGlow(x: Float, y: Float, rays: Float): Float {
    val d = hypot(x, y)
    if (d >= 1f) return 0f
    val glow = GLOW / d.coerceAtLeast(0.001f) * (1f - smooth(0.2f, 1f, d))
    val qx = (x - y) * 0.7071f
    val qy = (x + y) * 0.7071f
    // Four long rays, and four short ones between them.
    val long = smooth(0f, 1f, 1f - abs(x * y) * 900f) * exp(-d * 7f)
    val short = smooth(0f, 1f, 1f - abs(qx * qy) * 1500f) * 0.35f * exp(-d * 13f)
    return glow + (long + short) * rays * 2.2f + 1.6f * exp(-(d / 0.021f) * (d / 0.021f))
}

/** Shares of the screen's width and height. */
internal data class Place(val x: Float, val y: Float)

private const val PLACE_ASPECT = 0.46f

/**
 * Finds a place for every session's star. They look scattered, but two never sit on each
 * other, and rows, columns and straight lines are avoided. Oldest first: a new star works
 * around the ones already there, so finishing a session never rearranges the sky. The
 * session's ID decides which spots it tries, so it's the same sky after every restart.
 *
 * @param byDay Puts sessions of one day near each other, like a small constellation.
 * @param allowed Rules out spots, for example behind the orb.
 */
internal fun placeStars(stars: List<FocusStar>, byDay: Boolean = false, allowed: (x: Float, y: Float) -> Boolean): List<Place> {
    val placed = ArrayList<Place>(stars.size)
    stars.forEachIndexed { index, star ->
        val random = Random(star.sessionId.mostSignificantBits xor star.sessionId.leastSignificantBits)
        val before = placed.lastOrNull()?.takeIf { byDay && star.day != null && stars[index - 1].day == star.day }
        // A crowded sky has to accept smaller gaps.
        val crowd = sqrt(20f / (index + 1)).coerceAtMost(1f)
        var best = Place(0.5f, 0.13f)
        var fewest = Int.MAX_VALUE
        for (attempt in 0 until 60) {
            val x = if (attempt == 0) star.x.toFloat() else random.nextFloat()
            val y = if (attempt == 0) star.y.toFloat() else random.nextFloat()
            val spot = if (before == null) Place(0.10f + x * 0.80f, 0.13f + y * 0.67f) else {
                val turn = x * 2 * PI.toFloat()
                val far = 0.11f + 0.12f * y
                Place(before.x + cos(turn) * far / PLACE_ASPECT, before.y + sin(turn) * far)
            }
            if (spot.x !in 0.10f..0.90f || spot.y !in 0.13f..0.80f) continue
            if (!allowed(spot.x, spot.y)) continue
            var faults = 0
            for (i in placed.indices) {
                val dx = (placed[i].x - spot.x) * PLACE_ASPECT
                val dy = placed[i].y - spot.y
                val d = hypot(dx, dy)
                // The nearer, the worse: when no spot is free, the roomiest one still wins.
                val room = (0.062f + 0.022f * (star.tier.ordinal + stars[i].tier.ordinal)) * crowd
                // Rises steeply, so touching one star is worse than being a little near to several.
                if (d < room) (room / d.coerceAtLeast(0.001f)).let { faults += (10 * it * it).toInt() }
                if (d > 0.4f * crowd) continue
                if (abs(dx) < 0.016f * crowd) faults += 2
                if (abs(dy) < 0.016f * crowd) faults += 2
                for (j in i + 1 until placed.size) {
                    val ex = (placed[j].x - spot.x) * PLACE_ASPECT
                    val ey = placed[j].y - spot.y
                    val e = hypot(ex, ey)
                    if (e < 0.4f * crowd && abs(dx * ey - dy * ex) < 0.13f * crowd * d * e) faults++
                }
                if (faults >= fewest) break
            }
            if (faults < fewest) {
                fewest = faults
                best = spot
            }
            if (faults == 0) break
        }
        placed += best
    }
    return placed
}

/** One speck of the band of stardust: how far along it lies, 0..1, and how far from its middle, where 1 is typical. */
internal class Speck(val along: Float, val across: Float)

/** Past this many a phone would work hard for a difference nobody sees. It is 100 hours in one month. */
internal const val MAX_SPECKS = 6000

/** One speck for every focused minute. Older sessions keep theirs when a new one is added. */
internal fun stardust(stars: List<FocusStar>): List<Speck> = stars.asSequence().flatMap { star ->
    val random = Random(star.sessionId.mostSignificantBits xor star.sessionId.leastSignificantBits.inv())
    // The sum of three random numbers gathers around the middle, as a real band of stars does.
    List(star.minutes) { Speck(random.nextFloat(), (random.nextFloat() + random.nextFloat() + random.nextFloat() - 1.5f) * 2f) }
}.take(MAX_SPECKS).toList()

/** 0 most of the time, and a short swell to 1 once every [period] seconds. */
internal fun glint(time: Float, period: Float, phase: Float): Float {
    val t = ((time / period + phase) % 1f) * period / 1.6f
    return if (t >= 1f) 0f else sin(t * PI.toFloat()).let { it * it }
}

internal fun smooth(from: Float, to: Float, value: Float): Float {
    val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** A smooth wave from 0 to 1 and back, once per unit. */
internal fun bump(x: Float): Float {
    val t = x - floor(x)
    return 1f - smooth(0f, 1f, abs(2f * t - 1f))
}

/** A steady random number from 0 to 1 for a star's cell. */
private fun hash(x: Int, y: Int, layer: Int): Float {
    var h = x * 374761393 + y * 668265263 + layer * 1274126177
    h = (h xor (h ushr 13)) * 1274126177
    h = h xor (h ushr 16)
    return (h and 0xFFFFFF) / 16777216f
}

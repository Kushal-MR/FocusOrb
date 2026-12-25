package com.kushal.focusorb.ui.orb

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * How the orb falls apart, along the cracks of [glass]. Lengths are in ball radii from the middle of the ball,
 * y down, and times in seconds since the burst.
 *
 * Nothing here is counted up frame by frame: every place follows directly from the time. A late frame then
 * can't change how it looks, and any moment can be drawn on its own.
 */
class GlassBreak(glass: GlassCracks) {
    /**
     * A flat piece of glass that tumbles through space.
     * @param outline x and y of each corner, on the whole ball.
     */
    class Shard internal constructor(val outline: List<Pair<Float, Float>>, private val x: Float, private val y: Float,
        private val nx: Float, private val ny: Float, private val nz: Float,
        private val vx: Float, private val vy: Float, private val vz: Float,
        private val ax: Float, private val ay: Float, private val az: Float, private val spin: Float,
        private val delay: Float, private val life: Float) {

        /** [outline] cut into triangles, three corners each. */
        val triangles: IntArray = triangles(outline)

        /** All of these are written over by each [at], so drawing makes no garbage. Moves a corner of [outline]: x' = a x + c y + e, y' = b x + d y + f. */
        var a = 1f; private set
        var b = 0f; private set
        var c = 0f; private set
        var d = 1f; private set
        var e = 0f; private set
        var f = 0f; private set
        /** 0 gone, 1 fully there. */
        var alpha = 1f; private set
        /** How much of the orb's light is still in it. Then it is only clear glass. */
        var light = 1f; private set
        /** How brightly it catches the light at this angle, 0..1. */
        var glint = 0f; private set
        /** Which way its thickness shows. */
        var sideX = 0f; private set
        var sideY = 0f; private set

        fun at(time: Float) {
            val t = max(time - delay, 0f)
            // Fast at first, then as if in thick air: that slows the moment down.
            val gone = (1 - exp(-DRAG * t)) / DRAG
            val z = vz * gone
            val near = 1f / (1f - 0.22f * z).coerceAtLeast(0.4f)
            val px = (x + vx * gone) * near
            val py = (y + vy * gone + 0.5f * GRAVITY * t * t) * near
            // Turning by [angle] about the axis (ax, ay, az).
            val angle = spin * (1 - exp(-0.6f * t)) / 0.6f
            val co = cos(angle); val si = sin(angle); val k = 1 - co
            val r00 = co + ax * ax * k; val r01 = ax * ay * k - az * si; val r02 = ax * az * k + ay * si
            val r10 = ay * ax * k + az * si; val r11 = co + ay * ay * k; val r12 = ay * az * k - ax * si
            val r20 = az * ax * k - ay * si; val r21 = az * ay * k + ax * si; val r22 = co + az * az * k
            // The outline is the shard as seen from the front. Its depth follows from the way it faces.
            val slopeX = -nx / nz; val slopeY = -ny / nz
            a = (r00 + r02 * slopeX) * near; c = (r01 + r02 * slopeY) * near
            b = (r10 + r12 * slopeX) * near; d = (r11 + r12 * slopeY) * near
            e = px - a * x - c * y
            f = py - b * x - d * y
            val fx = r00 * nx + r01 * ny + r02 * nz
            val fy = r10 * nx + r11 * ny + r12 * nz
            val fz = r20 * nx + r21 * ny + r22 * nz
            glint = abs(fx * -0.42f + fy * -0.62f + fz * 0.66f).pow(14) * (t / 0.12f).coerceAtMost(1f)
            sideX = fx; sideY = fy
            light = exp(-1.3f * t)
            alpha = 1 - smooth(life * 0.5f, life, t)
        }
    }

    val shards: List<Shard>
    val grains: List<Grain>
    /** Fine dust that never goes out by itself. In the end it writes the words. */
    val dust: List<Grain>

    init {
        val random = Random(glass.pieces.size * 31 + glass.cracks.size)
        fun between(a: Float, b: Float) = a + random.nextFloat() * (b - a)
        val hit = glass.impact
        shards = glass.pieces.filter { piece -> piece.outline.any { it.z > 0.08f } }.mapNotNull { piece ->
            // What lies behind the rim is cut off there.
            val corners = piece.outline.map { p ->
                val r = hypot(p.x, p.y)
                if (p.z >= 0 || r < 0.001f) p.x to p.y else p.x / r to p.y / r
            }
            val x = corners.map { it.first }.average().toFloat()
            val y = corners.map { it.second }.average().toFloat()
            // Seen from the side a flat piece would be a line, so it always faces us a little.
            val nz = max(sqrt(max(0f, 1 - x * x - y * y)), 0.42f)
            val flat = sqrt(1 - nz * nz) / max(hypot(x, y), 0.001f)
            val size = sqrt(corners.indices.sumOf { i ->
                val p = corners[i]; val q = corners[(i + 1) % corners.size]
                (p.first * q.second - q.first * p.second).toDouble()
            }.let { abs(it) / 2 }.toFloat())
            val around = corners.indices.sumOf { i ->
                val p = corners[i]; val q = corners[(i + 1) % corners.size]
                hypot(p.first - q.first, p.second - q.second).toDouble()
            }.toFloat()
            // Of a piece on the back only its edge is left here. It would fly around like a bent wire.
            if (size * size < 0.012f * around * around) return@mapNotNull null
            // Out from the middle, and away from where it was hit. Small pieces fly further.
            val dx = x - hit.x; val dy = y - hit.y
            val far = hypot(dx, dy)
            val push = between(0.75f, 1.25f) * (0.55f + 0.55f / (1f + 3f * size)) * 2.9f
            val axis = between(0f, 2 * PI.toFloat())
            val lean = between(-0.35f, 0.35f)
            Shard(corners, x, y, x * flat, y * flat, nz,
                push * (0.75f * x + 0.45f * dx / (far + 0.25f)), push * (0.75f * y + 0.45f * dy / (far + 0.25f)) - 0.25f, push * between(0.1f, 0.8f),
                cos(axis) * sqrt(1 - lean * lean), sin(axis) * sqrt(1 - lean * lean), lean,
                between(0.9f, 2.1f) / (0.55f + size) * if (random.nextBoolean()) 1 else -1,
                0.05f * far, between(1.9f, 2.9f))
        }
        // They come out of the cracks.
        val seams = glass.cracks.flatMap { it.path }.filter { it.z > 0 }
        grains = List(70) {
            val from = seams[random.nextInt(seams.size)]
            val speed = between(0.4f, 2.6f)
            Grain(from.x, from.y, from.x * speed + between(-0.4f, 0.4f), from.y * speed + between(-0.4f, 0.4f),
                0.008f + 0.020f * random.nextFloat().pow(3), between(1.2f, 2.8f), between(0f, 6f), random.nextInt(4), 0.05f)
        }
        dust = List(DUST) {
            val from = seams[random.nextInt(seams.size)]
            val speed = between(0.5f, 3.6f)
            Grain(from.x, from.y, from.x * speed + between(-0.8f, 0.8f), from.y * speed + between(-0.8f, 0.8f),
                0.005f + 0.012f * random.nextFloat().pow(3), Float.MAX_VALUE, between(0f, 6f), random.nextInt(4), -between(0.02f, 0.07f))
        }
    }

    companion object {
        /** Seconds until the last piece is gone. */
        const val LENGTH = 3.1f
        private const val DUST = 240
        private const val DRAG = 2.3f
        private const val GRAVITY = 0.62f
    }
}

/** Cuts a shape into triangles by taking off one corner after another. Works for dents too, unlike a fan from the middle. */
internal fun triangles(outline: List<Pair<Float, Float>>): IntArray {
    fun turn(a: Int, b: Int, c: Int): Float {
        val (ax, ay) = outline[a]; val (bx, by) = outline[b]; val (cx, cy) = outline[c]
        return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
    }
    val round = outline.indices.sumOf { i ->
        val (px, py) = outline[i]; val (qx, qy) = outline[(i + 1) % outline.size]
        (px * qy - qx * py).toDouble()
    }.let { if (it < 0) -1f else 1f }
    val left = outline.indices.toMutableList()
    val result = ArrayList<Int>()
    while (left.size > 3) {
        val ear = left.indices.firstOrNull { i ->
            val a = left[(i + left.size - 1) % left.size]; val b = left[i]; val c = left[(i + 1) % left.size]
            turn(a, b, c) * round > 0 && left.none { p ->
                p != a && p != b && p != c && turn(a, b, p) * round >= 0 && turn(b, c, p) * round >= 0 && turn(c, a, p) * round >= 0
            }
        } ?: left.indices.minBy { i -> // Corners in one line, or an outline that crosses itself: take the flattest.
            kotlin.math.abs(turn(left[(i + left.size - 1) % left.size], left[i], left[(i + 1) % left.size]))
        }
        result += listOf(left[(ear + left.size - 1) % left.size], left[ear], left[(ear + 1) % left.size])
        left.removeAt(ear)
    }
    return (result + left).toIntArray()
}

package com.kushal.focusorb.presentation

import androidx.compose.ui.geometry.Offset
import com.kushal.focusorb.ui.orb.smooth
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The sky lies on a globe that you turn with a finger. What is in front is large, and it gets smaller and closer
 * together towards the edge, where it rolls out of sight. Lengths are shares of the screen's width, measured from
 * the globe's middle.
 */
internal object Globe {
    /** Its middle is a little above the screen's, because the words are below. */
    const val CENTRE_Y = 0.46f
    /** A little larger than the screen, so stars leave over its edge. */
    private const val RADIUS = 0.54f
    /** Smaller makes the globe rounder: more spread out in the middle, and less of the sky in view. */
    private const val CURVE = 0.52f
    private const val SIDE = (PI / 2).toFloat()

    private fun angle(distance: Float) = (distance / CURVE).coerceAtMost(SIDE)

    /** Where a point of the flat sky appears. */
    fun bend(x: Float, y: Float): Offset {
        val r = hypot(x, y)
        if (r < 0.0001f) return Offset(x, y) * (RADIUS / CURVE)
        return Offset(x, y) * (RADIUS * sin(angle(r)) / r)
    }

    /** The point of the flat sky that appears here. */
    fun unbend(x: Float, y: Float): Offset {
        val r = hypot(x, y)
        if (r < 0.0001f) return Offset(x, y) * (CURVE / RADIUS)
        return Offset(x, y) * (CURVE * asin((r / RADIUS).coerceAtMost(1f)) / r)
    }

    /** How large something at this distance looks. */
    fun size(distance: Float) = 0.32f + 0.98f * cos(angle(distance))

    /** 1 in front, 0 once it has gone round the side. */
    fun seen(distance: Float) = 1f - smooth(1.25f, 1.55f, distance / CURVE)

    /** How far a month's sky reaches. More stars make it larger, not fuller. */
    fun reach(stars: Int) = (0.13f * sqrt(stars.toFloat())).coerceIn(0.42f, 1.2f)
}

/** Turning the globe: it follows the finger, glides on when let go, and comes back softly from its end. */
internal class Turning(private val reach: Float) {
    /** The point of the sky that is in front. */
    var x = 0f; private set
    var y = 0f; private set
    private var vx = 0f
    private var vy = 0f
    private var target: Offset? = null
    private val beyond get() = hypot(x, y) - reach

    val moving get() = target != null || hypot(vx, vy) > 0.02f || beyond > 0.002f

    /** Shows this point at once. */
    fun face(x: Float, y: Float) { this.x = x; this.y = y; vx = 0f; vy = 0f; target = null }

    /** Turns until this point is in front. */
    fun turnTo(x: Float, y: Float) { target = Offset(x, y); vx = 0f; vy = 0f }

    /** The finger moved by this much. */
    fun drag(dx: Float, dy: Float) {
        target = null
        vx = 0f; vy = 0f
        // Past the end it gets heavier.
        val grip = 1f / (1f + 9f * beyond.coerceAtLeast(0f))
        x -= dx * grip
        y -= dy * grip
    }

    /** The finger let go at this speed, in screen widths a second. */
    fun fling(vx: Float, vy: Float) {
        val slower = (4f / hypot(vx, vy).coerceAtLeast(0.001f)).coerceAtMost(1f)
        this.vx = -vx * slower
        this.vy = -vy * slower
    }

    fun advance(seconds: Float, held: Boolean, still: Boolean) {
        if (held) return
        fun ease(over: Float) = if (still) 1f else 1f - kotlin.math.exp(-seconds / over)
        target?.let {
            x += (it.x - x) * ease(0.18f)
            y += (it.y - y) * ease(0.18f)
            if (hypot(it.x - x, it.y - y) < 0.002f) target = null
            return
        }
        if (still) { vx = 0f; vy = 0f }
        x += vx * seconds
        y += vy * seconds
        val slow = 1f - ease(if (beyond > 0f) 0.08f else 0.42f)
        vx *= slow
        vy *= slow
        if (beyond > 0f) {
            val r = hypot(x, y)
            val to = r + (reach - r) * ease(0.14f)
            x *= to / r
            y *= to / r
        }
    }
}

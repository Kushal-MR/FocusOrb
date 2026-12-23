package com.kushal.focusorb.ui.orb

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * How the orb gives way when a finger moves over the screen: a soft skin filled with a
 * thick, heavy liquid, held in place by a spring.
 *
 * - The finger's speed drags the ball along. Let go, or hold still, and the spring
 *   pulls it back, a little too far at first.
 * - The scroll's momentum carries the liquid along. It piles up on that side, and being
 *   heavy it is slower to come back than the ball.
 * - Moving over it churns the liquid for a moment.
 * - The skin is soft. The ball gets longer in the direction it is dragged, then swings
 *   back and forth until it is round again. It never turns.
 * - Every swing is smaller than the last. A slow scroll only stretches it, a hard flick makes it wobble three times.
 *
 * Lengths are in ball radii, so it feels the same on every screen. Y points down.
 */
internal class OrbMotion {
    /** Where the ball is, seen from its own place. Never further than [REACH]. */
    var x = 0f; private set
    var y = 0f; private set
    /** Where the liquid's weight is, seen from the middle of the ball. */
    var sloshX = 0f; private set
    var sloshY = 0f; private set
    /**
     * How far the ball is out of round. [ovalX] is longer across (positive) or longer down
     * (negative), [ovalY] the same along the two diagonals. Together they cover every direction.
     */
    var ovalX = 0f; private set
    var ovalY = 0f; private set
    /** Extra time the liquid has flowed because it was churned. */
    var churn = 0f; private set
    private var churnSpeed = 0f
    /** The scroll as the orb feels it: smooth while the finger is down, gliding on after it lifts. */
    private var scrollX = 0f
    private var scrollY = 0f
    /** False once everything has come to rest, so nothing needs drawing for it. */
    var moving = false; private set

    private val across = Axis()
    private val down = Axis()
    private val straight = FadingSpring(STRETCH)
    private val diagonal = FadingSpring(STRETCH)

    /**
     * @param held Whether a finger is on the screen.
     * @param dragX The finger's speed in ball radii per second.
     */
    fun advance(seconds: Float, held: Boolean, dragX: Float = 0f, dragY: Float = 0f) {
        if (!moving && hypot(dragX, dragY) < 0.01f) return
        // A flick touches the screen for only a tenth of a second. Like the page it moves, its
        // momentum has to last a little longer, or it would do less than a slower scroll.
        val change = 1f - exp(-seconds / if (held) 0.02f else GLIDE)
        scrollX += ((if (held) dragX else 0f) - scrollX) * change
        scrollY += ((if (held) dragY else 0f) - scrollY) * change
        val speed = hypot(scrollX, scrollY)
        // Faster always pushes harder, but by less and less, and never without end.
        val force = minOf(speed * FORCE, MAX_FORCE)
        val gain = if (speed > 0f) force / (1f + force / 20f) / speed else 0f
        // An oval looks the same after half a turn, so its direction counts double.
        val pull = if (speed > 0f) gain / speed else 0f
        val long = (scrollX * scrollX - UPRIGHT * scrollY * scrollY) * pull
        val slant = 2 * scrollX * scrollY * pull
        val steps = ceil(seconds / 0.004f).toInt().coerceIn(1, 25)
        repeat(steps) {
            across.step(seconds / steps, scrollX * gain)
            down.step(seconds / steps, scrollY * gain)
            straight.step(seconds / steps, long)
            diagonal.step(seconds / steps, slant)
        }
        churnSpeed += (CHURN * speed * gain - churnSpeed) * (1f - exp(-seconds / 0.35f))
        churn += churnSpeed * seconds
        moving = speed >= 0.05f || across.awake || down.awake || straight.awake || diagonal.awake || churnSpeed > 0.01f
        if (!moving) { scrollX = 0f; scrollY = 0f; across.rest(); down.rest(); straight.rest(); diagonal.rest() }

        val ball = soft(hypot(across.ball, down.ball), REACH)
        x = across.ball * ball
        y = down.ball * ball
        val liquid = soft(hypot(across.liquid, down.liquid), SLOSH)
        sloshX = across.liquid * liquid
        sloshY = down.liquid * liquid
        val shape = soft(hypot(straight.at, diagonal.at), OVAL)
        ovalX = straight.at * shape
        ovalY = diagonal.at * shape
    }

    /** Left to right and up to down work the same and don't affect each other. */
    private class Axis {
        private val spring = FadingSpring(PULL)
        val ball get() = spring.at
        var liquid = 0f
        private var liquidSpeed = 0f

        fun step(dt: Float, drag: Float) {
            spring.step(dt, drag)
            liquidSpeed += (MOMENTUM * drag - LIQUID_SPRING * liquid - LIQUID_DRAG * liquidSpeed) * dt
            liquid += liquidSpeed * dt
        }

        val awake get() = spring.awake || abs(liquid) > 0.002f || abs(liquidSpeed) > 0.01f

        fun rest() { spring.rest(); liquid = 0f; liquidSpeed = 0f }
    }

    /**
     * An ordinary spring swings as often after a small push as after a big one. This one is
     * in a liquid that is thick for small movements and gives way to big ones, so the harder
     * the push, the more swings it takes to calm down.
     */
    private class FadingSpring(private val strength: Float) {
        var at = 0f
        private var speed = 0f

        fun step(dt: Float, pull: Float) {
            // The size of the swing it is in the middle of, wherever in that swing it is now.
            val swing = hypot(at, speed / RATE) / SMALL
            val drag = 2 * RATE * (LOOSE + THICK / (1f + swing * swing))
            speed += (strength * pull - RATE * RATE * at - drag * speed) * dt
            at += speed * dt
        }

        val awake get() = abs(at) > 0.001f || abs(speed) > 0.006f

        fun rest() { at = 0f; speed = 0f }
    }

    companion object {
        /** The furthest the ball moves. */
        const val REACH = 0.16f
        private const val SLOSH = 0.45f
        /**
         * From finger speed to force. The ball's radius is about 90 dp, so a slow scroll is a
         * speed of 3, a normal one 10 and a hard flick 30 or more.
         */
        private const val FORCE = 0.35f
        private const val MAX_FORCE = 14f
        /** Seconds a scroll's momentum lasts after the finger lifts. */
        private const val GLIDE = 0.1f
        private const val PULL = 3.0f
        /** How fast a swing goes: one way and back in about 0.7 s. */
        private const val RATE = 9.2f
        /** Resistance to big and, added to that, to small swings. 1 would stop any swing at once. */
        private const val LOOSE = 0.24f
        private const val THICK = 0.30f
        private const val SMALL = 0.05f
        // The liquid is heavier, so it comes back last.
        private const val LIQUID_SPRING = 33f
        private const val LIQUID_DRAG = 5f
        private const val MOMENTUM = 4.4f
        /** The most the ball gets out of round. */
        private const val OVAL = 0.28f
        private const val STRETCH = 4.2f
        /** Up and down is how people scroll, and the page moves with it, so it needs more to show. */
        private const val UPRIGHT = 1.35f
        private const val CHURN = 0.22f

        /** What to multiply by so that a length approaches [limit] smoothly instead of hitting it. */
        private fun soft(length: Float, limit: Float) = 1f / sqrt(1f + (length / limit) * (length / limit))
    }
}

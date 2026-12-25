package com.kushal.focusorb.ui.orb

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A grain of light that was thrown out at time 0 and then hangs in the air. Lengths are in ball radii, y down,
 * and times in seconds. Every place follows directly from the time, so a late frame changes nothing.
 *
 * @param rise How strongly it is drawn upwards, or down if below 0.
 */
class Grain(private val x: Float, private val y: Float, private val vx: Float, private val vy: Float,
    val size: Float, private val life: Float, private val twinkle: Float, val hue: Int, private val rise: Float) {
    fun x(t: Float) = x + vx * (1 - exp(-3f * t)) / 3f + 0.03f * sin(t * 2.4f + twinkle)
    fun y(t: Float) = y + vy * (1 - exp(-3f * t)) / 3f - rise * t * t
    fun alpha(t: Float) = (1 - smooth(life * 0.4f, life, t)) * (0.45f + 0.55f * sin(t * 4f + twinkle * 7f).let { it * it })
}

/** Dust that flies out of one point, more or less evenly to all sides. */
fun burstOfDust(count: Int, seed: Long): List<Grain> = Random(seed).let { random ->
    List(count) {
        val angle = random.nextFloat() * 2 * PI.toFloat()
        val speed = 0.6f + 5.2f * sqrt(random.nextFloat())
        Grain(0f, 0f, cos(angle) * speed, sin(angle) * speed, 0.006f + 0.014f * random.nextFloat().pow(3),
            Float.MAX_VALUE, random.nextFloat() * 6, random.nextInt(4), -0.012f)
    }
}

/**
 * The [grains] come together and write a word, from left to right.
 *
 * @param points x and y of a place on the letters for each grain, one after the other. In the grains' own lengths.
 * @param begin When the first of them set off.
 */
class WritingDust(private val grains: List<Grain>, private val points: FloatArray, private val begin: Float) {
    private val random = Random(points.size)
    private val left = points.indices.step(2).minOf { points[it] }
    private val width = (points.indices.step(2).maxOf { points[it] } - left).coerceAtLeast(0.001f)
    private val start = FloatArray(grains.size) { begin + SWEEP * across(points[it * 2]) - 0.25f * random.nextFloat() }
    private val bend = FloatArray(grains.size) { random.nextFloat() - 0.5f }

    /** Of the grain last asked for with [at]. */
    var x = 0f; private set
    var y = 0f; private set
    var alpha = 0f; private set

    private fun across(at: Float) = (at - left) / width

    fun at(i: Int, t: Float) {
        val grain = grains[i]
        val way = smooth(0f, 1f, (t - start[i]) / TRAVEL)
        val fromX = grain.x(t); val fromY = grain.y(t)
        val dx = points[i * 2] - fromX; val dy = points[i * 2 + 1] - fromY
        // In a gentle bow, not in a straight line.
        val aside = sin(way * PI.toFloat()) * bend[i] * 0.55f
        x = fromX + dx * way - dy * aside
        y = fromY + dy * way + dx * aside
        // It brightens on its way, and goes out as its letter lights up.
        val there = start[i] + TRAVEL
        alpha = (t / 0.08f).coerceIn(0f, 1f) * (grain.alpha(t) * 0.8f * (1 - way) + 0.95f * way) *
            (1 - smooth(there, there + 0.55f, t))
    }

    companion object {
        /** Seconds a grain is on its way, and seconds between the first and the last letter. */
        const val TRAVEL = 1.15f
        const val SWEEP = 0.6f
        /** Seconds a letter takes to light up. */
        const val GLOW = 0.45f
        /** Seconds from the first grain setting off until all is written. */
        const val LENGTH = TRAVEL + SWEEP + GLOW

        /** How visible a letter is, from 0 to 1. [across] is its place in the word, from 0 to 1. [t] counts from when the first grain sets off. */
        fun letter(across: Float, t: Float) = smooth(0f, 1f, (t - TRAVEL + 0.12f - SWEEP * across) / GLOW)
    }
}

/** 0 below [from], 1 above [to], and a soft slope between them. */
fun smooth(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

package com.kushal.focusorb.ui.orb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class OrbMotionTest {
    private fun OrbMotion.run(seconds: Float, dragX: Float = 0f, dragY: Float = 0f, frame: Float = 1 / 120f, each: () -> Unit = {}) {
        repeat((seconds / frame).toInt()) { advance(frame, dragX != 0f || dragY != 0f, dragX, dragY); each() }
    }

    @Test fun followsTheFingerThenSwingsBackAndRests() {
        val orb = OrbMotion()
        orb.run(0.3f, dragX = 15f)
        assertTrue(orb.x > 0.08f)
        assertEquals(0f, orb.y, 0f)
        var furthestBack = 0f
        orb.run(1f) { furthestBack = minOf(furthestBack, orb.x) }
        assertTrue("swings past the middle: $furthestBack", furthestBack < -0.02f && furthestBack > -0.12f)
        orb.run(6f)
        assertFalse(orb.moving)
        assertEquals(0f, orb.x, 0f)
        assertEquals(0f, orb.sloshX, 0f)
        assertEquals(0f, orb.ovalX, 0f)
    }

    @Test fun momentumCarriesTheLiquidAlongAndItReturnsLast() {
        val orb = OrbMotion()
        orb.run(0.3f, dragY = -15f)
        assertTrue("${orb.sloshY}", orb.sloshY < -0.2f)
        assertTrue(orb.churn > 0f)
        // Long enough for the glide after the finger lifts.
        orb.run(0.35f)
        assertTrue("liquid ${orb.sloshY}, ball ${orb.y}", orb.sloshY < -0.1f && orb.y > -0.05f)
    }

    @Test fun stretchesTheWayItIsDraggedThenSquashes() {
        val across = OrbMotion()
        across.run(0.2f, dragX = 15f)
        assertTrue("longer across: ${across.ovalX}", across.ovalX > 0.09f)
        assertEquals(0f, across.ovalY, 0f)
        var squashed = 0f
        across.run(0.6f) { squashed = minOf(squashed, across.ovalX) }
        assertTrue("then longer down: $squashed", squashed < -0.04f && squashed > -0.16f)
        // Left and right stretch it the same way. Up and down do the opposite.
        assertEquals(OrbMotion().apply { run(0.2f, dragX = 15f) }.ovalX, OrbMotion().apply { run(0.2f, dragX = -15f) }.ovalX, 1e-5f)
        assertTrue("up and down stretches more", -OrbMotion().apply { run(0.2f, dragY = 15f) }.ovalX > OrbMotion().apply { run(0.2f, dragX = 15f) }.ovalX)
    }

    /** The size of every swing after letting go that is large enough to see. */
    private fun swings(speed: Float, touch: Float): List<Float> {
        val orb = OrbMotion()
        orb.run(touch, dragY = speed)
        val sizes = mutableListOf<Float>()
        var before = orb.ovalX
        var rising: Boolean? = null
        orb.run(4f) {
            val now = orb.ovalX > before
            if (rising != null && now != rising && abs(before) > 0.015f) sizes += abs(before)
            rising = now
            before = orb.ovalX
        }
        // The first is the stretch itself.
        return sizes.drop(1)
    }

    @Test fun harderScrollsWobbleMoreOftenAndEveryWobbleIsSmaller() {
        // Speed and length of real gestures: the faster, the shorter the finger is on the screen.
        val slow = swings(3f, 0.50f)
        val easy = swings(6f, 0.35f)
        val normal = swings(10f, 0.22f)
        val hard = swings(36f, 0.10f)
        println("Wobbles: slow $slow, easy $easy, normal $normal, hard $hard")
        assertEquals(listOf(0, 1, 2, 3), listOf(slow, easy, normal, hard).map { it.size })
        for (all in listOf(normal, hard)) assertTrue(all.zipWithNext().all { (a, b) -> b < a * 0.75f })
        assertTrue(easy[0] < normal[0] && normal[0] < hard[0])
    }

    @Test fun neverLeavesItsPlaceHoweverWildTheFinger() {
        val orb = OrbMotion()
        repeat(400) {
            orb.advance(0.03f, true, if (it / 12 % 2 == 0) 500f else -500f, 300f)
            assertTrue(hypot(orb.x, orb.y) <= OrbMotion.REACH)
            assertTrue(hypot(orb.sloshX, orb.sloshY) < 0.451f)
            assertTrue(hypot(orb.ovalX, orb.ovalY) < 0.281f)
        }
    }

    @Test fun feelsTheSameAtAnyFrameRate() {
        val places = listOf(1 / 30f, 1 / 60f, 1 / 144f).map { frame ->
            OrbMotion().apply { run(0.4f, dragX = 12f, frame = frame) }.x
        }
        assertTrue(places.toString(), places.max() - places.min() < 0.012f)
    }

    @Test fun staysAsleepUntilTouched() {
        val orb = OrbMotion()
        orb.run(1f)
        assertFalse(orb.moving)
    }
}

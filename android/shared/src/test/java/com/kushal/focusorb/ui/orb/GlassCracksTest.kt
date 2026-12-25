package com.kushal.focusorb.ui.orb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class GlassCracksTest {
    private val many = (1L..150L).map(::GlassCracks)

    @Test
    fun theSameSeedBreaksTheSameWay() = assertArrayEquals(GlassCracks(7).map(64), GlassCracks(7).map(64))

    @Test
    fun cracksLieOnTheBall() = many.forEach { glass ->
        glass.cracks.flatMap { it.path }.forEach { assertEquals(1f, hypot(hypot(it.x, it.y), it.z), 0.001f) }
    }

    @Test
    fun aCrackNeverStartsInTheMiddleOfWholeGlass() = many.forEach { glass ->
        // At the crushed spot, or on another crack that is already open there.
        glass.cracks.forEach { crack ->
            val start = crack.path.first()
            val atImpact = hypot(start.x - glass.impact.x, start.y - glass.impact.y) < 0.12f
            assertTrue(atImpact || glass.cracks.any { it !== crack && it.opens.first <= crack.opens.second && start in it.path })
        }
    }

    @Test
    fun bothDistractionsShow() = many.forEach { glass ->
        val seen = glass.cracks.filter { it.path.any { p -> p.z > 0.2f } }
        assertTrue(seen.count { it.opens.second <= 0.5f } >= 5)
        assertTrue(seen.count { it.opens.second > 0.5f } >= 5)
    }

    @Test
    fun thePiecesLeaveNoHoles() = many.take(40).forEach { glass ->
        val side = 96
        val map = glass.map(side)
        for (row in 0 until side) for (col in 0 until side) {
            val x = (col + 0.5f) / side * 2 - 1
            val y = (row + 0.5f) / side * 2 - 1
            // 0 is the crushed spot, so anywhere else it would be a hole.
            if (hypot(x, y) < 0.96f && hypot(x - glass.impact.x, y - glass.impact.y) > 0.15f)
                assertTrue("hole at $x, $y", map[row * side + col] and 0xFF != 0)
        }
    }
}

package com.kushal.focusorb.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StarBirthTest {
    private val times = (0..900).map { it / 100f }

    @Test
    fun theOrbShrinksToAPointWithoutAJump() {
        assertEquals(1f, Birth.orb(0f), 0f)
        assertEquals(Birth.orb(0.3999f), Birth.orb(0.4f), 0.001f)
        assertTrue(Birth.orb(Birth.GATHERED - 0.001f) < 0.08f)
    }

    @Test
    fun orbAndStarAreNeverThereTogether() = times.forEach { assertTrue(Birth.orb(it) == 0f || Birth.star(it) == 0f) }

    @Test
    fun theStarSettlesBeforeItLeaves() {
        assertTrue(times.maxOf(Birth::star) < 1.25f)
        times.filter { it in Birth.WRITTEN..Birth.LEAVES }.forEach { assertTrue(abs(Birth.star(it) - 1f) < 0.01f) }
        assertTrue(Birth.WRITTEN < Birth.LEAVES)
    }

    @Test
    fun stillCompletionHoldsTheFinishedPictureUntilGalaxyOpens() {
        assertEquals(-1f, Birth.pictureTime(-1f, still = true), 0f)
        for (t in listOf(0f, Birth.WRITTEN, Birth.LEAVES, Birth.LENGTH)) {
            assertEquals(Birth.WRITTEN, Birth.pictureTime(t, still = true), 0f)
            assertEquals(t, Birth.pictureTime(t, still = false), 0f)
        }
    }
}

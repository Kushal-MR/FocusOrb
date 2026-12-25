package com.kushal.focusorb.ui.orb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WritingDustTest {
    private val grains = burstOfDust(50, 3)
    private val points = FloatArray(100) { if (it % 2 == 0) it / 100f else 1.2f }
    private val dust = WritingDust(grains, points, begin = 2f)

    @Test
    fun hangsInTheAirUntilItIsTime() = grains.forEachIndexed { i, grain ->
        dust.at(i, 1.7f)
        assertEquals(grain.x(1.7f), dust.x, 0.0001f)
        assertEquals(grain.y(1.7f), dust.y, 0.0001f)
    }

    @Test
    fun endsOnTheLettersAndGoesOut() = grains.indices.forEach { i ->
        dust.at(i, 2f + WritingDust.TRAVEL + WritingDust.SWEEP)
        assertEquals(points[i * 2], dust.x, 0.0001f)
        assertEquals(points[i * 2 + 1], dust.y, 0.0001f)
        dust.at(i, 2f + WritingDust.LENGTH + 0.5f)
        assertEquals(0f, dust.alpha, 0f)
    }

    @Test
    fun lettersLightUpFromLeftToRight() {
        val halfway = WritingDust.TRAVEL + WritingDust.SWEEP / 2
        assertTrue(WritingDust.letter(0f, halfway) > WritingDust.letter(0.5f, halfway))
        assertTrue(WritingDust.letter(0.5f, halfway) > WritingDust.letter(1f, halfway))
        assertEquals(0f, WritingDust.letter(0f, 0f), 0f)
        assertEquals(1f, WritingDust.letter(1f, WritingDust.LENGTH), 0f)
    }
}

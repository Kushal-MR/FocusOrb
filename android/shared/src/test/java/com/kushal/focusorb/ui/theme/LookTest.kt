package com.kushal.focusorb.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LookTest {
    @Test fun everyLookIsComplete() = Look.entries.forEach {
        assertEquals(it.title, 4, it.liquid.size)
        assertTrue(it.title, it.stars.isNotEmpty() && it.dust.isNotEmpty() && it.haze.isNotEmpty())
        // The sky gives each background star one of three tints.
        assertEquals(it.title, 3, it.field.size)
    }

    @Test fun frostHasOneSilver() = assertEquals(1, Look.FROST.liquid.toSet().size)

    /** The flush of a distraction must not look like the theme's own colours. */
    @Test fun aDistractionStandsOut() = Look.entries.forEach { look ->
        fun apart(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
        val closest = look.liquid.minOf { apart(it, look.alert) }
        assertTrue("${look.title} $closest", closest > 0.5f)
    }
}

package com.kushal.focusorb.ui.orb

import org.junit.Assert.assertEquals
import org.junit.Test

class RollingCounterTest {
    @Test
    fun wheelsTurnTheShortWay() {
        assertEquals(-1f, nearestTurn(0f, 9, 10), 0f)
        assertEquals(10f, nearestTurn(9f, 0, 10), 0f)
        assertEquals(-1f, nearestTurn(0f, 5, 6), 0f)
        assertEquals(-5f, nearestTurn(0f, 5, 10), 0f)
        assertEquals(23f, nearestTurn(23f, 3, 10), 0f)
    }
}

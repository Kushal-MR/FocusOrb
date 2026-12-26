package com.kushal.focusorb.presentation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbScreenTest {
    @Test fun framesRunOnlyForAVisibleMovingOrb() {
        assertTrue(orbDrawsFrames(moving = true, hidden = false, covered = false, frozen = false))
        assertFalse(orbDrawsFrames(moving = true, hidden = true, covered = false, frozen = false))
        assertFalse(orbDrawsFrames(moving = true, hidden = false, covered = true, frozen = false))
        assertFalse(orbDrawsFrames(moving = true, hidden = false, covered = false, frozen = true))
        assertFalse(orbDrawsFrames(moving = false, hidden = false, covered = false, frozen = false))
    }
}

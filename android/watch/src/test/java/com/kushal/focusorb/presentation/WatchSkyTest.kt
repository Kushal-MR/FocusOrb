package com.kushal.focusorb.presentation

import com.kushal.focusorb.ui.orb.SkyShape
import com.kushal.focusorb.ui.orb.placeStars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import kotlin.math.hypot
import kotlin.random.Random

class WatchSkyTest {
    @Test fun theStarUsesTheWatchZoneAndClockPreference() {
        val start = Instant.parse("2026-12-25T13:00:00Z").toEpochMilli()
        val zone = ZoneId.of("Asia/Kolkata")
        assertEquals("25 Dec, 18:30", earnedTime(start, zone, is24Hour = true))
        assertEquals("25 Dec, 6:30 PM", earnedTime(start, zone, is24Hour = false))
    }

    @Test fun onlyStraightQuickFlicksChangeTheMonth() {
        fun move(x: Float, y: Float, time: Long, from: Float = 0.5f) = skyMove(from, x, y, time, dragged = true)
        assertEquals(SkyMove.OLDER, move(0.02f, 0.35f, 150))
        assertEquals(SkyMove.NEWER, move(-0.05f, -0.35f, 150))
        assertEquals("slow", SkyMove.TURN, move(0.02f, 0.35f, 600))
        assertEquals("slanted", SkyMove.TURN, move(0.25f, 0.35f, 150))
        assertEquals("sideways", SkyMove.TURN, move(0.4f, 0f, 150))
        assertEquals("from the edge", SkyMove.LEAVE, move(0.4f, 0.05f, 300, from = 0.03f))
        assertEquals("up along the edge", SkyMove.OLDER, move(0f, 0.35f, 150, from = 0.03f))
        assertEquals(SkyMove.TAP, skyMove(0.5f, 0.01f, 0f, 90, dragged = false))
        assertEquals(SkyMove.NOTHING, skyMove(0.5f, 0.01f, 0f, 900, dragged = false))
    }

    @Test fun theGlobeBendsBackAndForth() {
        for (r in listOf(0f, 0.05f, 0.2f, 0.4f, 0.6f)) {
            val there = Globe.bend(r * 0.6f, r * 0.8f)
            val back = Globe.unbend(there.x, there.y)
            assertEquals(r * 0.6f, back.x, 0.002f)
            assertEquals(r * 0.8f, back.y, 0.002f)
        }
        val distances = List(100) { it / 50f }
        assertTrue(distances.zipWithNext().all { (a, b) -> Globe.bend(b, 0f).x >= Globe.bend(a, 0f).x && Globe.size(b) <= Globe.size(a) && Globe.seen(b) <= Globe.seen(a) })
    }

    @Test fun lettingGoGlidesAndNeverLosesTheSky() {
        val globe = Turning(0.7f)
        globe.drag(-0.1f, 0f)
        assertEquals(0.1f, globe.x, 0.001f)
        globe.fling(-1f, 0f)
        repeat(20) { globe.advance(1 / 60f, held = false, still = false) }
        assertTrue(globe.x > 0.25f)
        repeat(8) { globe.fling(-30f, 12f); repeat(6) { globe.advance(1 / 60f, held = false, still = false) } }
        repeat(180) { globe.advance(1 / 60f, held = false, still = false) }
        assertTrue("${hypot(globe.x, globe.y)}", hypot(globe.x, globe.y) < 0.71f && !globe.moving)
    }

    @Test fun aTappedStarComesToTheFront() {
        val globe = Turning(0.7f)
        globe.turnTo(0.5f, -0.3f)
        repeat(120) { globe.advance(1 / 60f, held = false, still = false) }
        assertEquals(0.5f, globe.x, 0.005f)
        assertEquals(-0.3f, globe.y, 0.005f)
        assertTrue(!globe.moving)
    }

    /** Every star can be reached, and none lies on another. In screen widths, before the globe spreads the middle. */
    @Test fun starsHaveRoomInEveryMonth() {
        for (count in listOf(7, 20, 30)) repeat(40) { month ->
            val r = Random(month)
            val stars = List(count) { EarnedStar(StarSize.entries[r.nextInt(4)], 1_700_000_000_000 + r.nextLong(9_000_000_000), 0).inTheSky(it) }
            val scale = Globe.reach(count) / 0.47f
            val places = placeStars(stars, SkyShape.WATCH) { x, y -> hypot(x - 0.5f, y - 0.5f) < 0.47f }
            for (i in places.indices) {
                assertTrue(hypot(places[i].x - 0.5f, places[i].y - 0.5f) * scale <= Globe.reach(count))
                for (j in 0 until i) hypot(places[i].x - places[j].x, places[i].y - places[j].y).let { assertTrue("$count, $month: ${it * scale}", it * scale > 0.08f) }
            }
        }
    }
}

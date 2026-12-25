package com.kushal.focusorb.ui.orb

import com.kushal.focusorb.insights.FocusStar
import com.kushal.focusorb.insights.StarTier
import com.kushal.focusorb.sync.core.sessionUuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class GalaxyFieldTest {
    private val stars = List(120) {
        val r = Random(it)
        FocusStar(UUID.fromString(sessionUuid(1_700_000_000_000 + it * 7_000_000L)), StarTier.entries[it % 4], r.nextDouble(), r.nextDouble())
    }
    private val anywhere = { _: Float, _: Float -> true }

    @Test fun aNewSessionNeverMovesOlderStars() {
        assertEquals(placeStars(stars.take(40), allowed = anywhere), placeStars(stars.take(41), allowed = anywhere).take(40))
    }

    @Test fun starsStayOnScreenApartAndUnaligned() {
        val places = placeStars(stars, allowed = anywhere)
        assertTrue(places.all { it.x in 0.06f..0.94f && it.y in 0.12f..0.85f })
        val few = places.take(20)
        for (i in few.indices) for (j in 0 until i) {
            assertTrue(hypot((few[i].x - few[j].x) * 0.46f, few[i].y - few[j].y) > 0.04f)
        }
        // Evenly spaced stars look arranged. Scattered ones have both close and lonely neighbours.
        val nearest = few.map { a -> few.filter { it !== a }.minOf { hypot((a.x - it.x) * 0.46f, a.y - it.y) } }
        assertTrue(nearest.max() > nearest.min() * 1.5f)
    }

    /** Not one lucky month: the shortest distance between two stars over 200 different ones. */
    @Test fun noMonthPutsOneStarOnAnother() {
        fun shortest(count: Int) = (0 until 200).minOf { month ->
            val places = placeStars(List(count) {
                val r = Random(month * 1000 + it)
                FocusStar(UUID(r.nextLong(), r.nextLong()), StarTier.entries[r.nextInt(4)], r.nextDouble(), r.nextDouble())
            }, allowed = anywhere)
            places.indices.minOf { i -> (0 until i).minOfOrNull { hypot((places[i].x - places[it].x) * 0.46f, places[i].y - places[it].y) } ?: 1f }
        }
        val (normal, busy) = shortest(20) to shortest(60)
        println("Shortest distance: 20 stars $normal, 60 stars $busy")
        // On an 800 dp tall screen: 32 dp and 16 dp.
        assertTrue("$normal, $busy", normal > 0.04f && busy > 0.02f)
    }

    @Test fun starsKeepOffForbiddenGround() {
        val outside = { x: Float, y: Float -> hypot((x - 0.5f) * 0.46f, y - 0.35f) > 0.13f }
        assertTrue(placeStars(stars.take(12), allowed = outside).all { outside(it.x, it.y) })
    }

    @Test fun starsPartAroundTheFingerAndLeaveTheRestAlone() {
        fun sky(strength: Float) = buildList {
            GalaxyField().forEach(0.46f, 0f, Push(0f, 0f, strength), Push(), { _, _ -> 1f }) { x, y, r, _ -> add(Triple(x, y, r)) }
        }
        val calm = sky(0f)
        val touched = sky(1f)
        assertTrue(calm.size in 100..1500)
        fun close(all: List<Triple<Float, Float, Float>>) = all.count { hypot(it.first, it.second) < 0.08f }
        assertTrue("${close(calm)} to ${close(touched)}", close(touched) < close(calm) * 0.6f)
        // Far from the finger every star is exactly where it was.
        val far = touched.filter { abs(it.second) > 0.47f }
        assertTrue(far.isNotEmpty() && far.all { t -> calm.any { hypot(it.first - t.first, it.second - t.second) < 0.003f } })
    }

    @Test fun everyFocusedMinuteAddsOneSpeckAndMovesNoOther() {
        val timed = stars.take(5).mapIndexed { i, star -> star.copy(minutes = 20 + i) }
        fun shape(count: Int) = stardust(timed.take(count)).map { it.along to it.across }
        assertEquals(timed.sumOf { it.minutes }, shape(5).size)
        assertEquals(shape(4), shape(5).take(shape(4).size))
        assertEquals(MAX_SPECKS, stardust(stars.map { it.copy(minutes = 90) }).size)
    }

    @Test fun glintsAreShortAndFadeInAndOut() {
        val values = List(2000) { glint(it / 100f, 20f, 0f) }
        assertTrue(values.max() > 0.99f && values.count { it > 0f } in 140..170)
        assertTrue(values.zipWithNext().all { (a, b) -> abs(a - b) < 0.03f })
    }

    /** An older star never makes way for a new one, so a crowded month can't always avoid it. */
    @Test fun theBiggestStarsRarelyCrowdEachOther() {
        val crowded = (0 until 200).count { month ->
            val stars = List(20) {
                val r = Random(month * 1000 + it)
                FocusStar(UUID(r.nextLong(), r.nextLong()), StarTier.entries[r.nextInt(4)], r.nextDouble(), r.nextDouble())
            }
            val big = placeStars(stars, allowed = anywhere).filterIndexed { i, _ -> stars[i].tier == StarTier.EPIC }
            // On an 800 dp tall screen: 80 dp.
            big.indices.any { i -> (0 until i).any { hypot((big[i].x - big[it].x) * 0.46f, big[i].y - big[it].y) < 0.10f } }
        }
        println("Months with two big stars close together: $crowded of 200")
        assertTrue("$crowded", crowded <= 6)
    }

    @Test fun aMovedSkyIsStillFullOfStars() {
        fun sky(x: Float, y: Float) = buildList {
            GalaxyField().forEach(0.6f, 0f, Push(), Push(), { _, _ -> 1f }, 0.6f, x, y) { a, b, _, _ -> add(a to b) }
        }
        val calm = sky(0f, 0f).size
        for ((x, y) in listOf(0.5f to 0f, -0.4f to 0.6f, 0f to -1f)) assertTrue(sky(x, y).size in calm * 6 / 10..calm * 16 / 10)
        // A small step moves the stars, and doesn't replace them.
        val before = sky(0.3f, 0f)
        val after = sky(0.301f, 0f)
        assertTrue(after.count { a -> before.any { hypot(it.first - a.first, it.second - a.second) < 0.0015f } } > after.size * 9 / 10)
    }
}

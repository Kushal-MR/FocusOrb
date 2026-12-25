package com.kushal.focusorb.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeelTest {
    /** When each beat starts, in ms. */
    private fun Feel.starts(): List<Int> {
        var at = 0
        return beats.map { at += it.wait; at.also { _ -> at += it.length } }
    }

    @Test
    fun everyStrengthIsOneTheMotorKnows() {
        val all = with(Feel) { listOf(TICK, HOLD, START, PAUSE, GIVE_UP, BREATH, CRACK, DEEP_CRACK, SHATTER, DONE) } +
            StarSize.entries.map(Feel::birth) + (Ring.LEAST..Ring.MOST step Ring.STEP).map(Feel::step)
        all.flatMap { it.beats }.forEach { assertTrue(it.strength in 1..255 && it.length > 0 && it.wait >= 0) }
    }

    @Test
    fun theStarIsFeltExactlyWhenItLightsUp() = StarSize.entries.forEach { size ->
        val feel = Feel.birth(size)
        val lit = (Birth.LIT * 1000).toInt()
        val star = feel.starts().indexOf(lit)
        assertTrue(star > 0)
        val before = feel.beats.take(star)
        // It gathers: ever stronger and faster. Then a held breath.
        assertEquals(before.map { it.strength }.sorted(), before.map { it.strength })
        assertEquals(before.drop(1).map { it.wait }.sortedDescending(), before.drop(1).map { it.wait })
        assertTrue(feel.starts()[star - 1] + before.last().length <= Birth.GATHERED * 1000)
        assertTrue(feel.beats[star].strength > before.last().strength)
        // The words are being written by the time it has gone quiet.
        assertTrue(feel.length < Birth.WRITTEN * 1000)
    }

    @Test
    fun aLongerSessionLandsHarder() {
        fun star(size: StarSize) = Feel.birth(size).beats.maxOf { it.strength * it.length }
        assertEquals(StarSize.entries, StarSize.entries.sortedBy(::star))
        assertTrue(Feel.step(60).beats[0].strength > Feel.step(20).beats[0].strength)
        assertTrue(Feel.step(25) === Feel.TICK)
    }

    @Test
    fun bothCracksJumpWithThePicture() = listOf(Feel.CRACK, Feel.DEEP_CRACK).forEach { assertEquals(listOf(0, 250), it.starts().take(2)) }

    @Test
    fun aBreathIsNeverHard() = assertTrue(Feel.BREATH.beats.all { it.strength < 128 })
}

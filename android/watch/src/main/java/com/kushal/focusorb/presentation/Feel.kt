package com.kushal.focusorb.presentation

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** One push of the motor: it waits, then runs this long, this hard (1 to 255). All times in milliseconds. */
internal class Beat(val wait: Int, val length: Int, val strength: Int)

/**
 * Everything the wrist can feel. It is one language: rising is a beginning, falling is an end, hard and uneven is
 * glass, and soft never asks for attention.
 *
 * Written out by hand because the owner's watch silently ignores most of Android's ready-made ticks.
 *
 * @param touch It answers a finger, so it follows the watch's own setting for touch. The others belong to the timer.
 */
internal class Feel(val touch: Boolean, val beats: List<Beat>) {
    val length get() = beats.sumOf { it.wait + it.length }

    companion object {
        private fun touch(vararg beats: Beat) = Feel(true, beats.toList())
        private fun timer(vararg beats: Beat) = Feel(false, beats.toList())

        /** One step further: a minute mark, a theme, a star. */
        val TICK = touch(Beat(0, 12, 110))
        /** Something opened, or another month. */
        val HOLD = touch(Beat(0, 28, 220))
        val START = touch(Beat(0, 18, 90), Beat(70, 32, 230))
        val PAUSE = touch(Beat(0, 32, 200), Beat(70, 18, 80))
        val GIVE_UP = touch(Beat(0, 60, 200), Beat(50, 50, 120), Beat(60, 40, 60))

        /** The ring's usual times are easy to find without looking, and heavier for a larger star. */
        fun step(minutes: Int) =
            if (minutes in Ring.USUAL) touch(Beat(0, 22, 150 + 35 * SessionDuration(minutes).starSize.ordinal)) else TICK

        /** Ten more minutes. One slow breath, easy to miss while concentrating. */
        val BREATH = timer(Beat(0, 70, 35), Beat(0, 80, 75), Beat(0, 100, 115), Beat(0, 80, 70), Beat(0, 70, 30))

        /** The glass jumps twice, 0 and 250 ms after the hit. So do the cracks in WatchOrb. */
        val CRACK = timer(Beat(0, 110, 255), Beat(140, 70, 190))
        /** The same, harder, and it keeps trembling: one more and it breaks. */
        val DEEP_CRACK = timer(Beat(0, 150, 255), Beat(100, 150, 255), Beat(90, 30, 150), Beat(60, 30, 110), Beat(60, 30, 70))
        /** The hit, a held breath, the burst, and the last pieces. In time with WatchOrb. */
        val SHATTER = timer(Beat(0, 60, 255), Beat(210, 110, 255), Beat(70, 25, 140), Beat(90, 20, 110), Beat(150, 20, 80),
            Beat(230, 15, 60), Beat(330, 15, 40))

        /** Finished while nobody looks. Strong enough to notice, and it climbs, so it can't be mistaken for a crack. */
        val DONE = timer(Beat(0, 160, 110), Beat(120, 160, 170), Beat(120, 450, 255))

        /** The orb becoming a star, in time with [Birth]. The longer the session, the harder the star lands. */
        fun birth(size: StarSize): Feel {
            val beats = mutableListOf<Beat>()
            var at = 0
            fun beat(start: Int, length: Int, strength: Int) {
                beats += Beat(start - at, length, strength)
                at = start + length
            }
            // Faster and stronger while the light falls inwards. Then silence, until there is a star.
            var next = 60f
            var gap = 165f
            val gathered = Birth.GATHERED * 1000
            while (next + 30 <= gathered) {
                beat(next.toInt(), 30, (25 + 125 * next / gathered).toInt())
                next += gap
                gap *= 0.87f
            }
            val lit = (Birth.LIT * 1000).toInt()
            beat(lit, 100 + 30 * size.ordinal, 180 + 25 * size.ordinal)
            // Its glow settles.
            repeat(2 + size.ordinal) { beat(at + 170 + 25 * it, 35, 100 - 18 * it) }
            return Feel(false, beats)
        }
    }
}

/** Runs the watch's motor. A new feeling replaces the one before it. */
internal class Wrist(context: Context) {
    private val motor: Vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)

    fun play(feel: Feel) {
        val beats = feel.beats.flatMap { listOf(it.wait to 0, it.length to it.strength) }.filter { it.first > 0 }
        // Without a purpose, Android drops a vibration in battery saver and while another app is open.
        // A focus timer is an alarm: the wearer asked to be told.
        val purpose = AudioAttributes.Builder()
            .setUsage(if (feel.touch) AudioAttributes.USAGE_ASSISTANCE_SONIFICATION else AudioAttributes.USAGE_ALARM).build()
        @Suppress("DEPRECATION")
        motor.vibrate(VibrationEffect.createWaveform(beats.map { it.first.toLong() }.toLongArray(), beats.map { it.second }.toIntArray(), -1), purpose)
    }
}

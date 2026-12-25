package com.kushal.focusorb.ui.orb

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.kushal.focusorb.ui.theme.LocalLook

enum class OrbState { READY, FOCUSING, PAUSED }

/**
 * The liquid orb.
 *
 * @param fill How much of the session has passed, 0..1. The orb fills with light.
 * @param distractions Any increase while on screen makes the orb flinch once.
 * @param galaxy Tells the orb how the finger moves it. Without it the orb stays in its place.
 */
@Composable
fun FocusOrb(state: OrbState, fill: Float, distractions: Int, modifier: Modifier = Modifier, galaxy: GalaxyState? = null) {
    val still = animationsOff()
    val look = LocalLook.current
    val energy by animateFloatAsState(
        when (state) { OrbState.FOCUSING -> 1f; OrbState.READY -> 0.35f; OrbState.PAUSED -> 0f },
        tween(900, easing = FastOutSlowInEasing), label = "orb energy"
    )
    val level by animateFloatAsState(fill.coerceIn(0f, 1f), tween(1000), label = "orb level")

    val alarm = remember { Animatable(0f) }
    var seen by remember { mutableIntStateOf(distractions) }
    LaunchedEffect(distractions) {
        val hit = distractions > seen
        seen = distractions
        if (hit) {
            alarm.snapTo(1f)
            alarm.animateTo(0f, tween(1400, easing = FastOutSlowInEasing))
        }
    }

    // Moves the finished picture, so the space the orb takes up on the page never changes.
    val moved = modifier.graphicsLayer {
        galaxy?.takeIf { it.orbStep >= 0 }?.let {
            translationX = it.orbMotion.x * it.orbRadius
            translationY = it.orbMotion.y * it.orbRadius
        }
    }
    // Only for the shader: older phones draw a still orb, and the frame loop would drain their battery.
    val time = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) orbTime(state, still) else remember { mutableFloatStateOf(12f) }
    // Reading the step makes the orb follow every movement.
    OrbSurface(look, time, { level }, { energy }, { alarm.value }, moved) { galaxy?.takeIf { it.orbStep >= 0 }?.orbMotion }
}

/**
 * Seconds that drive the liquid. Compose stops delivering frames when the app
 * is hidden, so this costs nothing in the background.
 */
@Composable
private fun orbTime(state: OrbState, still: Boolean): State<Float> {
    val time = remember { mutableFloatStateOf(12f) }
    val current by rememberUpdatedState(state)
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                // This phone can draw 144 frames a second. Slow liquid looks the
                // same at 60, or 30 when idle, and needs far less drawing.
                val gap = if (current == OrbState.FOCUSING) 16_000_000L else 32_000_000L
                val elapsed = now - last
                if (elapsed >= gap) {
                    last = now
                    val speed = if (current == OrbState.PAUSED) 0.15f else 1f
                    // A long gap means the app was hidden. Don't jump ahead.
                    time.floatValue += (elapsed / 1e9f).coerceAtMost(0.1f) * speed
                }
            }
        }
    }
    return time
}

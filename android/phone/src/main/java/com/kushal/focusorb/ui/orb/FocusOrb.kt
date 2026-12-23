package com.kushal.focusorb.ui.orb

import android.graphics.RuntimeShader
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.kushal.focusorb.ui.theme.Coral
import com.kushal.focusorb.ui.theme.OrbFrost
import com.kushal.focusorb.ui.theme.OrbDeep
import com.kushal.focusorb.ui.theme.Starlight

enum class OrbState { READY, FOCUSING, PAUSED }

/** The visible ball as a share of the drawing area. The rest is room for its glow. */
const val ORB_RADIUS_FRACTION = 0.62f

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
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // Only here: older phones draw a still orb, and the frame loop would drain their battery.
        ShaderOrb(orbTime(state, still), { level }, { energy }, { alarm.value }, galaxy, moved)
    } else {
        DrawnOrb({ level }, { energy }, { alarm.value }, moved)
    }
}

/** True when the user has turned animations off in Android's accessibility settings. */
@Composable
fun animationsOff(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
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

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun ShaderOrb(time: State<Float>, fill: () -> Float, energy: () -> Float, alarm: () -> Float,
    galaxy: GalaxyState?, modifier: Modifier) {
    val shader = remember { RuntimeShader(ORB_SHADER) }
    // [modifier] already is its own layer, so a new orb frame doesn't redraw the sky behind it.
    Spacer(modifier.drawWithCache {
        shader.setFloatUniform("size", size.width, size.height)
        val brush = ShaderBrush(shader)
        onDrawBehind {
            // Read here, not in composition: a new frame then only redraws,
            // instead of running the composable again 60 times a second.
            shader.setFloatUniform("time", time.value)
            shader.setFloatUniform("fill", fill())
            shader.setFloatUniform("energy", energy())
            shader.setFloatUniform("alarm", alarm())
            val motion = galaxy?.takeIf { it.orbStep >= 0 }?.orbMotion
            shader.setFloatUniform("slosh", motion?.sloshX ?: 0f, motion?.sloshY ?: 0f)
            shader.setFloatUniform("churn", motion?.churn ?: 0f)
            shader.setFloatUniform("oval", motion?.ovalX ?: 0f, motion?.ovalY ?: 0f)
            drawRect(brush)
        }
    })
}

/** Android 9 to 12 can't run AGSL, so the same states are drawn with gradients. */
@Composable
private fun DrawnOrb(fill: () -> Float, energy: () -> Float, alarm: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val outer = size.minDimension / 2
        val radius = outer * ORB_RADIUS_FRACTION
        val glow = lerp(OrbFrost, Coral, alarm())
        drawCircle(Brush.radialGradient(
            0.55f to glow.copy(alpha = 0.18f + 0.35f * energy()), 1f to Color.Transparent,
            center = center, radius = outer), outer)
        drawCircle(Brush.radialGradient(listOf(lerp(OrbFrost, Coral, alarm() * 0.6f), OrbDeep),
            center = center - Offset(radius * 0.3f, radius * 0.4f), radius = radius * 1.6f), radius)
        if (fill() > 0f) {
            val ball = Path().apply { addOval(Rect(center, radius)) }
            clipPath(ball) {
                val top = center.y + radius - 2 * radius * fill()
                drawRect(Starlight.copy(alpha = 0.35f), Offset(center.x - radius, top),
                    Size(radius * 2, center.y + radius - top))
            }
        }
        drawCircle(Brush.radialGradient(listOf(Starlight.copy(alpha = 0.45f), Color.Transparent),
            center = center - Offset(radius * 0.36f, radius * 0.46f), radius = radius * 0.5f), radius)
    }
}

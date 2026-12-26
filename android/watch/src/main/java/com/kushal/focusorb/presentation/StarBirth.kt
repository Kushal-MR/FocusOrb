package com.kushal.focusorb.presentation

import android.os.Build
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.wear.compose.material.MaterialTheme
import com.kushal.focusorb.insights.isFlawless
import com.kushal.focusorb.sync.core.sessionUuid
import com.kushal.focusorb.ui.orb.DustWords
import com.kushal.focusorb.ui.orb.Sparks
import com.kushal.focusorb.ui.orb.StarPainter
import com.kushal.focusorb.ui.orb.WritingDust
import com.kushal.focusorb.ui.orb.animationsOff
import com.kushal.focusorb.ui.orb.burstOfDust
import com.kushal.focusorb.ui.orb.starSeed
import com.kushal.focusorb.ui.theme.LocalLook
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** When what happens at the end of a session, in seconds. Feel.birth follows the same times. */
internal object Birth {
    /** The orb has drawn its light together into one point. */
    const val GATHERED = 1.15f
    /** After a held breath the star lights up. */
    const val LIT = 1.30f
    const val WORDS_AT = LIT + 0.55f
    const val SECOND_LINE_AT = WORDS_AT + 0.70f
    /** Everything is written. From here it only shines. */
    const val WRITTEN = SECOND_LINE_AT + WritingDust.LENGTH
    /** The words leave. Then the galaxy opens around the star, and it flies to its place there. */
    const val LEAVES = 6.6f
    const val LENGTH = LEAVES + 0.45f

    fun pictureTime(t: Float, still: Boolean): Float = if (still && t >= 0f) WRITTEN else t

    /** The orb's size: it breathes in, then its light falls inwards, faster and faster. */
    fun orb(t: Float): Float = when {
        t >= GATHERED -> 0f
        t < 0.4f -> 1f + 0.06f * FastOutSlowInEasing.transform((t / 0.4f).coerceAtLeast(0f))
        else -> 1.06f - 1.0f * ((t - 0.4f) / (GATHERED - 0.4f)).let { it * it * it }
    }

    /** The star's size: it shoots out a little too far and settles. */
    fun star(t: Float): Float = if (t <= LIT) 0f else (t - LIT).let { 1f - 0.9f * exp(-4.2f * it) * cos(6.5f * it) }
}

/** Half the width of the star's picture, as a share of the screen. The longer the session, the larger, as in the galaxy. */
internal val STAR_SIZE = floatArrayOf(0.40f, 0.46f, 0.53f, 0.60f)

/** The most pixels its picture may be wide. */
internal const val STAR_PIXELS = 340f

/**
 * A finished session: all its light gathers in one point, and a star lights up. It is the same star the phone
 * will show for this session, because both get its shape from the session's name.
 *
 * @param seconds Since the end began. Read while drawing.
 */
@Composable
internal fun BoxScope.StarBirth(session: Long, duration: SessionDuration, health: Int, touch: OrbTouch, seconds: () -> Float) {
    val look = LocalLook.current
    val still = animationsOff()
    val latestSeconds by rememberUpdatedState(seconds)
    // Hold the finished picture until the parent opens Galaxy.
    val held by remember { derivedStateOf(structuralEqualityPolicy()) { Birth.pictureTime(latestSeconds(), still = true) } }
    val time = if (still) ({ held }) else seconds
    val seed = remember(session) { starSeed(UUID.fromString(sessionUuid(session))) }
    val hits = 3 - health
    val incoming = remember(session) { Random(session).let { r -> List(110) { Incoming(r) } } }
    val dust = remember(session) { burstOfDust(230, session) }
    val sparks = remember { Sparks(110) }
    val grains = remember(look) { look.liquid.map { lerp(it, look.pale, 0.55f).toArgb() } }
    val own = look.stars[(seed * 997f).toInt() % look.stars.size]
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat()
        val ball = width * ORB_BALL_RADIUS
        val home = Offset(width / 2, width * ORB_CENTRE_Y)
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val t = time()
            if (t <= 0f) return@Canvas
            val centre = home
            if (t < Birth.LIT) {
                for (one in incoming) one.add(sparks, t, centre, ball, grains)
                drawIntoCanvas { sparks.draw(it.nativeCanvas) }
            }
            // The point all light falls into. It is all there is for a moment, then it flashes.
            val near = ((t - 0.55f) / (Birth.GATHERED - 0.55f)).coerceIn(0f, 1f)
            val lit = t - Birth.LIT
            if (lit < 0f) glow(centre, ball * (0.75f - 0.45f * near), look.heart, 0.95f * near * near)
            else {
                glow(centre, ball * (0.8f + 1.9f * (1 - exp(-9f * lit))), own, exp(-5f * lit))
                glow(centre, ball * (0.7f + 1.3f * (1 - exp(-12f * lit))), look.heart, exp(-7f * lit))
                // Older versions of Android can't run the star's shader.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
                    plainStar(centre, Birth.star(t) * STAR_SIZE[duration.starSize.ordinal] * width, own, look.heart)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // A long session's star fills the screen. Painted smaller and stretched, it stays smooth to watch.
            val full = width * STAR_SIZE[duration.starSize.ordinal] * 2
            val painted = full.coerceAtMost(STAR_PIXELS)
            Spacer(Modifier.align(Alignment.TopCenter).offset { IntOffset(0, (home.y - painted / 2).roundToInt()) }
                .requiredSize(with(LocalDensity.current) { painted.toDp() }).graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    val t = time()
                    scaleX = Birth.star(t) * full / painted
                    scaleY = scaleX
                    alpha = if (t < Birth.LIT) 0f else ((t - Birth.LIT) / 0.06f).coerceIn(0f, 1f)
                }.drawBehind {
                    drawIntoCanvas {
                        StarPainter.draw(it.nativeCanvas, look, size.width / 2, size.height / 2, size.width / 2, seed, duration.starSize.ordinal,
                            isFlawless(duration.minutes, hits), 7f + time(), 1f,
                            if (touch.step >= 0) touch.motion.sloshX else 0f, touch.motion.sloshY)
                    }
                })
        }
        val colours = MaterialTheme.colors
        val since = { time() - Birth.LIT }
        Column(Modifier.align(Alignment.TopCenter).offset(y = maxWidth * STAR_WORDS_Y).graphicsLayer {
            alpha = 1 - ((time() - Birth.LEAVES) / 0.45f).coerceIn(0f, 1f)
        }, horizontalAlignment = Alignment.CenterHorizontally) {
            DustWords("${duration.minutes} min focused", MaterialTheme.typography.title3.copy(color = colours.onBackground), look, dust,
                home, ball, since, Birth.WORDS_AT - Birth.LIT)
            DustWords(when (hits) { 0 -> "No distractions"; 1 -> "1 distraction"; else -> "$hits distractions" },
                MaterialTheme.typography.body2.copy(color = colours.onSurfaceVariant), look, emptyList(),
                home, ball, since, Birth.SECOND_LINE_AT - Birth.LIT)
        }
    }
}

private const val STAR_WORDS_Y = 0.715f

/** Light that is drawn in from around the orb, in a curve, like water into a drain. */
private class Incoming(random: Random) {
    private val angle = random.nextFloat() * 2 * PI.toFloat()
    private val far = 1.25f + 0.95f * random.nextFloat()
    private val start = 0.05f + 0.45f * random.nextFloat()
    private val arrives = Birth.GATHERED - 0.12f * random.nextFloat()
    private val size = 0.007f + 0.012f * random.nextFloat() * random.nextFloat()
    private val hue = random.nextInt(4)

    fun add(sparks: Sparks, t: Float, centre: Offset, ball: Float, colours: List<Int>) {
        val way = ((t - start) / (arrives - start)).coerceIn(0f, 1f)
        if (way <= 0f || way >= 1f) return
        val fall = way * way * way
        val r = far * (1 - fall) * ball
        val a = angle + 1.5f * fall
        sparks.add(centre.x + cos(a) * r, centre.y + sin(a) * r, size * ball, colours[hue % colours.size], (way / 0.25f).coerceAtMost(1f) * 0.9f)
    }
}

private fun DrawScope.glow(at: Offset, radius: Float, colour: Color, strength: Float) {
    if (strength < 0.01f) return
    // Many steps, or the eye finds a ring wherever the slope changes.
    val steps = Array(13) { i -> (i / 12f).let { r -> r to colour.copy(alpha = strength * exp(-5.5f * r * r) * (1 - r)) } }
    drawCircle(Brush.radialGradient(*steps, center = at, radius = radius),
        radius, at, blendMode = BlendMode.Plus)
}

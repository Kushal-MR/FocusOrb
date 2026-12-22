package com.kushal.focusorb.ui.orb

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kushal.focusorb.insights.FocusStar
import com.kushal.focusorb.insights.StarTier
import com.kushal.focusorb.ui.theme.Gold
import com.kushal.focusorb.ui.theme.Ink
import com.kushal.focusorb.ui.theme.Starlight
import java.util.UUID
import kotlin.math.hypot
import kotlin.random.Random

/**
 * One star per completed session, on faint background dust.
 *
 * @param stars Null while loading, so a star that was already there isn't mistaken for a new one.
 * @param orbRadius Stars keep this far from the middle. Zero when there is no orb here.
 */
@Composable
fun Sky(stars: List<FocusStar>?, description: String, modifier: Modifier = Modifier, orbRadius: Dp = 0.dp) {
    val haptics = LocalHapticFeedback.current
    val still = animationsOff()
    var settled by remember { mutableStateOf<Set<UUID>?>(null) }
    val birth = remember { Animatable(0f) }

    LaunchedEffect(stars) {
        if (stars == null) return@LaunchedEffect
        val ids = stars.map { it.sessionId }.toSet()
        val before = settled
        // With no orb on screen there is nothing for the light to leave from.
        if (before != null && !still && orbRadius > 0.dp && (ids - before).isNotEmpty()) {
            birth.snapTo(0f)
            birth.animateTo(1f, tween(1300, easing = FastOutSlowInEasing))
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        settled = ids
    }

    Spacer(modifier.fillMaxSize().drawWithCache {
        // The same seed every time: this is scenery and must not move between visits.
        val random = Random(7)
        val dust = List((size.width * size.height / (34.dp.toPx() * 34.dp.toPx())).toInt()) {
            Triple(Offset(random.nextFloat() * size.width, random.nextFloat() * size.height),
                (0.35f + random.nextFloat() * 0.4f).dp.toPx(), 0.08f + random.nextFloat() * 0.18f)
        }
        onDrawBehind { for ((at, radius, alpha) in dust) drawCircle(Ink, radius, at, alpha) }
    })
    Canvas(modifier.fillMaxSize().semantics { contentDescription = description }) {
        for (star in stars.orEmpty()) {
            val home = starPosition(star.x.toFloat(), star.y.toFloat(), size.width, size.height, 20.dp.toPx(), orbRadius.toPx())
                .let { (x, y) -> Offset(x, y) }
            if (settled?.contains(star.sessionId) != false) {
                drawStar(star.tier, home, 1f)
            } else {
                val p = birth.value
                // Brighter on the way, then it settles to its real size.
                drawStar(star.tier, center + (home - center) * p, 1f + 0.9f * (1f - p))
            }
        }
    }
}

private fun DrawScope.drawStar(tier: StarTier, at: Offset, scale: Float) {
    val radius = scale * when (tier) {
        StarTier.SMALL -> 1.6.dp
        StarTier.MEDIUM -> 2.2.dp
        StarTier.LARGE -> 3.dp
        StarTier.EPIC -> 3.8.dp
    }.toPx()
    val color = if (tier == StarTier.EPIC) Gold else Starlight
    val halo = radius * 5.5f
    drawCircle(Brush.radialGradient(
        0f to color.copy(alpha = 0.50f), 0.35f to color.copy(alpha = 0.14f), 1f to Color.Transparent,
        center = at, radius = halo), halo, at)
    if (tier >= StarTier.LARGE) {
        // Long sessions get the thin cross a bright star makes in a photograph,
        // so length can be told by shape and not only by size or colour.
        val arm = radius * 4.2f
        for (d in listOf(Offset(arm, 0f), Offset(0f, arm))) {
            drawLine(Brush.linearGradient(listOf(Color.Transparent, color.copy(alpha = 0.8f), Color.Transparent),
                at - d, at + d), at - d, at + d, 1.dp.toPx())
        }
    }
    drawCircle(color, radius, at)
    drawCircle(Color.White, radius * 0.55f, at, alpha = 0.9f)
}

/**
 * Turns a star's 0..1 place into pixels. A star that would land behind the orb is
 * moved straight outwards into the ring around it. Nearer ones stay nearer, so two
 * stars don't end up stacked on the orb's edge.
 */
internal fun starPosition(
    x: Float, y: Float, width: Float, height: Float, margin: Float, orbRadius: Float
): Pair<Float, Float> {
    val cx = width / 2
    val cy = height / 2
    val dx = margin + x * (width - 2 * margin) - cx
    val dy = margin + y * (height - 2 * margin) - cy
    val distance = hypot(dx, dy)
    val room = minOf(width, height) / 2 - margin
    if (distance >= orbRadius || room <= orbRadius) return cx + dx to cy + dy
    if (distance < 0.5f) return cx to cy - orbRadius
    val moved = orbRadius + distance / orbRadius * (room - orbRadius)
    return cx + dx / distance * moved to cy + dy / distance * moved
}

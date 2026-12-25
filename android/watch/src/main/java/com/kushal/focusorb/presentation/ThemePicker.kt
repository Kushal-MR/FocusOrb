package com.kushal.focusorb.presentation

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.util.lerp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.kushal.focusorb.ui.orb.ORB_RADIUS_FRACTION
import com.kushal.focusorb.ui.orb.OrbMotion
import com.kushal.focusorb.ui.orb.OrbSurface
import com.kushal.focusorb.ui.orb.animationsOff
import com.kushal.focusorb.ui.theme.Look
import com.kushal.focusorb.ui.theme.LookChoice
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The orb steps back a little, so there is room for the ones beside it. As shares of the screen's width. */
private const val CENTRE_Y = 0.345f
private const val RADIUS = 0.232f
private const val APART = 0.58f

/** One theme's orb, with its own liquid. */
private class Sample(start: Float) {
    val time = mutableFloatStateOf(start)
    val motion = OrbMotion()
    /** Goes up when the ball moved. Reading it while placing the orb makes it follow [motion]. */
    var step by mutableIntStateOf(0)
    /** Seconds the liquid has flowed since it was last painted. */
    var unpainted = 0f
}

/** How far this page is from the middle, in pages. */
private fun PagerState.away(page: Int) = page - (currentPage + currentPageOffsetFraction)

/**
 * Choose a theme the way a watch face is chosen: hold the orb, then swipe between the others.
 *
 * It begins and ends with the orb exactly where [WatchOrb] draws it, so that one seems to step back and return.
 * What is in the middle is chosen.
 */
@Composable
internal fun ThemePicker(touch: OrbTouch, onClose: () -> Unit) {
    val context = LocalContext.current
    val wrist = remember { Wrist(context) }
    val still = animationsOff()
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(LookChoice.get(context).ordinal) { Look.entries.size }
    val samples = remember { Look.entries.map { Sample(touch.time.floatValue) } }
    val open = remember { Animatable(0f) }

    fun close() {
        if (open.targetValue == 0f && open.isRunning) return
        LookChoice.set(context, Look.entries[pager.currentPage])
        scope.launch {
            if (!still) open.animateTo(0f, tween(320, easing = FastOutSlowInEasing))
            touch.time.floatValue = samples[pager.currentPage].time.floatValue
            onClose()
        }
    }
    BackHandler { close() }

    LaunchedEffect(Unit) { if (still) open.snapTo(1f) else open.animateTo(1f, spring(0.78f, 240f)) }
    LaunchedEffect(pager) {
        launch { snapshotFlow { pager.currentPage }.drop(1).collect { wrist.play(Feel.TICK) } }
        // Not on the way there: a new theme redraws everything, which would hold up the swipe.
        snapshotFlow { pager.settledPage }.drop(1).collect { LookChoice.set(context, Look.entries[it]) }
    }
    LaunchedEffect(still) {
        if (still || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LaunchedEffect
        var last = withFrameNanos { it }
        var before = pager.away(0)
        var turn = 0
        while (true) withFrameNanos { now ->
            val near = samples.withIndex().filter { abs(pager.away(it.index)) < 0.8f }
            val busy = pager.isScrollInProgress || open.isRunning || near.any { it.value.motion.moving }
            if (now - last <= if (busy) 0L else 28_000_000L) return@withFrameNanos
            val seconds = ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            val place = pager.away(0)
            // In orb radii a second. Liquid stays behind when its glass moves, so it is pushed the other way.
            val push = -(place - before) * APART / RADIUS / seconds * 0.6f
            before = place
            turn++
            for ((i, sample) in near) {
                // The orbs glide on every frame, but two at once are too much to paint. So they take turns.
                sample.unpainted += seconds
                if (near.size == 1 || (i + turn) % 2 == 0) {
                    sample.time.floatValue += sample.unpainted
                    sample.unpainted = 0f
                }
                val moved = sample.motion.moving
                sample.motion.advance(seconds, pager.isScrollInProgress && abs(push) > 0.05f, push, 0f)
                if (moved || sample.motion.moving) sample.step++
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = open.value.coerceIn(0f, 1f)) }) {
        val screen = constraints.maxWidth.toFloat()
        val side = maxWidth * (ORB_BALL_RADIUS * 2 / ORB_RADIUS_FRACTION) * SHARPNESS
        val orbAt = maxWidth * ORB_CENTRE_Y - side / 2
        val nameAt = maxWidth * 0.605f
        HorizontalPager(pager, Modifier.fillMaxSize(), PaddingValues(horizontal = maxWidth * ((1 - APART) / 2)),
            PageSize.Fixed(maxWidth * APART), beyondViewportPageCount = 1) { page ->
            val look = Look.entries[page]
            val sample = samples[page]
            Box(Modifier.fillMaxSize().clickable(null, null, onClickLabel = "Choose") {
                if (page == pager.currentPage) close() else scope.launch { pager.animateScrollToPage(page) }
            }.semantics { contentDescription = "${look.title} theme" }) {
                OrbSurface(look, sample.time, { 0f }, { 0.35f }, { 0f },
                    Modifier.align(Alignment.TopCenter).offset(y = orbAt).requiredSize(side).graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        val away = abs(pager.away(page)).coerceAtMost(1f)
                        val ball = screen * lerp(ORB_BALL_RADIUS, RADIUS, open.value)
                        val pushed = sample.step >= 0
                        translationX = if (pushed) sample.motion.x * ball else 0f
                        translationY = screen * (CENTRE_Y - ORB_CENTRE_Y) * open.value + if (pushed) sample.motion.y * ball else 0f
                        scaleX = ball / (screen * ORB_BALL_RADIUS) * (1 - 0.22f * away) / SHARPNESS
                        scaleY = scaleX
                        // The others appear once the first has made room.
                        alpha = lerp(1f, 0.6f * open.value.coerceIn(0f, 1f), away)
                    }) { sample.motion }
                Text(look.title, Modifier.align(Alignment.TopCenter).offset(y = nameAt).graphicsLayer {
                    alpha = ((1 - 2.2f * abs(pager.away(page))) * open.value).coerceIn(0f, 1f)
                }, style = MaterialTheme.typography.title2, color = look.accent)
            }
        }
        Pill("Done", ::close, Modifier.align(Alignment.TopCenter).offset(y = maxWidth * 0.745f)
            .graphicsLayer { alpha = open.value.coerceIn(0f, 1f) })
    }
}

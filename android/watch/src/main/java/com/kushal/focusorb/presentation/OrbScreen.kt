package com.kushal.focusorb.presentation

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.kushal.focusorb.ui.orb.BrokenOrb
import com.kushal.focusorb.ui.orb.BurstingOrb
import com.kushal.focusorb.ui.orb.DustWords
import com.kushal.focusorb.ui.orb.GlassBreak
import com.kushal.focusorb.ui.orb.GlassCracks
import com.kushal.focusorb.ui.orb.Grain
import com.kushal.focusorb.ui.orb.ORB_RADIUS_FRACTION
import com.kushal.focusorb.ui.orb.OrbMotion
import com.kushal.focusorb.ui.orb.OrbSurface
import com.kushal.focusorb.ui.orb.RollingCounter
import com.kushal.focusorb.ui.orb.WritingDust
import com.kushal.focusorb.ui.orb.animationsOff
import com.kushal.focusorb.ui.orb.crackPicture
import com.kushal.focusorb.ui.orb.orbEdge
import com.kushal.focusorb.ui.theme.LocalLook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The orb's place on a round screen, as shares of the screen's width. Words go below it, the clock above. */
internal const val ORB_CENTRE_Y = 0.395f
internal const val ORB_BALL_RADIUS = 0.268f
private const val WORDS_Y = 0.70f

/** The liquid is painted a little smaller and stretched. It is soft anyway, and half the pixels is half the battery. */
internal const val SHARPNESS = 0.7f

/** How much the orb strains just before it bursts. */
private const val SWELL = 1.03f

internal fun orbDrawsFrames(moving: Boolean, hidden: Boolean, covered: Boolean, frozen: Boolean) =
    moving && !hidden && !covered && !frozen

/** What the orb has been through: the finger that pushes its liquid, and its cracks. Outlives a moment of the screen being off. */
@Stable
class OrbTouch {
    /** Another page covers the orb, so it needn't move. */
    var hidden by mutableStateOf(false)
    /** The themes are being shown. They have this orb among them, so the one behind them disappears. */
    var themes by mutableStateOf(false)
    /** How far the liquid has flowed. */
    internal val time = mutableFloatStateOf(12f)
    internal val motion = OrbMotion()
    internal var finger: Offset? = null
    private var last: Offset? = null
    /** The screen's width in pixels. */
    internal var screen = 0f
    /** Goes up with every step of [motion]. Reading it while drawing makes the orb follow. */
    internal var step by mutableIntStateOf(0)
        private set
    val active get() = finger != null || motion.moving || blow > 0f

    /** This session's cracks, ready before they are needed. */
    internal var glass by mutableStateOf<GlassCracks?>(null)
        private set
    internal var cracks by mutableStateOf<Bitmap?>(null)
        private set
    internal var pieces: GlassBreak? = null
        private set
    /** The damage the screen has shown so far. With the wrist down it can fall behind, and then catches up. */
    internal var shownHealth = 3
    /** Seconds left of the push that comes with a hit. */
    private var blow = 0f

    internal suspend fun newGlass() {
        cracks = null
        val next = GlassCracks(System.nanoTime())
        val falling: GlassBreak
        val picture = withContext(Dispatchers.Default) {
            falling = GlassBreak(next)
            crackPicture(next)
        }
        pieces = falling
        glass = next
        cracks = picture
    }

    /** Something hit the glass where it cracks. The ball jolts away from there and its liquid splashes. */
    internal fun knock() { blow = 0.06f }

    internal fun advance(seconds: Float, radius: Float) {
        val now = finger
        val before = last
        last = now
        // The first moment of a touch has no speed yet, so a tap doesn't kick the orb.
        val hit = glass?.impact.takeIf { blow > 0f }
        blow = (blow - seconds).coerceAtLeast(0f)
        val drag = when {
            hit != null -> Offset(-hit.x, -hit.y) * 45f
            now != null && before != null -> (now - before) / (radius * seconds)
            else -> Offset.Zero
        }
        val wasMoving = motion.moving
        motion.advance(seconds, now != null || hit != null, drag.x, drag.y)
        if (wasMoving || motion.moving) step++
    }
}

/** Lets the orb feel a finger anywhere on the screen, without taking the touch from taps or swipes. */
fun Modifier.touchesOrb(touch: OrbTouch) = pointerInput(touch) {
    awaitPointerEventScope {
        try {
            while (true) touch.finger = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed }?.position
        } finally {
            touch.finger = null
        }
    }
}

/**
 * The same liquid orb as on the phone.
 *
 * A third distraction breaks it. This also shows the words after that.
 *
 * @param scale For the end of a session, when it breathes in and collapses. Read while drawing.
 */
@Composable
internal fun BoxScope.WatchOrb(state: SessionState, progress: Float, health: Int, touch: OrbTouch, minutes: Int, remainingMs: Long,
    scale: () -> Float) {
    val look = LocalLook.current
    val still = animationsOff()
    val energy by animateFloatAsState(
        when (state) { SessionState.IDLE -> 0.35f; SessionState.PAUSED -> 0f; else -> 1f },
        tween(900, easing = FastOutSlowInEasing), label = "orb energy")
    // Eased by the frame loop below. An animation of its own would restart with every second of the countdown,
    // and so keep the watch drawing at full speed for the whole session.
    val target by rememberUpdatedState(progress.coerceIn(0f, 1f))
    val level = remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    val moving = !still && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    val time = touch.time
    val alarm = remember { Animatable(0f) }
    val crack = remember { Animatable((3f - touch.shownHealth).coerceIn(0f, 2f)) }
    // The orb as it bursts, and for how long it has been broken. Below 0 it still holds.
    var burst by remember { mutableStateOf<BurstingOrb?>(null) }
    val brokenFor = remember { mutableFloatStateOf(if (health <= 0 && touch.shownHealth <= 0) FAILED_LENGTH else -1f) }
    var frozen by remember { mutableStateOf(false) }
    val lastPicture = rememberGraphicsLayer()
    val arrival = remember { Animatable(1f) }
    LaunchedEffect(health) {
        val hit = health < touch.shownHealth
        touch.shownHealth = health
        if (health > 0 && brokenFor.floatValue >= 0f) {
            // A new orb after a broken one.
            arrival.snapTo(0f)
            alarm.snapTo(0f)
            burst = null
            brokenFor.floatValue = -1f
            frozen = false
            launch { arrival.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
        }
        if (health <= 0) {
            val pieces = touch.pieces
            if (hit && !still && pieces != null) {
                // The hit, then the orb holds its breath. That stillness is what gives the burst its force.
                touch.knock()
                crack.snapTo(2f)
                alarm.snapTo(1f)
                alarm.animateTo(0.3f, tween(200, easing = LinearOutSlowInEasing))
                frozen = true
                val start = withFrameNanos { it }
                withFrameNanos { }
                val picture = lastPicture.toImageBitmap().asAndroidBitmap()
                while (withFrameNanos { it } - start < 60_000_000L) Unit
                val screen = touch.screen
                val at = time.floatValue; val alive = energy; val red = alarm.value
                burst = BurstingOrb(pieces, picture, screen * ORB_BALL_RADIUS * 2 / ORB_RADIUS_FRACTION * SWELL,
                    Offset(screen / 2, screen * ORB_CENTRE_Y) + Offset(touch.motion.x, touch.motion.y) * (screen * ORB_BALL_RADIUS)
                ) { angle -> orbEdge(angle, at, alive, red, touch.motion) }
                val begin = withFrameNanos { it }
                brokenFor.floatValue = 0f
                while (brokenFor.floatValue < FAILED_LENGTH) withFrameNanos { brokenFor.floatValue = (it - begin) / 1e9f }
            }
            // Also stops the liquid, which nobody sees any more.
            frozen = true
            brokenFor.floatValue = FAILED_LENGTH
            return@LaunchedEffect
        }
        val damage = (3f - health).coerceIn(0f, 2f)
        if (!hit || still) crack.snapTo(damage)
        if (hit) {
            alarm.snapTo(1f)
            launch { alarm.animateTo(0f, tween(1400, easing = FastOutSlowInEasing)) }
            touch.knock()
            // Glass breaks in jumps. These two fall together with the two jolts on the wrist (Feel.CRACK).
            val before = crack.value
            crack.animateTo(damage, keyframes {
                durationMillis = 520
                before + (damage - before) * 0.55f at 130 using LinearOutSlowInEasing
                before + (damage - before) * 0.60f at 250 using LinearOutSlowInEasing
            })
        }
    }
    LaunchedEffect(state == SessionState.IDLE) { if (state == SessionState.IDLE || touch.cracks == null) touch.newGlass() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = constraints.maxWidth.toFloat()
        SideEffect { touch.screen = screen }
        val now by rememberUpdatedState(state)
        val drawFrames = orbDrawsFrames(moving, touch.hidden, touch.themes, frozen)
        LaunchedEffect(drawFrames, screen) {
            // Start with a fresh frame time when the orb comes back into view.
            if (!drawFrames) return@LaunchedEffect
            var last = withFrameNanos { it }
            while (true) withFrameNanos { frame ->
                // Slow liquid looks the same at 30 frames a second, which saves battery. Under a finger, or when
                // something happens to it, every frame counts.
                val gap = if (touch.active || alarm.isRunning || now == SessionState.COMPLETED) 0L else 28_000_000L
                val elapsed = frame - last
                if (elapsed > gap) {
                    last = frame
                    // A long gap means the app was hidden. Don't jump ahead.
                    val seconds = (elapsed / 1e9f).coerceAtMost(0.1f)
                    touch.advance(seconds, screen * ORB_BALL_RADIUS)
                    level.floatValue += (target - level.floatValue) * (seconds * 4f).coerceAtMost(1f)
                    time.floatValue += seconds * if (now == SessionState.PAUSED) 0.15f else 1f
                }
            }
        }
        // Cracks are finer than liquid.
        val sharpness = if (health < 3) 0.78f else SHARPNESS
        val side = maxWidth * (ORB_BALL_RADIUS * 2 / ORB_RADIUS_FRACTION) * sharpness
        OrbSurface(look, time, { if (moving) level.floatValue else target }, { energy }, { alarm.value },
            Modifier.align(Alignment.TopCenter).offset(y = maxWidth * ORB_CENTRE_Y - side / 2).requiredSize(side).graphicsLayer {
                // Kept as a picture, so a rolling digit doesn't paint the orb again.
                compositingStrategy = CompositingStrategy.Offscreen
                val ball = screen * ORB_BALL_RADIUS
                val pushed = touch.step >= 0
                translationX = if (pushed) touch.motion.x * ball else 0f
                translationY = if (pushed) touch.motion.y * ball else 0f
                val shown = scale() * (0.86f + 0.14f * arrival.value) * if (frozen) SWELL else 1f
                scaleX = shown / sharpness
                scaleY = scaleX
                alpha = if (shown > 0f && brokenFor.floatValue < 0f && !touch.themes) arrival.value else 0f
            }.then(if (!frozen) Modifier else Modifier.drawWithContent {
                lastPicture.record { this@drawWithContent.drawContent() }
                drawLayer(lastPicture)
            }), { crack.value }, { touch.cracks }) { if (touch.step >= 0) touch.motion else null }
        burst?.let { BrokenOrb(it, look, { brokenFor.floatValue }, Modifier.fillMaxSize().graphicsLayer()) }
    }
    if (health <= 0) FailedWords(minutes, remainingMs, touch.pieces?.dust.orEmpty(), burst?.centre ?: Offset.Zero,
        touch.screen * ORB_BALL_RADIUS) { brokenFor.floatValue }
}

/** Seconds after the burst. The last pieces are gone by now, and for a moment there is only dust. */
private const val WORDS_AT = GlassBreak.LENGTH
private const val SECOND_LINE_AT = WORDS_AT + 0.75f
/** When everything has come to rest. */
internal const val FAILED_LENGTH = SECOND_LINE_AT + WritingDust.LENGTH + 0.1f

/** What is left after the orb broke, written by its dust. The time that did go well is still worth seeing. */
@Composable
internal fun BoxScope.FailedWords(minutes: Int, remainingMs: Long, dust: List<Grain> = emptyList(), from: Offset = Offset.Zero,
    unit: Float = 1f, seconds: () -> Float = { FAILED_LENGTH }) {
    val look = LocalLook.current
    val colours = MaterialTheme.colors
    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
        DustWords("Focus lost", MaterialTheme.typography.title2.copy(color = colours.onBackground), look, dust, from, unit, seconds, WORDS_AT)
        DustWords("${minutesDone(minutes, remainingMs)} of $minutes min",
            MaterialTheme.typography.body2.copy(color = colours.onSurfaceVariant), look, emptyList(), from, unit, seconds, SECOND_LINE_AT)
    }
}

/** The words under the orb: the chosen time before a session, the time left during one. A tap on the chosen time changes it. */
@Composable
internal fun BoxScope.OrbWords(state: SessionState, minutes: Int, remainingMs: Long, health: Int, onMinutes: () -> Unit) {
    val ready = state == SessionState.IDLE
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val top = maxWidth * WORDS_Y
        @Composable
        fun Words(shown: Boolean, content: @Composable () -> Unit) = AnimatedVisibility(shown,
            Modifier.align(Alignment.TopCenter).padding(top = top), fadeIn(tween(500, 250)), fadeOut(tween(250))) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
        }
        Words(ready) {
            Text("$minutes min", Modifier.clip(CircleShape).clickable(ready, "Change the time", onClick = onMinutes).padding(horizontal = 16.dp),
                style = MaterialTheme.typography.title2)
        }
        Words(state == SessionState.RUNNING || state == SessionState.PAUSED) {
            RollingCounter(clock(remainingMs), spoken(remainingMs),
                MaterialTheme.typography.display3.copy(fontSize = 34.sp, lineHeight = 36.sp, fontWeight = FontWeight.Medium),
                MaterialTheme.colors.onBackground)
            val hits = 3 - health
            val note = when {
                state == SessionState.PAUSED -> "Paused"
                hits == 1 -> "1 distraction"
                hits > 1 -> "$hits distractions"
                else -> null
            }
            if (note != null) Text(note, style = MaterialTheme.typography.caption1,
                color = if (state == SessionState.PAUSED) MaterialTheme.colors.onSurfaceVariant else MaterialTheme.colors.error)
        }
    }
}

/**
 * What stays on when the wrist is down. Thin lines and few lit pixels, because this can be on for an hour
 * and the screen only refreshes about once a minute. That's why it shows minutes, not seconds.
 */
@Composable
internal fun BoxScope.AmbientFace(state: SessionState, progress: Float, minutes: Int, remainingMs: Long) {
    val running = state == SessionState.RUNNING || state == SessionState.PAUSED
    Canvas(Modifier.fillMaxSize()) {
        val r = size.width * ORB_BALL_RADIUS
        val c = Offset(size.width / 2, size.width * ORB_CENTRE_Y)
        drawCircle(Color.White.copy(alpha = 0.28f), r, c, style = Stroke(1.5.dp.toPx()))
        if (running) drawArc(Color.White.copy(alpha = 0.85f), -90f, 360f * progress, false, c - Offset(r, r), Size(r * 2, r * 2),
            style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = maxWidth * WORDS_Y), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (running) minutesLeft(remainingMs) else "$minutes min", style = MaterialTheme.typography.title2,
                color = Color.White.copy(alpha = 0.8f))
            if (state == SessionState.PAUSED) Text("Paused", style = MaterialTheme.typography.caption1, color = Color.White.copy(alpha = 0.6f))
        }
    }
}

/** Rounded up, so a session that just began says 20 minutes and never 0 before it is over. */
internal fun minutesLeft(ms: Long) = "${(ms + 59_999) / 60_000} min"

/** Rounded down: only whole minutes count as done. */
internal fun minutesDone(minutes: Int, remainingMs: Long) = minutes - ((remainingMs + 59_999) / 60_000).toInt()

internal fun clock(ms: Long): String {
    val seconds = (ms + 999) / 1000
    return "%02d:%02d".format(java.util.Locale.ROOT, seconds / 60, seconds % 60)
}

private fun spoken(ms: Long): String {
    val seconds = (ms + 999) / 1000
    return "${seconds / 60} minutes ${seconds % 60} seconds left"
}

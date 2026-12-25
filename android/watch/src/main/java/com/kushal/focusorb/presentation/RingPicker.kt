package com.kushal.focusorb.presentation

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.kushal.focusorb.insights.starTier
import com.kushal.focusorb.ui.orb.RollingCounter
import com.kushal.focusorb.ui.orb.StarPainter
import com.kushal.focusorb.ui.orb.animationsOff
import com.kushal.focusorb.ui.theme.LocalLook
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/** Minutes on a ring: once around is an hour, like a clock. The star doesn't grow after that, so neither does the time. */
internal object Ring {
    const val LEAST = 5
    const val MOST = 60
    const val STEP = 5
    /** The usual times, where the star gets larger or a session is most often chosen. They have a mark, and a stronger tick. */
    val USUAL = listOf(20, 30, 40, 60)

    fun snap(minutes: Float): Int = ((minutes / STEP).roundToInt() * STEP).coerceIn(LEAST, MOST)

    /** The minutes at this point, measured from the ring's middle: 0 at the top, then clockwise. */
    fun minutesAt(x: Float, y: Float): Float {
        val turn = atan2(x, -y) / (2 * PI.toFloat())
        return (if (turn < 0) turn + 1 else turn) * MOST
    }

    /** Where a finger lands. The top is both the end and the beginning, so there the nearer of the two counts. */
    fun landing(minutes: Float, now: Int): Float = when {
        minutes < LEAST / 2f && now > MOST / 2 -> minutes + MOST
        minutes > MOST - STEP / 2f && now <= MOST / 2 -> minutes - MOST
        else -> minutes
    }

    /** How far a finger went between two places, by the short way. So passing the top never jumps from an hour to nothing. */
    fun step(from: Float, to: Float): Float {
        val way = to - from
        return if (way > MOST / 2) way - MOST else if (way < -MOST / 2) way + MOST else way
    }
}

private const val RADIUS = 0.458f
private const val THICK = 0.030f
/** Touches this close to the edge are for the ring. */
private const val GRIP = 0.33f
private const val STAR_Y = 0.295f
/** Half the star's picture as a share of the screen, for each length of session. */
private val STAR_HALF = floatArrayOf(0.15f, 0.20f, 0.26f, 0.33f)

/**
 * Choose how long to focus by turning the ring at the edge of the screen. The star in the middle is as large as the
 * one the session will earn.
 *
 * @param active It is in front, so its star may move.
 */
@Composable
internal fun RingPicker(minutes: Int, active: Boolean, onChange: (Int) -> Unit, onDone: () -> Unit) {
    val look = LocalLook.current
    val still = animationsOff()
    val context = LocalContext.current
    val wrist = remember { Wrist(context) }
    val chosen by rememberUpdatedState(minutes)
    val change by rememberUpdatedState(onChange)
    // The finger's own place while it is down, between the steps. The ring follows it closely, and then settles on a step.
    var finger by remember { mutableStateOf<Float?>(null) }
    val shown = remember { mutableFloatStateOf(minutes.toFloat()) }
    val time = remember { mutableFloatStateOf(20f) }

    fun choose(raw: Float) {
        val now = Ring.snap(raw)
        if (now == chosen) return
        wrist.play(Feel.step(now))
        change(now)
    }

    LaunchedEffect(active, still) {
        shown.floatValue = chosen.toFloat()
        if (!active) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val target = (finger ?: chosen.toFloat()).coerceIn(Ring.LEAST.toFloat(), Ring.MOST.toFloat())
            val moving = finger != null || abs(shown.floatValue - target) > 0.05f
            if (now - last >= if (moving) 0L else 28_000_000L) {
                val seconds = ((now - last) / 1e9f).coerceAtMost(0.05f)
                last = now
                if (moving) shown.floatValue += (target - shown.floatValue) * if (still) 1f else 1f - exp(-seconds / 0.045f)
                if (!still) time.floatValue += seconds
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val w = size.width.toFloat()
            fun Offset.fromMiddle() = Offset(x / w - 0.5f, y / w - 0.5f)
            val start = down.position.fromMiddle()
            if (start.getDistance() < GRIP) return@awaitEachGesture
            var at = Ring.minutesAt(start.x, start.y)
            var raw = Ring.landing(at, chosen)
            var taken = false
            try {
                while (true) {
                    val touch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (touch.isConsumed && !taken) break
                    val way = touch.position - down.position
                    if (!taken && way.getDistance() > viewConfiguration.touchSlop) {
                        // Along the ring turns it. Straight in from the edge is a swipe back to the orb.
                        val inwards = abs(way.x * start.x + way.y * start.y) / start.getDistance()
                        val along = abs(way.x * start.y - way.y * start.x) / start.getDistance()
                        if (along < inwards) break
                        taken = true
                    }
                    if (!touch.pressed) {
                        touch.consume()
                        choose(raw)
                        break
                    }
                    if (!taken) continue
                    touch.consume()
                    val p = touch.position.fromMiddle()
                    // In the very middle the direction means nothing.
                    if (p.getDistance() > 0.08f) {
                        val to = Ring.minutesAt(p.x, p.y)
                        raw += Ring.step(at, to)
                        at = to
                    }
                    finger = raw
                    choose(raw)
                }
            } finally {
                finger = null
            }
        }
    }.semantics {
        contentDescription = "Focus time, $minutes minutes"
        progressBarRangeInfo = ProgressBarRangeInfo(minutes.toFloat(), Ring.LEAST.toFloat()..Ring.MOST.toFloat(), (Ring.MOST - Ring.LEAST) / Ring.STEP - 1)
        setProgress { choose(it); true }
    }) {
        val width = constraints.maxWidth.toFloat()
        val tier = starTier(minutes).ordinal
        val half by animateFloatAsState(STAR_HALF[tier], if (still) androidx.compose.animation.core.snap() else spring(0.52f, 260f), label = "star")
        val side = maxWidth * (STAR_HALF.last() * 2.06f)
        Spacer(Modifier.align(Alignment.TopCenter).offset(y = maxWidth * STAR_Y - side / 2).size(side)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawBehind {
                val t = time.floatValue
                val r = (half * width).coerceAtMost(size.width / 2)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) drawIntoCanvas {
                    StarPainter.draw(it.nativeCanvas, look, size.width / 2, size.height / 2, r, SEED, tier, false, t, 1f, 0f, 0f)
                } else plainStar(center, r, look.stars[0], look.heart)
            })

        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val r = width * RADIUS
            val thick = width * THICK
            val turn = 360f * shown.floatValue / Ring.MOST
            fun at(minutes: Float): Offset {
                val a = 2 * PI.toFloat() * minutes / Ring.MOST
                return Offset(width / 2 + r * sin(a), width / 2 - r * cos(a))
            }
            val corner = Offset(width / 2 - r, width / 2 - r)
            val box = Size(2 * r, 2 * r)
            drawCircle(Color.White.copy(alpha = 0.10f), r, style = Stroke(thick))
            // It gets brighter towards the finger, as if the light were pulled along.
            val dim = lerp(Color.Black, look.accent, 0.22f)
            val end = (turn / 360f).coerceIn(0.02f, 0.999f)
            rotate(-90f) {
                drawArc(Brush.sweepGradient(0f to dim, end to look.accent, 1f to if (end > 0.95f) look.accent else dim), 0f, turn, false, corner, box,
                    style = Stroke(thick, cap = StrokeCap.Round))
            }
            for (usual in Ring.USUAL) drawCircle(if (shown.floatValue > usual) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.60f),
                thick * 0.20f, at(usual.toFloat()))
            val knob = at(shown.floatValue)
            val held = if (finger != null) 1f else 0f
            drawCircle(Color.Black, thick * (1.25f + 0.2f * held), knob)
            drawCircle(lerp(look.accent, Color.White, 0.75f), thick * (0.92f + 0.2f * held), knob)
        }

        Column(Modifier.align(Alignment.TopCenter).offset(y = maxWidth * 0.45f), horizontalAlignment = Alignment.CenterHorizontally) {
            RollingCounter("$minutes", "$minutes minutes", MaterialTheme.typography.display2.copy(fontSize = 38.sp, lineHeight = 40.sp,
                fontWeight = FontWeight.Medium), MaterialTheme.colors.onBackground)
            Text("minutes", Modifier.offset(y = (-9).dp), style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant)
        }
        Pill("Done", onDone, Modifier.align(Alignment.TopCenter).offset(y = maxWidth * 0.745f))
    }
}

/** An example star. The session's own star gets its shape from the session. */
private const val SEED = 0.37f

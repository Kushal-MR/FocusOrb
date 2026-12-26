package com.kushal.focusorb.presentation

import android.os.Build
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.kushal.focusorb.insights.FocusStar
import com.kushal.focusorb.ui.orb.GalaxyField
import com.kushal.focusorb.ui.orb.Place
import com.kushal.focusorb.ui.orb.Push
import com.kushal.focusorb.ui.orb.SkyShape
import com.kushal.focusorb.ui.orb.Sparks
import com.kushal.focusorb.ui.orb.Speck
import com.kushal.focusorb.ui.orb.StarPainter
import com.kushal.focusorb.ui.orb.animationsOff
import com.kushal.focusorb.ui.orb.placeStars
import com.kushal.focusorb.ui.orb.smooth
import com.kushal.focusorb.ui.orb.starSeed
import com.kushal.focusorb.ui.orb.stardust
import com.kushal.focusorb.ui.theme.LocalLook
import com.kushal.focusorb.ui.theme.Look
import com.kushal.focusorb.ui.time.clockPattern
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Half a star's picture as a share of the screen, for each length of session. In the same proportions as on the phone. */
private val HALF = floatArrayOf(0.092f, 0.128f, 0.178f, 0.255f)
/** Seconds the newborn star takes to fly to its place. */
private const val HOMECOMING = 1.8f
/** Seconds from one month to the next. */
private const val JOURNEY = 0.9f
/** Star pixels painted anew in one frame. The other stars keep their last picture and only move, until it's their turn. */
private const val PIXELS_PER_FRAME = 30_000
private const val DUST_GROUPS = 5
private const val MOST_DUST = 1200
/** The words' place. Stars keep out of it. */
private const val SKY_WORDS_Y = 0.74f

/** One star on the screen. Lengths are in pixels, but [home] is its place in the flat sky, see [Globe]. */
private class SkyStar(val star: FocusStar, val earned: EarnedStar, val home: Offset, val half: Float, private val order: Float,
    private val bornAt: Offset?, private val bornHalf: Float) {
    private val random = Random(star.sessionId.hashCode())
    private val phase = random.nextFloat() * 6f
    /** Where its own time begins, so no two stars move alike. A newborn one goes on where the end of its session left it. */
    private val clock = if (bornAt != null) 7f + Birth.LENGTH else random.nextFloat() * 60f
    val seed = starSeed(star.sessionId)
    /** It has reached its place. Then its picture can be smaller. */
    var arrived by mutableStateOf(bornAt == null)
        private set
    /** Goes up when its picture should be painted again. */
    var painted by mutableIntStateOf(0)

    var at = Offset.Zero; private set
    /** Less near the globe's edge and behind the words. */
    var seen = 1f; private set
    var light = if (bornAt != null) 1f else 0f; private set
    /** Its size compared to [half]. */
    var size = 1f; private set
    var sloshX = 0f; private set
    var sloshY = 0f; private set
    private var dx = 0f
    private var dy = 0f
    private var vx = 0f
    private var vy = 0f
    private var chosen = 0f
    val restless get() = !arrived || abs(vx) + abs(vy) > 2f

    fun ownTime(time: Float) = clock + time

    /** @param age Seconds since this sky appeared. */
    fun advance(seconds: Float, time: Float, age: Float, width: Float, push: Push, globe: Turning, words: Float, selected: SkyStar?, still: Boolean) {
        fun ease(over: Float) = if (still) 1f else 1f - exp(-seconds / over)
        val target = if (!still && age < 0.15f + 0.6f * order) 0f else if (selected == null || selected === this) 1f else 0.22f
        if (bornAt == null || arrived) light += (target - light) * ease(0.22f)
        chosen += ((if (selected === this) 1f else 0f) - chosen) * ease(0.18f)
        val far = hypot(home.x - globe.x, home.y - globe.y)
        val place = Globe.bend(home.x - globe.x, home.y - globe.y)
        size = Globe.size(far) * (1f + 0.30f * chosen) * (1f + 0.02f * sin(time * 0.7f + phase * 4))
        val sway = 0.008f * width * if (still) 0f else 1f
        var x = (0.5f + place.x) * width + sway * (0.7f * sin(time * 0.42f + phase) + 0.3f * sin(time * 0.95f + phase * 5))
        var y = (Globe.CENTRE_Y + place.y) * width + sway * (0.7f * sin(time * 0.33f + phase * 2) + 0.3f * sin(time * 0.8f + phase * 7))
        // It gives way to a finger, on a loose spring, and swings a little past its place when the finger lets go.
        val fx = x - (push.x + 0.5f) * width; val fy = y - (push.y + 0.5f) * width
        val d = hypot(fx, fy) / width
        val away = 0.05f * push.strength * exp(-d * d * 16f) / (d + 0.05f)
        val step = seconds.coerceAtMost(0.04f)
        vx += ((fx * away - dx) * 60f - vx * 6f) * step
        vy += ((fy * away - dy) * 60f - vy * 6f) * step
        dx += vx * step
        dy += vy * step
        x += dx
        y += dy
        sloshX = (vx / width * 1.6f).coerceIn(-0.5f, 0.5f)
        sloshY = (vy / width * 1.6f).coerceIn(-0.5f, 0.5f)
        if (bornAt != null && !arrived) {
            val p = if (still) 1f else (age / HOMECOMING).coerceIn(0f, 1f)
            val way = FastOutSlowInEasing.transform(p)
            // In a gentle bow, and smaller as it goes further away.
            val bow = sin(way * PI.toFloat()) * 0.22f
            x = bornAt.x + (x - bornAt.x) * way - (y - bornAt.y) * bow
            y = bornAt.y + (y - bornAt.y) * way + (x - bornAt.x) * bow * 0.4f
            size = androidx.compose.ui.util.lerp(bornHalf / half, size, way)
            if (p >= 1f) arrived = true
        }
        at = Offset(x, y)
        seen = if (arrived) Globe.seen(far) * behindWords(x / width, y / width, words) else 1f
    }
}

/** The sky is dimmer behind the words, so they stay easy to read. */
private fun behindWords(x: Float, y: Float, words: Float) = 1f - 0.85f * words * smooth(0.69f, 0.76f, y) * (1f - smooth(0.30f, 0.42f, abs(x - 0.5f)))

/** Everything that moves in the sky. The composables only read it while drawing. */
private class SkyState {
    var frame by mutableLongStateOf(0L)
    var stars by mutableStateOf(emptyList<SkyStar>())
    /** The month that is being left behind. */
    var old by mutableStateOf(emptyList<SkyStar>())
    var selected by mutableStateOf<SkyStar?>(null)
    val field = GalaxyField()
    val push = Push()
    var finger: Offset? = null
    var globe = Turning(0f)
    /** 0 while the sky is being moved: then there is nothing in the way. */
    var words = 1f
    var dragging by mutableStateOf(false)
    private var calm = 1f
    var time = 0f
    var age = 0f
    var fieldLight = 0f
    /** 0 when a journey begins, 1 when it has ended. */
    var journey = 1f
    /** 1 towards older months, -1 towards newer ones. */
    var towards = 1
    private var next = 0

    val lively get() = finger != null || push.strength > 0.02f || journey < 1f || age < HOMECOMING + 0.3f || globe.moving || words < 0.99f || selected != null || stars.any { it.restless }

    fun advance(seconds: Float, width: Float, still: Boolean) {
        fun ease(over: Float) = if (still) 1f else 1f - exp(-seconds / over)
        journey = if (still) 1f else (journey + seconds / JOURNEY).coerceAtMost(1f)
        if (journey >= 1f && old.isNotEmpty()) old = emptyList()
        if (!still) {
            time += seconds
            // On the way to another month the small stars rush past.
            field.advance(seconds * (1f + 16f * sin(journey * PI.toFloat()).coerceAtLeast(0f) * if (journey < 1f) 1f else 0f))
        }
        age += seconds
        fieldLight += ((if (selected != null) 0.45f else 0.9f) - fieldLight) * ease(0.45f)
        finger?.let {
            val x = it.x / width - 0.5f; val y = it.y / width - 0.5f
            // A new touch starts under the finger. It doesn't slide over from the last one.
            val follow = if (push.strength < 0.03f) 1f else ease(0.12f)
            push.x += (x - push.x) * follow
            push.y += (y - push.y) * follow
        }
        push.strength += ((if (finger != null && !still) 1f else 0f) - push.strength) * ease(0.2f)
        globe.advance(seconds, finger != null, still)
        calm = if (selected == null && (dragging || globe.moving)) 0f else calm + seconds
        words = if (still) {
            if (dragging) 0f else 1f
        } else words + ((if (calm > 0.35f || selected != null) 1f else 0f) - words) * ease(0.16f)
        for (star in stars) star.advance(seconds, time, age, width, push, globe, words, selected, still)
        paintSome()
    }

    /** Painting every star in every frame is too much for a watch. The light in them moves slowly enough to take turns. */
    private fun paintSome() {
        if (stars.isEmpty()) return
        var pixels = 0
        for (turn in stars.indices) {
            val star = stars[next % stars.size]
            if (star.seen < 0.02f) {
                next = (next + 1) % stars.size
                continue
            }
            if (pixels > 0 && pixels + 4 * star.half * star.half > PIXELS_PER_FRAME) break
            star.painted++
            pixels += (4 * star.half * star.half).toInt()
            next = (next + 1) % stars.size
        }
        stars.firstOrNull { !it.arrived }?.let { it.painted++ }
        selected?.let { it.painted++ }
    }

    /** How much larger and brighter the present or the old month is on the way. Older months lie further away. */
    fun zoom(isOld: Boolean): Float {
        val p = FastOutSlowInEasing.transform(journey)
        return if (isOld == (towards > 0)) (if (isOld) 1f + 1.3f * p else 2.3f - 1.3f * p) else (if (isOld) 1f - 0.6f * p else 0.4f + 0.6f * p)
    }

    fun seen(isOld: Boolean) = if (isOld) 1f - smooth(0f, 0.6f, journey) else smooth(0.3f, 1f, journey)
}

/**
 * The stars you have collected: one sky for each month, on a globe that a finger turns while it pushes the stars apart.
 * A tap on a star brings it to the front and tells when it was earned. A quick flick up or down goes to another month,
 * and the cross at the top or a swipe from the left edge leaves.
 *
 * @param newborn The last star has just been born. It flies from the place where that happened to its own.
 */
@Composable
internal fun WatchSky(stars: List<EarnedStar>, newborn: Boolean, onClose: () -> Unit) {
    val look = LocalLook.current
    val still = animationsOff()
    val context = LocalContext.current
    val wrist = remember { Wrist(context) }
    val zone = remember { ZoneId.systemDefault() }
    val skies = remember(stars) { skies(stars, Instant.now(), zone) }
    var index by remember(skies.size) { mutableIntStateOf(skies.lastIndex) }
    val sky = skies.getOrNull(index)
    val state = remember { SkyState() }
    val focus = remember { FocusRequester() }
    val close by rememberUpdatedState(onClose)
    BackHandler { close() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).semantics {
        contentDescription = sky?.let { "${it.title}, ${starCount(it.stars.size)}, ${hoursAndMinutes(it.minutes)}" } ?: "Your sky is clear"
    }) {
        val width = constraints.maxWidth.toFloat()
        // Right away and not in the background, or the newborn star would be missing for a moment.
        remember(skies, index, width) {
            val born = newborn && index == skies.lastIndex && state.stars.isEmpty()
            val placed = sky?.let { skyStars(it, width, born) }.orEmpty()
            state.globe = Turning(Globe.reach(placed.size))
            // A new star's place may be round the side. Turned like this, it can be seen all the way.
            if (born) placed.lastOrNull()?.home?.let { home ->
                val turn = (1f - 0.3f / home.getDistance().coerceAtLeast(0.001f)).coerceAtLeast(0f)
                state.globe.face(home.x * turn, home.y * turn)
            }
            state.stars = placed
            state.age = 0f
            state.selected = null
            placed
        }

        /** @return false when there is no month there. */
        fun travel(by: Int): Boolean {
            val to = index + by
            if (to !in skies.indices) return false
            if (state.journey < 0.7f) return true
            wrist.play(Feel.HOLD)
            state.old = state.stars
            state.towards = -by
            state.journey = 0f
            index = to
            return true
        }

        LaunchedEffect(still, width) {
            var last = withFrameNanos { it }
            while (true) {
                withFrameNanos { now ->
                    // Slow drift looks the same at 30 frames a second, which saves battery.
                    if (now - last >= if (state.lively) 0L else 28_000_000L) {
                        state.advance(((now - last) / 1e9f).coerceIn(0.001f, 0.05f), width, still)
                        last = now
                        state.frame = now
                    }
                }
                if (still) delay(100)
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }

        val goTo by rememberUpdatedState(::travel)
        Box(Modifier.fillMaxSize().skyTouches(state, onTap = { at ->
            val near = state.stars.minByOrNull { (it.at - at).getDistance() }
                ?.takeIf { it.seen > 0.3f && (it.at - at).getDistance() < maxOf(24.dp.toPx(), it.half * 0.5f) }
            if (near != null || state.selected != null) wrist.play(Feel.TICK)
            state.selected = near.takeIf { it !== state.selected }?.also { state.globe.turnTo(it.home.x, it.home.y) }
        }, onTravel = { goTo(it) }, onClose = { close() }).onRotaryScrollEvent {
            if (abs(it.verticalScrollPixels) > 8f) travel(if (it.verticalScrollPixels > 0) -1 else 1)
            true
        }.focusRequester(focus).focusable()) {
            key(sky?.title, index) { if (sky != null) Stardust(sky, look, state, width) }
            SmallStars(look, state, width)
            for (star in state.old) key(star) { OneStar(star, look, state, true, width) }
            for (star in state.stars) key(star) { OneStar(star, look, state, false, width) }
            SkyWords(sky, state, zone, width, still)
            if (skies.size > 1) MonthDots(skies.size, index, state)
        }
        CloseButton({ close() }, Modifier.align(Alignment.TopCenter).graphicsLayer {
            state.frame
            alpha = if (still) 1f else smooth(0.3f, 0.9f, state.time)
        })
    }
}

private fun skyStars(sky: Sky, width: Float, newborn: Boolean): List<SkyStar> {
    val places: List<Place> = placeStars(sky.stars.map { it.second }, SkyShape.WATCH) { x, y -> hypot(x - 0.5f, y - 0.5f) < 0.47f }
    val reach = Globe.reach(sky.stars.size)
    // The sky grows with the number of stars, and they get a little smaller too, so most of a month is in view.
    val crowd = sqrt(18f / sky.stars.size.coerceAtLeast(1)).coerceIn(0.55f, 1f)
    return sky.stars.mapIndexed { i, (earned, star) ->
        val born = newborn && i == sky.stars.lastIndex
        SkyStar(star, earned, Offset(places[i].x - 0.5f, places[i].y - 0.5f) * (reach / 0.47f), HALF[star.tier.ordinal] * width * crowd,
            i / sky.stars.size.toFloat(), if (born) Offset(width / 2, width * ORB_CENTRE_Y) else null, STAR_SIZE[star.tier.ordinal] * width)
    }
}

/** A star in a layer of its own. Moving it is then free, and it is only painted again when [SkyStar.painted] says so. */
@Composable
private fun BoxScope.OneStar(star: SkyStar, look: Look, state: SkyState, isOld: Boolean, width: Float) {
    val side = if (star.arrived) star.half * 2 else STAR_PIXELS
    // While it is larger than its layer, it is painted smaller and stretched.
    fun sharpness() = if (star.arrived) 1f else (side / 2 / (star.half * star.size)).coerceAtMost(1f)
    val size = with(LocalDensity.current) { side.toDp() }
    Spacer(Modifier.align(Alignment.TopStart).offset { IntOffset((-side / 2).roundToInt(), (-side / 2).roundToInt()) }.requiredSize(size).graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        state.frame
        val zoom = state.zoom(isOld)
        translationX = width / 2 + (star.at.x - width / 2) * zoom
        translationY = width / 2 + (star.at.y - width / 2) * zoom
        scaleX = zoom * if (star.arrived) star.size else 1 / sharpness()
        scaleY = scaleX
        alpha = (star.light * star.seen * state.seen(isOld)).coerceIn(0f, 1f)
    }.drawBehind {
        star.painted
        val half = if (star.arrived) star.half else star.half * star.size * sharpness()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) drawIntoCanvas {
            StarPainter.draw(it.nativeCanvas, look, side / 2, side / 2, half, star.seed, star.star.tier.ordinal, star.star.flawless,
                star.ownTime(state.time), 1f, star.sloshX, star.sloshY)
        } else plainStar(Offset(side / 2, side / 2), half, look.stars[(star.seed * 997f).toInt() % look.stars.size], look.heart)
    })
}

/** Watches before Android 13 can't run the star's shader. */
internal fun DrawScope.plainStar(at: Offset, half: Float, colour: Color, heart: Color) {
    if (half < 1f) return
    drawCircle(Brush.radialGradient(0f to colour.copy(alpha = 0.55f), 0.3f to colour.copy(alpha = 0.12f), 1f to Color.Transparent,
        center = at, radius = half * 0.7f), half * 0.7f, at)
    for (turn in 0..1) rotate(17f + turn * 90f, at) {
        drawOval(Brush.radialGradient(0f to heart, 1f to Color.Transparent, center = at, radius = half * 0.75f),
            at - Offset(half * 0.75f, half * 0.014f), Size(half * 1.5f, half * 0.028f))
    }
    drawCircle(heart, half * 0.055f, at)
}

/** The background. The same sky as on the phone, of which the watch shows the middle. */
@Composable
private fun SmallStars(look: Look, state: SkyState, width: Float) {
    val sparks = remember { Sparks(900) }
    val colours = remember(look) { look.field.map { it.toArgb() } }
    val whole = width * 1.9f
    val finger = remember { Push() }
    val nothing = remember { Push() }
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        state.frame
        // The finger's place in the flat sky, because the stars are pushed before the globe bends them.
        val touch = Globe.unbend(state.push.x, state.push.y + 0.5f - Globe.CENTRE_Y)
        finger.x = touch.x * width / whole
        finger.y = touch.y * width / whole
        finger.strength = state.push.strength * 0.7f
        // The globe brings a little more than the screen's width into view.
        val shown = 1.5f * width / whole
        state.field.forEach(shown, 0f, finger, nothing, { _, _ -> state.fieldLight }, shown,
            -state.globe.x * width / whole, -state.globe.y * width / whole) { x, y, radius, tint ->
            val flatX = x * whole / width; val flatY = y * whole / width
            val far = hypot(flatX, flatY)
            val at = Globe.bend(flatX, flatY)
            val r = radius * whole * (0.3f + 0.7f * Globe.size(far))
            sparks.add((0.5f + at.x) * width, (Globe.CENTRE_Y + at.y) * width, (r * 0.13f).coerceAtMost(1.9f), colours[tint % colours.size],
                (r / 7f).coerceIn(0.12f, 1f) * Globe.seen(far) * behindWords(0.5f + at.x, Globe.CENTRE_Y + at.y, state.words))
        }
        drawIntoCanvas { sparks.draw(it.nativeCanvas) }
    }
}

/** The middle of the band of dust, from -1 to 1 across the month's sky. */
private fun bandY(t: Float) = 0.40f - 0.84f * t + 0.09f * sin(t * 6.28f)

/** The band thins out towards its ends. */
private fun bandLight(t: Float) = smooth(0f, 0.22f, t) * smooth(0f, 0.22f, 1f - t)

/** A band of dust across the sky, with one grain for every minute of focus. */
@Composable
private fun Stardust(sky: Sky, look: Look, state: SkyState, width: Float) {
    val specks: List<Speck> = remember(sky) { stardust(sky.stars.map { it.second }).take(MOST_DUST) }
    val sparks = remember { Sparks(MOST_DUST) }
    val colours = remember(look) { look.dust.map { it.toArgb() } }
    val clouds = remember(look) { look.haze.map(::cloud) }
    // It runs a little past the stars at both ends.
    val length = Globe.reach(sky.stars.size) * 1.3f
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        state.frame
        val light = (state.fieldLight / 0.9f).coerceAtMost(1f) * state.seen(false)
        if (light < 0.02f) return@Canvas
        val glow = light * 0.17f * sqrt(specks.size / 600f).coerceAtMost(1f)
        val count = (length / 0.105f).roundToInt()
        for (i in 0..count) {
            val t = i / count.toFloat()
            val x = (2 * t - 1) * length - state.globe.x; val y = bandY(t) * length - state.globe.y
            val far = hypot(x, y)
            val at = Globe.bend(x, y)
            val r = 0.27f * (0.45f + 0.55f * Globe.size(far)) * width
            val seen = Globe.seen(far * 0.8f) * bandLight(0.08f + 0.84f * t)
            if (seen > 0.01f) drawImage(clouds[i % clouds.size], dstOffset = IntOffset(((0.5f + at.x) * width - r).roundToInt(), ((Globe.CENTRE_Y + at.y) * width - r).roundToInt()),
                dstSize = IntSize((2 * r).roundToInt(), (2 * r).roundToInt()), alpha = glow * seen, blendMode = BlendMode.Plus)
        }
        specks.forEachIndexed { i, speck ->
            val t = (speck.along + state.time * 0.0016f) % 1f
            val flatX = (2 * t - 1) * length - state.globe.x
            val flatY = bandY(t) * length + speck.across * (0.09f + 0.03f * sin(t * 9f)) - state.globe.y
            val far = hypot(flatX, flatY)
            val seen = Globe.seen(far) * bandLight(t)
            if (seen < 0.02f) return@forEachIndexed
            val at = Globe.bend(flatX, flatY)
            val x = 0.5f + at.x; val y = Globe.CENTRE_Y + at.y
            val dx = x - state.push.x - 0.5f; val dy = y - state.push.y - 0.5f
            val d = hypot(dx, dy)
            val moved = 0.05f * state.push.strength * exp(-d * d * 30f) / (d + 0.05f)
            // The grains twinkle in a few groups.
            val group = i % DUST_GROUPS
            sparks.add((x + dx * moved) * width, (y + dy * moved) * width, (if (group == 0) 1.15f else 0.7f + 0.06f * group) * (0.5f + 0.5f * Globe.size(far)),
                colours[group % colours.size], light * seen * behindWords(x, y, state.words) * (0.62f + 0.3f * sin(state.time * 0.8f + group * 1.3f)))
        }
        drawIntoCanvas { sparks.draw(it.nativeCanvas) }
    }
}

/** A soft round patch of light, painted once and stretched. */
private fun cloud(colour: Color): ImageBitmap {
    val side = 64
    return android.graphics.Bitmap.createBitmap(IntArray(side * side) { i ->
        val r = hypot(i % side + 0.5f - side / 2f, i / side + 0.5f - side / 2f) / (side / 2f)
        colour.copy(alpha = 1f - smooth(0f, 1f, r)).toArgb()
    }, side, side, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

internal fun earnedTime(session: Long, zone: ZoneId, is24Hour: Boolean): String =
    DateTimeFormatter.ofPattern("d MMM, " + clockPattern(is24Hour), Locale.ENGLISH)
        .format(Instant.ofEpochMilli(session).atZone(zone))

private fun starCount(count: Int) = if (count == 1) "1 star" else "$count stars"

private data class SkyCaption(val title: String, val detail: String, val longTime: Boolean = false)

/** The month and what it holds, or the star that was tapped. */
@Composable
private fun BoxScope.SkyWords(sky: Sky?, state: SkyState, zone: ZoneId, width: Float, still: Boolean) {
    if (sky == null) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Your sky is clear", style = MaterialTheme.typography.title3)
            Text("Sessions you finish\nbecome stars here", style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        return
    }
    val star = state.selected
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val words = if (star == null) {
        val total = if (sky.minutes < 600) hoursAndMinutes(sky.minutes) else "${sky.minutes / 60} h"
        SkyCaption(sky.title, "${starCount(sky.stars.size)}, $total")
    } else {
        val session = star.earned.session
        SkyCaption("${star.earned.minutes} min", session?.let { earnedTime(it, zone, is24Hour) } ?: "An earlier session",
            longTime = session != null && !is24Hour)
    }
    // Old words leave before new ones come, so they never lie on top of each other.
    var shown by remember { mutableStateOf(words) }
    val light = remember { mutableFloatStateOf(0f) }
    if (!still) LaunchedEffect(words) {
        suspend fun fade(to: Float, seconds: Float) {
            val from = light.floatValue
            val start = withFrameNanos { it }
            while (light.floatValue != to) withFrameNanos { light.floatValue = from + (to - from) * ((it - start) / 1e9f / seconds).coerceAtMost(1f) }
        }
        if (shown != words) fade(0f, 0.12f) else delay(350)
        shown = words
        fade(1f, 0.35f)
    }
    val shownWords = if (still) words else shown
    val screen = with(LocalDensity.current) { width.toDp() }
    // A longer timestamp can wrap upwards, away from the narrow bottom of the round screen.
    val placement = if (shownWords.longTime) {
        Modifier.align(Alignment.BottomCenter).padding(bottom = screen * 0.10f).widthIn(max = screen * 0.60f)
    } else Modifier.align(Alignment.TopCenter).offset(y = screen * SKY_WORDS_Y)
    Column(placement.graphicsLayer {
        alpha = if (still) {
            if (state.dragging) 0f else 1f
        } else {
            state.frame
            light.floatValue * state.words
        }
    },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(shownWords.title, style = MaterialTheme.typography.title3, textAlign = TextAlign.Center)
        Text(shownWords.detail, style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant,
            textAlign = TextAlign.Center)
    }
}

/** One small dot for each month at the right edge, newest at the bottom, where you are now a little brighter. */
@Composable
private fun MonthDots(count: Int, index: Int, state: SkyState) {
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        state.frame
        val shown = minOf(count, 7)
        val first = (index - shown / 2).coerceIn(0, count - shown)
        for (i in 0 until shown) {
            // Along the curve of the screen.
            val angle = (i - (shown - 1) / 2f) * 0.085f
            val r = size.width / 2 - 7.dp.toPx()
            val here = first + i == index
            drawCircle(Color.White.copy(alpha = if (here) 0.85f else 0.30f), (if (here) 2.2f else 1.6f).dp.toPx(),
                Offset(size.width / 2 + r * kotlin.math.cos(angle), size.height / 2 + r * sin(angle)))
        }
    }
}

/** The sky follows the finger. Quick flicks up or down travel, and a swipe from the left edge leaves. */
private fun Modifier.skyTouches(state: SkyState, onTap: androidx.compose.ui.input.pointer.PointerInputScope.(Offset) -> Unit,
    onTravel: (Int) -> Boolean, onClose: () -> Unit): Modifier {
    return pointerInput(state) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown()
                state.finger = down.position
                val speed = VelocityTracker()
                speed.addPosition(down.uptimeMillis, down.position)
                var end = down
                var last = down.position
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    // Taken, or the system would close the app on the way to the right.
                    change.consume()
                    end = change
                    speed.addPosition(change.uptimeMillis, change.position)
                    if (!state.dragging && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        state.dragging = true
                        state.selected = null
                        // Without this the sky would jump by the distance it took to tell a drag from a tap.
                        last = change.position
                    }
                    if (state.dragging) {
                        val by = (change.position - last) / size.width.toFloat()
                        state.globe.drag(by.x, by.y)
                        last = change.position
                    }
                    if (!change.pressed) break
                    state.finger = change.position
                }
                val dragged = state.dragging
                state.finger = null
                state.dragging = false
                val way = (end.position - down.position) / size.width.toFloat()
                val time = end.uptimeMillis - down.uptimeMillis
                when (val move = skyMove(down.position.x / size.width, way.x, way.y, time, dragged)) {
                    SkyMove.TAP -> this@pointerInput.onTap(end.position)
                    SkyMove.LEAVE -> onClose()
                    SkyMove.OLDER, SkyMove.NEWER -> if (!onTravel(if (move == SkyMove.OLDER) -1 else 1)) glide(state, speed, size.width)
                    SkyMove.TURN -> glide(state, speed, size.width)
                    SkyMove.NOTHING -> Unit
                }
            }
        } finally {
            state.finger = null
            state.dragging = false
        }
    }
}

private fun glide(state: SkyState, speed: VelocityTracker, width: Int) {
    val v = speed.calculateVelocity()
    state.globe.fling(v.x / width, v.y / width)
}

internal enum class SkyMove { TAP, LEAVE, OLDER, NEWER, TURN, NOTHING }

/** What a touch meant that began at [from] and moved by [x] and [y], in screen widths, in [time] milliseconds. */
internal fun skyMove(from: Float, x: Float, y: Float, time: Long, dragged: Boolean): SkyMove = when {
    !dragged -> if (time < 500) SkyMove.TAP else SkyMove.NOTHING
    from < 0.12f && x > 0.25f && abs(y) < x * 0.7f -> SkyMove.LEAVE
    // Only a real flick, straight up or down. Everything else turns the sky.
    time > 260 || abs(y) < 0.20f || abs(x) > abs(y) * 0.5f -> SkyMove.TURN
    // Older months lie above, as older messages do.
    y > 0 -> SkyMove.OLDER
    else -> SkyMove.NEWER
}

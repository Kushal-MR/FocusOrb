package com.kushal.focusorb.ui.orb

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Build
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kushal.focusorb.insights.FocusStar
import com.kushal.focusorb.insights.StarTier
import com.kushal.focusorb.ui.theme.LocalLook
import com.kushal.focusorb.ui.theme.Look
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Cells per screen height for each length of session: fewer means a bigger star. */
private val ZOOM = floatArrayOf(10.5f, 8.2f, 6.4f, 4.7f)
private val RAYS = floatArrayOf(0.10f, 0.16f, 0.24f, 0.36f)
private val LIGHT = floatArrayOf(0.62f, 0.75f, 0.88f, 1f)
/** How much of a session star's cell is drawn. Past this its light is too faint to see. */
private const val STAR_REACH = 0.7f
/** Half the side of a live star's square, in dp, for each length of session. Its outer part is only faint light. */
private val SIZE = floatArrayOf(40f, 56f, 78f, 112f)

/** How big this length's star is next to the biggest one, so it has the same proportions wherever it is shown. */
internal val StarTier.scale get() = SIZE[ordinal] / SIZE.last()

/** The specks of dust twinkle in groups, so each group can be drawn in one go. */
private const val DUST_GROUPS = 7

private class SessionStar(val tier: StarTier, var place: Place, var todayPlace: Place?, val seed: Float, seed2: Int) {
    val phase = Random(seed2).nextFloat() * 6f
    val tilt = 17f + (Random(seed2 + 1).nextFloat() - 0.5f) * 28f
    /** Bigger stars seem nearer, so they float further. */
    val drift = 0.007f + 0.002f * tier.ordinal
    /** Seconds between glints. Every star has its own, so they never flash together. */
    val glintEvery = 14f + Random(seed2 + 2).nextFloat() * 10f
    var flawless = false
    // How far the finger has pushed it, and how fast it is going.
    var dx = 0f
    var dy = 0f
    var vx = 0f
    var vy = 0f
    var light = 0f
    /** 0 while its light is still in the orb, 1 once it is home. */
    var birth = 1f
    var at = Offset.Zero
}

/** The sky lives above the tabs, so moving between Today and Galaxy never restarts it. */
@Stable
class GalaxyState {
    /** The star that was tapped. The others dim until its session has come into view. */
    var selected by mutableStateOf<UUID?>(null)
    internal var orb by mutableStateOf<Offset?>(null)
    internal var orbRadius = 0f
    /** Where the orb is when Today isn't scrolled. */
    internal var orbHomeY: Float? = null
    internal var finger: Offset? = null
    /** The orb gives way to the finger too. It lives here because the sky and the orb share the same touches. */
    internal val orbMotion = OrbMotion()
    /** Goes up with every step of [orbMotion]. Reading it while drawing makes the orb follow. */
    internal var orbStep by mutableIntStateOf(0)
        private set
    private var lastFinger: Offset? = null
    internal val field = GalaxyField()
    private val stars = LinkedHashMap<UUID, SessionStar>()
    internal var starsVersion by mutableIntStateOf(0)
        private set
    private var loaded = false
    private var dust = emptyList<Speck>()
    /** The dust makes way for the list, which is easier to read and lighter to scroll. */
    private val dustShown get() = galaxy * (1f - smooth(0.15f, 0.5f, lift))
    private val dustPoints = Array(DUST_GROUPS) { FloatArray(0) }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }

    // Everything below eases towards its target, so nothing on screen jumps.
    private val push = Push()
    private val orbPush = Push()
    private var galaxy = 0f
    private var brightness = 0f
    /** How far Galaxy is scrolled down, in pixels. Session stars belong to the page, so they move up with it. */
    internal var scroll by mutableStateOf<() -> Float>({ 0f })
    private var scrolledTo = 0f
    private var followsPage = false
    internal val scrolling get() = scroll() != scrolledTo
    private var lift = 0f
    private var time = 0f

    /** The session nearest to [point], if one is within [reach] pixels. */
    fun starAt(point: Offset, reach: Float): UUID? =
        stars.entries.minByOrNull { (it.value.at - point).getDistance() }
            ?.takeIf { (it.value.at - point).getDistance() <= reach }?.key

    internal fun setStars(all: List<FocusStar>, places: List<Place>, today: Map<UUID, Place>, dust: List<Speck>, celebrate: Boolean) {
        val ids = all.mapTo(HashSet()) { it.sessionId }
        stars.keys.retainAll(ids)
        all.forEachIndexed { i, star ->
            val known = stars[star.sessionId]?.takeIf { it.tier == star.tier }
            if (known != null) {
                known.place = places[i]
                known.todayPlace = today[star.sessionId]
            } else {
                stars[star.sessionId] = SessionStar(star.tier, places[i], today[star.sessionId], starSeed(star.sessionId),
                    star.sessionId.hashCode())
                    .apply { if (loaded && celebrate && todayPlace != null) { birth = 0f; light = 1f } }
            }
        }
        for (star in all) stars[star.sessionId]?.flawless = star.flawless
        if (this.dust.size != dust.size) for (group in dustPoints.indices) {
            dustPoints[group] = FloatArray(2 * ((dust.size + DUST_GROUPS - 1 - group) / DUST_GROUPS))
        }
        this.dust = dust
        loaded = true
        starsVersion++
    }

    /** @return true when a new star has just reached its place. */
    internal fun advance(seconds: Float, size: IntSize, inGalaxy: Boolean, focusing: Boolean, still: Boolean): Boolean {
        fun ease(over: Float) = if (still) 1f else 1f - exp(-seconds / over)
        val h = size.height.toFloat()
        if (!still) {
            field.advance(seconds)
            time += seconds
            moveOrb(seconds, inGalaxy)
        }
        finger?.takeIf { !still }?.let {
            val x = (it.x - size.width / 2f) / h
            val y = it.y / h - 0.5f
            // A new touch starts under the finger. It doesn't slide over from the last one.
            val follow = if (push.strength < 0.03f) 1f else ease(0.325f)
            push.x += (x - push.x) * follow
            push.y += (y - push.y) * follow
        }
        push.strength += ((if (finger != null && !still) 1f else 0f) - push.strength) * ease(0.325f)
        galaxy += ((if (inGalaxy) 1f else 0f) - galaxy) * ease(0.3f)
        orb?.let {
            orbPush.x = (it.x + orbMotion.x * orbRadius - size.width / 2f) / h
            orbPush.y = (it.y + orbMotion.y * orbRadius) / h - 0.5f
        }
        orbPush.strength = if (orb == null) 0f else orbRadius / h * (1f - galaxy)
        val open = selected
        scrolledTo = scroll()
        followsPage = inGalaxy
        val nextLift = if (inGalaxy) scrolledTo / h else lift * (1f - ease(0.3f))
        val bright = when { open != null -> 0.45f; inGalaxy -> 0.6f; focusing -> 0.55f; else -> 0.9f } *
            // Dimmer behind the list, so it stays easy to read.
            (1f - 0.6f * smooth(0.15f, 0.7f, if (still) nextLift else lift))
        brightness += (bright - brightness) * ease(0.4f)
        lift = nextLift

        var arrived = false
        for ((id, star) in stars) {
            if (star.birth < 1f) {
                star.birth = if (still) 1f else (star.birth + seconds / 1.3f).coerceAtMost(1f)
                arrived = arrived || star.birth == 1f
            }
            val target = (if (star.todayPlace != null) 1f else galaxy) *
                (if (open != null && open != id) 0.2f else 1f) * (if (!inGalaxy && focusing) 0.7f else 1f)
            star.light += (target - star.light) * ease(0.15f)
            place(star, size, if (still) 0f else seconds)
        }
        placeDust(size)
        return arrived
    }

    private fun moveOrb(seconds: Float, ignoreFinger: Boolean) {
        val now = finger.takeIf { !ignoreFinger }
        val before = lastFinger
        lastFinger = now
        // The first moment of a touch has no speed yet, so a tap doesn't kick the orb.
        val drag = if (now != null && before != null && orbRadius > 0f) (now - before) / (orbRadius * seconds) else Offset.Zero
        val wasMoving = orbMotion.moving
        orbMotion.advance(seconds, now != null, drag.x, drag.y)
        if (wasMoving || orbMotion.moving) orbStep++
    }

    private fun bandY(t: Float) = 0.76f - 0.46f * t + 0.045f * sin(t * 6.28f)

    /** The band runs from the lower left to the upper right, and its specks stream slowly along it. */
    private fun placeDust(size: IntSize) {
        if (dustShown < 0.01f) return
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        dust.forEachIndexed { i, speck ->
            val t = (speck.along + time * 0.0016f) % 1f
            val wide = 0.055f + 0.02f * sin(t * 9f)
            val x = (-0.03f + 1.06f * t) * w
            val y = (bandY(t) + speck.across * wide - lift) * h
            val dx = x - (push.x * h + w / 2)
            val dy = y - (push.y + 0.5f) * h
            val d = hypot(dx, dy) / h
            val moved = 0.03f * push.strength * exp(-d * d * 60f) / (d + 0.03f)
            val points = dustPoints[i % DUST_GROUPS]
            val at = i / DUST_GROUPS * 2
            points[at] = x + dx * moved
            points[at + 1] = y + dy * moved
        }
    }

    private fun place(star: SessionStar, size: IntSize, seconds: Float) {
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val from = star.todayPlace ?: star.place
        // Calmer on Today, where the stars share the screen with words.
        val sway = star.drift * (0.5f + 0.5f * galaxy) * h
        var x = (from.x + (star.place.x - from.x) * galaxy) * w + sway * (0.7f * sin(time * 0.42f + star.phase) + 0.3f * sin(time * 0.95f + star.phase * 5))
        var y = (from.y + (star.place.y - from.y) * galaxy - lift) * h + sway * (0.7f * sin(time * 0.33f + star.phase * 2) + 0.3f * sin(time * 0.8f + star.phase * 7))
        // Sessions give way to the finger a little, like the rest, but never far enough to miss a tap.
        val dx = x - (push.x * h + w / 2)
        val dy = y - (push.y + 0.5f) * h
        val d = hypot(dx, dy) / h
        val moved = 0.032f * push.strength * exp(-d * d * 25f) / (d + 0.03f)
        // A loose spring, so a star swings a little past its place when the finger lets go.
        star.vx += ((dx * moved - star.dx) * 60f - star.vx * 6f) * seconds
        star.vy += ((dy * moved - star.dy) * 60f - star.vy * 6f) * seconds
        star.dx += star.vx * seconds
        star.dy += star.vy * seconds
        x += star.dx
        y += star.dy
        val source = orb
        if (star.birth < 1f && source != null) {
            val p = FastOutSlowInEasing.transform(star.birth)
            x = source.x + (x - source.x) * p
            y = source.y + (y - source.y) * p
        }
        star.at = Offset(x, y)
    }

    private val box = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }

    /** @param calmAt Where Today's large text is, in pixels from the top. */
    internal fun draw(scope: DrawScope, pictures: StarPictures, calmAt: Float, calmHeight: Float) = scope.drawIntoCanvas { c ->
        val canvas = c.nativeCanvas
        val look = pictures.look
        val w = scope.size.width
        val h = scope.size.height
        val today = 1f - galaxy
        val textY = calmAt / h - 0.5f
        val textH = calmHeight / h
        paint.alpha = 255
        field.forEach(w / h, orbPush.y * today, push, orbPush, brightness = { x, y ->
            // Dimmer behind Today's words, so they stay easy to read.
            val behind = exp(-(x / 0.2f) * (x / 0.2f) - ((y - textY) / textH) * ((y - textY) / textH)) * 0.8f
            val below = 0.55f * smooth(textY + textH * 0.6f, textY + textH * 1.4f, y)
            brightness * (1f - today * maxOf(behind, below))
        }) { x, y, radius, tint ->
            val r = radius * h
            val cx = w / 2 + x * h
            val cy = h / 2 + y * h
            box.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawBitmap(pictures.field(r, tint), null, box, paint)
        }
        // The page may have moved since the stars were placed for this frame. Without this they trail behind it.
        val late = if (followsPage) scroll() - scrolledTo else 0f
        val dp = scope.density
        // A month with very many stars has smaller ones, which also keeps the work for each frame in bounds.
        val crowd = sqrt(30f / stars.size.coerceAtLeast(1)).coerceIn(0.55f, 1f)
        val calm = if (selected != null) 0.4f else 1f
        if (dustShown > 0.01f) {
            // The band glows a little more with every hour.
            paint.alpha = (dustShown * calm * 0.13f * sqrt(dust.size / 1500f).coerceAtMost(1f) * 255).toInt()
            for (i in 0..5) {
                val t = 0.02f + i * 0.19f
                val r = (0.15f + 0.03f * sin(i * 2.4f)) * h
                val x = t * w
                val y = bandY(t) * h - scroll()
                box.set(x - r, y - r, x + r, y + r)
                canvas.drawBitmap(pictures.haze[i % pictures.haze.size], null, box, paint)
            }
            for ((group, points) in dustPoints.withIndex()) {
                ink.strokeWidth = (if (group == 0) 1.6f else 0.7f + 0.06f * group) * dp
                ink.color = look.dust[group % look.dust.size].toArgb()
                ink.alpha = (dustShown * calm * (0.4f + 0.2f * sin(time * 0.8f + group * 1.3f)) * 255).toInt()
                canvas.save()
                canvas.translate(0f, -late)
                canvas.drawPoints(points, ink)
                canvas.restore()
            }
        }
        // Today's stars belong to its page as well. Left behind, they would end up on top of the words.
        val moved = orb?.let { o -> orbHomeY?.let { (o.y - it) * today } } ?: 0f
        for (star in stars.values) {
            val glint = glint(time, star.glintEvery, star.phase)
            val light = star.light * (0.93f + 0.04f * sin(time * 0.9f + star.phase * 3) + 0.07f * glint)
            if (light < 0.01f) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Smaller on its way out of the orb, then it opens up.
                val half = SIZE[star.tier.ordinal] * dp * crowd * (0.3f + 0.7f * star.birth) *
                    (1f + 0.015f * sin(time * 0.7f + star.phase * 4))
                val y = star.at.y - late + (if (star.todayPlace != null) moved else 0f)
                if (y > -half && y < h + half) StarPainter.draw(canvas, look, star.at.x, y, half, star.seed, star.tier.ordinal, star.flawless,
                    time + star.phase * 9, star.light, (star.vx / h * 2.2f).coerceIn(-0.5f, 0.5f), (star.vy / h * 2.2f).coerceIn(-0.5f, 0.5f))
                continue
            }
            val picture = pictures.sessions[star.tier.ordinal]
            // Smaller on its way out of the orb, then it opens up.
            val r = picture.width / 2f * (0.35f + 0.65f * star.birth) *
                (1f + 0.04f * sin(time * 0.7f + star.phase * 4) + 0.22f * glint)
            paint.alpha = (light * 255).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(star.at.x, star.at.y - late)
            canvas.rotate(star.tilt + 9f * sin(time * 0.16f + star.phase * 2))
            box.set(-r, -r, r, r)
            canvas.drawBitmap(picture, null, box, paint)
            canvas.restore()
        }
    }
}

/** How bright a star is at a given distance: GLOW / distance, in cells. */
internal const val GLOW = 0.0135f

/** Brightness of a background star's picture at [d], where 1 is its edge. */
internal fun fieldGlow(d: Float) = (GLOW / FIELD_REACH / d.coerceAtLeast(0.001f)).coerceAtMost(1f) * (1f - smooth(0.2f, 1f, d))

/** Brightness of a session's star at x, y, where its cell reaches 1 in every direction. */
internal fun sessionGlow(x: Float, y: Float, rays: Float): Float {
    val d = hypot(x, y)
    if (d >= 1f) return 0f
    val glow = GLOW / d.coerceAtLeast(0.001f) * (1f - smooth(0.2f, 1f, d))
    val qx = (x - y) * 0.7071f
    val qy = (x + y) * 0.7071f
    // Four long rays, and four short ones between them.
    val long = smooth(0f, 1f, 1f - abs(x * y) * 900f) * exp(-d * 7f)
    val short = smooth(0f, 1f, 1f - abs(qx * qy) * 1500f) * 0.35f * exp(-d * 13f)
    return glow + (long + short) * rays * 2.2f + 1.6f * exp(-(d / 0.021f) * (d / 0.021f))
}

/** The glow of each kind of star, painted once. Every frame then only copies them. */
internal class StarPictures(screenHeight: Int, val look: Look) {
    // Newer phones paint session stars with the shader.
    val sessions = Array(if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) StarTier.entries.size else 0) { tier ->
        val radius = (STAR_REACH * screenHeight / ZOOM[tier]).toInt().coerceIn(8, 700)
        paint(radius * 2, light(radius * 2) { x, y -> sessionGlow(x * STAR_REACH, y * STAR_REACH, RAYS[tier]) * LIGHT[tier] },
            if (look.vivid) look.stars[tier].toArgb() else 0xEDFBFF)
    }

    /** A soft patch of light for the band of stardust. */
    val haze = light(256) { x, y -> smooth(0f, 1f, 1f - hypot(x, y)) }.let { light -> look.haze.map { paint(256, light, it.toArgb()) } }

    // One size for each halving. Shrinking a large picture a lot would lose its tiny bright middle.
    private val field = Array(SIZES) { step ->
        val side = 8 shl step
        val light = light(side) { x, y -> fieldGlow(hypot(x, y)) }
        Array(look.field.size) { paint(side, light, look.field[it].toArgb()) }
    }

    fun field(radius: Float, tint: Int): Bitmap {
        var step = 0
        while (step < SIZES - 1 && (8 shl step) < radius * 2) step++
        return field[step][tint]
    }

    /** Brightness 0..255 of the bottom right quarter. The other three mirror it, which saves most of the wait. */
    private inline fun light(side: Int, glow: (Float, Float) -> Float): FloatArray {
        val half = side / 2
        // Small pictures take several samples per pixel, so the bright middle keeps its true strength.
        val n = if (side <= 64) 5 else if (side <= 256) 2 else 1
        return FloatArray(half * half) { i ->
            var sum = 0f
            for (sy in 0 until n) for (sx in 0 until n) {
                sum += glow((i % half + (sx + 0.5f) / n) / half, (i / half + (sy + 0.5f) / n) / half).coerceAtMost(1f)
            }
            sum / (n * n) * 255
        }
    }

    private fun paint(side: Int, light: FloatArray, colour: Int): Bitmap {
        val half = side / 2
        val random = Random(side)
        val pixels = IntArray(side * side) { i ->
            val x = i % side
            val y = i / side
            val value = light[(if (y < half) half - 1 - y else y - half) * half + if (x < half) half - 1 - x else x - half]
            // Rounding up or down at random hides the rings a faint glow would otherwise show.
            val alpha = if (value < 0.02f) 0 else (value + random.nextFloat()).toInt().coerceAtMost(255)
            (alpha shl 24) or (colour and 0xFFFFFF)
        }
        return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888)
    }

    private companion object {
        const val SIZES = 7
    }
}

/** Lets the sky follow a finger anywhere on the screen, without taking the touch from buttons or scrolling. */
fun Modifier.touchesGalaxy(state: GalaxyState) = pointerInput(state) {
    awaitPointerEventScope {
        try {
            while (true) state.finger = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed }?.position
        } finally {
            state.finger = null
        }
    }
}

/**
 * The sky behind Today and Galaxy: a star with rays for every finished session, in a field
 * of smaller ones that drift past and part around a finger.
 *
 * @param month Null while loading, so a star that was already there isn't taken for a new one.
 * @param today The part of [month] that Today shows, beside the orb.
 */
@Composable
fun Galaxy(state: GalaxyState, month: List<FocusStar>?, today: List<FocusStar>?, inGalaxy: Boolean, focusing: Boolean,
    description: String, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val still = animationsOff()
    val galaxyShown by rememberUpdatedState(inGalaxy)
    val sessionOn by rememberUpdatedState(focusing)
    var skySize by remember { mutableStateOf(IntSize.Zero) }
    var pictures by remember { mutableStateOf<StarPictures?>(null) }
    var frame by remember { mutableLongStateOf(0L) }
    // Where the orb first appeared. Scrolling Today moves the orb, but shouldn't give the stars new places.
    var orbHome by remember { mutableStateOf(state.orb) }
    if (orbHome == null) state.orb?.let {
        orbHome = it
        state.orbHomeY = it.y
    }

    LaunchedEffect(skySize.height, look) {
        if (skySize.height > 0) pictures = withContext(Dispatchers.Default) { StarPictures(skySize.height, look) }
    }
    LaunchedEffect(month, today, skySize, orbHome) {
        if (month == null || today == null || skySize.height == 0) return@LaunchedEffect
        val h = skySize.height.toFloat()
        val aspect = skySize.width / h
        val orb = orbHome
        val specks = withContext(Dispatchers.Default) { stardust(month) }
        val (places, besideOrb) = withContext(Dispatchers.Default) {
            // Enough for the biggest star. Its tallest ray points at the orb from above and below, so it needs more there.
            val clear = with(density) { 50.dp.toPx() } / h
            val text = with(density) { 125.dp.toPx() } / h
            // Beside the big number is fine, beside the sentence isn't: it is nearly as wide as the screen.
            val end = with(density) { 185.dp.toPx() } / h
            placeStars(month) { _, _ -> true } to placeStars(today) { x, y ->
                val down = y - (orb?.y ?: 0f) / h
                orb == null || (hypot((x - 0.5f) * aspect, down * 0.85f) > state.orbRadius / h + clear && down < end &&
                    (down < text || abs(x - 0.5f) > 0.36f))
            }
        }
        state.setStars(month, places, today.indices.associate { today[it].sessionId to besideOrb[it] }, specks,
            celebrate = !still && !galaxyShown && orb != null)
    }
    LaunchedEffect(still, skySize, pictures) {
        if (still || pictures == null) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            // Slow drift looks the same at 60 frames a second. Under a finger every frame counts.
            if (state.finger != null || state.orbMotion.moving || state.scrolling || now - last >= 12_000_000L) {
                val arrived = state.advance(((now - last) / 1e9f).coerceIn(0.0005f, 0.05f), skySize, galaxyShown, sessionOn, still = false)
                if (arrived) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                last = now
                frame = now
            }
        }
    }

    // Its own layer, so a new frame here doesn't redraw the words on top.
    Spacer(modifier.fillMaxSize().onSizeChanged { skySize = it }.semantics { contentDescription = description }
        .graphicsLayer().drawBehind {
            pictures?.takeIf { skySize.width > 0 && skySize.height > 0 }?.let {
                // In still mode these snapshot reads let scroll, selection and new stars wake the draw.
                if (still) {
                    state.starsVersion
                    state.advance(0f, skySize, inGalaxy, focusing, still = true)
                } else frame
                state.draw(this, it, (state.orb?.y ?: 0f) + 215.dp.toPx(), 90.dp.toPx())
            }
        })
}

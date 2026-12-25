package com.kushal.focusorb.ui.orb

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.kushal.focusorb.ui.theme.Look
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import androidx.compose.ui.graphics.BlendMode as Blend

/** Everything about the orb in the moment it bursts. */
class BurstingOrb(
    val pieces: GlassBreak,
    /** Its last picture. Each piece keeps its own part of it, so nothing jumps when they come apart. */
    val picture: Bitmap,
    /** The size of the drawing area that picture stands for, in pixels, and the middle of the ball on the canvas. */
    val area: Float,
    val centre: Offset,
    /** The ball is never quite round. How far its edge is in a direction, compared to a round one. */
    val edge: (angle: Float) -> Float,
)

/** The orb after it burst, [seconds] ago. The canvas can be larger than the orb, because the pieces fly past it. */
@Composable
fun BrokenOrb(orb: BurstingOrb, look: Look, seconds: () -> Float, modifier: Modifier = Modifier) {
    val glass = remember(orb, look) { GlassPainter(orb, look) }
    val sparks = remember(orb) { Sparks(orb.pieces.grains.size) }
    val colours = remember(look) { look.liquid.map { lerp(it, look.pale, 0.55f).toArgb() } }
    // Below 0 it hasn't burst yet. Then the whole orb is still on the screen.
    fun shown(t: Float) = t >= 0f && t < GlassBreak.LENGTH
    BoxWithConstraints(modifier) {
        // Soft light looks the same when it is painted small and stretched, for a sixteenth of the work.
        Canvas(Modifier.align(Alignment.Center).requiredSize(maxWidth / SOFT, maxHeight / SOFT).graphicsLayer {
            scaleX = SOFT
            scaleY = SOFT
            compositingStrategy = CompositingStrategy.Offscreen
        }) {
            val t = seconds()
            if (shown(t)) scale(1 / SOFT, Offset.Zero) { light(orb, look, t) }
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val t = seconds()
            if (!shown(t)) return@Canvas
            val ball = orb.area / 2 * ORB_RADIUS_FRACTION
            for (grain in orb.pieces.grains) sparks.add(orb.centre.x + grain.x(t) * ball, orb.centre.y + grain.y(t) * ball,
                grain.size * ball * 0.8f, colours[grain.hue % colours.size], grain.alpha(t) * (t / 0.05f).coerceAtMost(1f))
            drawIntoCanvas {
                glass.draw(it.nativeCanvas, t)
                sparks.draw(it.nativeCanvas)
            }
        }
    }
}

private const val SOFT = 4f

/** The light that was inside. It spreads, rises a little and goes out. */
private fun DrawScope.light(orb: BurstingOrb, look: Look, t: Float) {
    val ball = orb.area / 2 * ORB_RADIUS_FRACTION
    val grown = 1 - exp(-3 * t)
    glow(orb.centre + Offset(0f, -0.35f * t * ball), (1.25f + 1.1f * grown) * ball, look.alert, 0.5f * exp(-7 * t))
    look.liquid.forEachIndexed { i, colour ->
        val angle = i * PI.toFloat() / 2 + 0.6f + t * 0.5f
        val out = 0.18f + 0.35f * grown
        glow(orb.centre + Offset(cos(angle) * out, sin(angle) * out - 0.42f * t) * ball, (0.75f + 0.55f * grown) * ball, colour,
            0.80f * exp(-1.1f * t) * (t / 0.05f + 0.3f).coerceAtMost(1f))
    }
    glow(orb.centre + Offset(0f, -0.42f * t) * ball, (0.35f + 0.5f * grown) * ball, look.pale, 0.8f * exp(-4 * t) * (t / 0.04f).coerceAtMost(1f))
}

private fun DrawScope.glow(at: Offset, radius: Float, colour: Color, strength: Float) {
    if (strength < 0.01f) return
    drawCircle(Brush.radialGradient(0f to colour.copy(alpha = strength), 0.35f to colour.copy(alpha = strength * 0.45f),
        1f to colour.copy(alpha = 0f), center = at, radius = radius), radius, at, blendMode = Blend.Plus)
}

/**
 * Paints all pieces of glass together, as three meshes: their thickness, the picture on them, and the light they
 * catch. Drawn one by one, every edge would have to be smoothed again in each frame, which was too slow for a watch.
 * Here the edges are smooth because each piece has a rim one pixel wide that fades out.
 */
private class GlassPainter(private val orb: BurstingOrb, look: Look) {
    private val ball = orb.area / 2 * ORB_RADIUS_FRACTION
    private val shards = orb.pieces.shards
    private val outlines = shards.map { shard ->
        FloatArray(shard.outline.size * 2).also { flat ->
            shard.outline.forEachIndexed { i, (x, y) ->
                val r = ball * orb.edge(atan2(y, x))
                flat[i * 2] = x * r; flat[i * 2 + 1] = y * r
            }
        }
    }
    private val turn = outlines.map { o ->
        var area = 0f
        for (i in o.indices step 2) { val j = (i + 2) % o.size; area += o[i] * o[j + 1] - o[j] * o[i + 1] }
        if (area < 0) -1f else 1f
    }
    private val corners = outlines.sumOf { it.size / 2 }

    /** Points and colours for all pieces. Each corner has [rings] points, from the inside out. */
    private inner class Mesh(val rings: Int, val paint: Paint, val picture: FloatArray? = null) {
        val at = FloatArray(corners * rings * 2)
        val colours = IntArray(corners * rings)
        val order: ShortArray
        init {
            val all = ArrayList<Int>()
            var first = 0
            for (shard in shards) {
                val n = shard.outline.size
                shard.triangles.forEach { all += first + it * rings }
                for (i in 0 until n) for (ring in 0 until rings - 1) {
                    val a = first + i * rings + ring; val b = first + (i + 1) % n * rings + ring
                    all += listOf(a, b, a + 1, b, b + 1, a + 1)
                }
                first += n * rings
            }
            order = ShortArray(all.size) { all[it].toShort() }
        }

        fun put(point: Int, ring: Int, x: Float, y: Float, colour: Int) {
            val i = point * rings + ring
            at[i * 2] = x; at[i * 2 + 1] = y; colours[i] = colour
        }

        fun draw(canvas: android.graphics.Canvas) = canvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, at.size,
            at, 0, picture, 0, colours, 0, order, 0, order.size, paint)
    }

    private val pale = look.pale.toArgb() and 0xFFFFFF
    private val thickness = Mesh(2, Paint())
    private val inside = Mesh(2, Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(orb.picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }, FloatArray(corners * 4).also { picture ->
        // Each corner keeps its place in the picture, wherever it flies.
        val scale = orb.picture.width / orb.area
        var i = 0
        for (o in outlines) for (k in o.indices step 2) repeat(2) {
            picture[i++] = (o[k] + orb.area / 2) * scale
            picture[i++] = (o[k + 1] + orb.area / 2) * scale
        }
    })
    private val shine = Mesh(3, Paint().apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) blendMode = BlendMode.PLUS })
    private val seen = FloatArray(shards.maxOf { it.outline.size } * 2)

    fun draw(canvas: android.graphics.Canvas, t: Float) {
        // Older versions of Android can't do this on the graphics chip. There only the light escapes.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && canvas.isHardwareAccelerated) return
        var point = 0
        for ((k, shard) in shards.withIndex()) {
            shard.at(t)
            val outline = outlines[k]
            val n = outline.size / 2
            for (i in 0 until n) {
                val x = outline[i * 2]; val y = outline[i * 2 + 1]
                seen[i * 2] = orb.centre.x + shard.a * x + shard.c * y + shard.e * ball
                seen[i * 2 + 1] = orb.centre.y + shard.b * x + shard.d * y + shard.f * ball
            }
            // Turned over, its outline runs the other way around.
            val side = if (shard.a * shard.d - shard.b * shard.c < 0) -turn[k] else turn[k]
            val behindX = -shard.sideX * 0.035f * ball; val behindY = -shard.sideY * 0.035f * ball
            val fade = shard.alpha
            val body = alpha(fade * 0.26f * (t / 0.06f).coerceAtMost(1f)) or pale
            val liquid = alpha(fade * (0.25f + 0.75f * shard.light)) or 0xFFFFFF
            val glint = fade * 0.6f * shard.glint
            val rim = fade * (t / 0.08f).coerceAtMost(1f) * (0.30f + 0.70f * shard.glint)
            for (i in 0 until n) {
                val x = seen[i * 2]; val y = seen[i * 2 + 1]
                val before = (i + n - 1) % n * 2; val after = (i + 1) % n * 2
                // Outwards, at a right angle to both edges that meet here.
                var ax = y - seen[before + 1]; var ay = seen[before] - x
                var bx = seen[after + 1] - y; var by = x - seen[after]
                val al = hypot(ax, ay).coerceAtLeast(0.001f); val bl = hypot(bx, by).coerceAtLeast(0.001f)
                ax /= al; ay /= al; bx /= bl; by /= bl
                val far = side / (1 + ax * bx + ay * by).coerceAtLeast(0.5f)
                val nx = (ax + bx) * far; val ny = (ay + by) * far
                thickness.put(point, 0, x + behindX, y + behindY, body)
                thickness.put(point, 1, x + behindX + nx, y + behindY + ny, pale)
                inside.put(point, 0, x, y, liquid)
                inside.put(point, 1, x + nx, y + ny, 0xFFFFFF)
                shine.put(point, 0, x - nx * RIM, y - ny * RIM, alpha(glint) or pale)
                shine.put(point, 1, x, y, alpha(rim + glint) or pale)
                shine.put(point, 2, x + nx * RIM, y + ny * RIM, pale)
                point++
            }
        }
        thickness.draw(canvas)
        inside.draw(canvas)
        shine.draw(canvas)
    }

    private fun alpha(strength: Float) = (strength.coerceIn(0f, 1f) * 255).toInt() shl 24

    private companion object {
        /** How far the bright edge of a piece reaches to each side, in pixels. */
        const val RIM = 1.2f
    }
}

/** How far the orb's edge is in direction [angle], compared to a round ball. The same sum as at the top of [ORB_SHADER]. */
fun orbEdge(angle: Float, time: Float, energy: Float, alarm: Float, motion: OrbMotion?): Float {
    val wobble = 0.55f * sin(angle * 2 + time * 0.9f) + 0.45f * sin(angle * 3 - time * 1.2f)
    val shake = sin(angle * 5 + time * 22) * alarm
    val x = cos(angle); val y = sin(angle)
    val lean = x * (motion?.sloshX ?: 0f) + y * (motion?.sloshY ?: 0f)
    val longer = (motion?.ovalX ?: 0f) * (x * x - y * y) + (motion?.ovalY ?: 0f) * 2 * x * y
    val focus = ((energy - 0.35f) / 0.65f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    return (0.93f + 0.07f * focus) * (1 + wobble * (0.014f + 0.030f * energy) + shake * 0.028f) *
        (1 / sqrt(1 - 1.55f * longer) + 0.20f * lean + 0.6f * lean * lean * lean)
}

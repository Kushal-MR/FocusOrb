package com.kushal.focusorb.ui.orb

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextPainter
import androidx.compose.ui.text.TextStyle
import com.kushal.focusorb.ui.theme.Look
import kotlin.random.Random

/**
 * Words that are written by what is left of the orb. Its [dust] drifts together and settles along the letters, and
 * they light up behind it. Without dust they only light up, from left to right.
 *
 * @param from Where the dust was thrown out, in pixels on the screen, and [unit] the length it counts in.
 * @param begin When the first grain sets off. Until then the dust hangs in the air.
 */
@Composable
fun DustWords(text: String, style: TextStyle, look: Look, dust: List<Grain>, from: Offset, unit: Float,
    seconds: () -> Float, begin: Float, modifier: Modifier = Modifier) {
    var place by remember { mutableStateOf<Offset?>(null) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var writing by remember { mutableStateOf<WritingDust?>(null) }
    val sparks = remember(dust) { Sparks(dust.size) }
    val colours = remember(look) { look.liquid.map { lerp(it, look.pale, 0.55f).toArgb() } }
    LaunchedEffect(layout, place, dust, from, unit) {
        val corner = place ?: return@LaunchedEffect
        val points = pointsOn(layout ?: return@LaunchedEffect, dust.size) ?: return@LaunchedEffect
        for (i in points.indices step 2) {
            points[i] = (points[i] + corner.x - from.x) / unit
            points[i + 1] = (points[i + 1] + corner.y - from.y) / unit
        }
        writing = WritingDust(dust, points, begin)
    }
    BasicText(text, modifier.onGloballyPositioned { place = it.positionInRoot() }.graphicsLayer().drawBehind {
        val t = seconds()
        val corner = place ?: return@drawBehind
        val path = writing ?: return@drawBehind
        if (t <= 0f || t > begin + WritingDust.LENGTH + 0.5f) return@drawBehind
        for (i in dust.indices) {
            path.at(i, t)
            sparks.add(from.x - corner.x + path.x * unit, from.y - corner.y + path.y * unit, dust[i].size * unit,
                colours[dust[i].hue % colours.size], path.alpha)
        }
        drawIntoCanvas { sparks.draw(it.nativeCanvas) }
    }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        val t = seconds() - begin
        if (WritingDust.letter(0f, t) <= 0f) return@drawWithContent
        drawContent()
        if (WritingDust.letter(1f, t) < 1f) drawRect(Brush.horizontalGradient(
            *Array(9) { it / 8f to Color.Black.copy(alpha = WritingDust.letter(it / 8f, t)) }), blendMode = BlendMode.DstIn)
    }, style, onTextLayout = { layout = it })
}

/** Random places on the letters. */
private fun pointsOn(layout: TextLayoutResult, count: Int): FloatArray? {
    val w = layout.size.width; val h = layout.size.height
    if (w == 0 || h == 0 || count == 0) return null
    val picture = ImageBitmap(w, h)
    TextPainter.paint(Canvas(picture), layout)
    val pixels = IntArray(w * h).also { picture.readPixels(it) }
    val inked = pixels.indices.filter { pixels[it] ushr 24 > 140 }
    if (inked.isEmpty()) return null
    val random = Random(w)
    return FloatArray(count * 2).also { points ->
        for (i in 0 until count) {
            val pixel = inked[random.nextInt(inked.size)]
            points[i * 2] = pixel % w + 0.5f
            points[i * 2 + 1] = pixel / w + 0.5f
        }
    }
}

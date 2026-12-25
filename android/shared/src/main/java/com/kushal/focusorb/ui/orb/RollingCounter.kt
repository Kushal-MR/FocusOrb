package com.kushal.focusorb.ui.orb

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.abs
import kotlin.math.floor

/**
 * Text whose digits are small wheels. Only a digit that changed turns.
 *
 * @param text Digits roll, anything else (like ":") stands still.
 * @param spoken What a screen reader says instead of reading out each digit.
 */
@Composable
fun RollingCounter(text: String, spoken: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    Row(modifier.clearAndSetSemantics { contentDescription = spoken }, verticalAlignment = Alignment.CenterVertically) {
        text.forEachIndexed { index, char ->
            // Counted from the right, so the seconds keep their own wheels
            // when the minutes lose a digit.
            key(text.length - index) {
                if (char.isDigit()) {
                    // The tens of seconds only go up to 5, so that wheel has six faces.
                    val tensOfSeconds = text.getOrNull(index - 1) == ':'
                    DigitWheel(char.digitToInt(), if (tensOfSeconds) 6 else 10, style, color)
                } else {
                    BasicText(char.toString(), style = style.copy(color = color))
                }
            }
        }
    }
}

@Composable
private fun DigitWheel(digit: Int, faces: Int, style: TextStyle, color: Color) {
    val measurer = rememberTextMeasurer(cacheSize = 16)
    // "tnum" asks the typeface for its equal-width digits, so a "1" fills its place better.
    val layouts = remember(style, measurer) {
        val digits = style.copy(fontFeatureSettings = "tnum")
        List(10) { measurer.measure(it.toString(), digits) }
    }
    // Every wheel is as wide as the widest digit, so a "1" can't make the row shift.
    val width = layouts.maxOf { it.size.width }
    val height = layouts[0].size.height

    val still = animationsOff()
    val position = remember { Animatable(digit.toFloat()) }
    LaunchedEffect(digit) {
        val target = nearestTurn(position.value, digit, faces)
        if (still) position.snapTo(target)
        else position.animateTo(target, spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow))
    }

    val size = with(LocalDensity.current) { androidx.compose.ui.unit.DpSize(width.toDp(), height.toDp()) }
    Canvas(Modifier.size(size).clipToBounds()) {
        val below = floor(position.value).toInt()
        for (turn in below..below + 1) {
            val distance = turn - position.value
            val layout = layouts[turn.mod(faces)]
            drawText(
                layout, color,
                topLeft = Offset((width - layout.size.width) / 2f, -distance * height * 0.8f),
                // Fades as it leaves, like the edge of a wheel turning out of view.
                alpha = (1f - abs(distance) * 1.25f).coerceIn(0f, 1f)
            )
        }
    }
}

/**
 * Where a wheel should turn to show [digit], taking the shortest way. From 0
 * the 9 is one step back, not nine forward. A tie turns back, because a
 * countdown is the usual reason to be here.
 */
internal fun nearestTurn(from: Float, digit: Int, faces: Int): Float {
    val forward = (digit - from).mod(faces.toFloat())
    return if (forward < faces / 2f) from + forward else from + forward - faces
}

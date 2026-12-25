package com.kushal.focusorb.ui.orb

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.kushal.focusorb.ui.theme.Look

/** The visible ball as a share of the drawing area. The rest is room for its glow. */
const val ORB_RADIUS_FRACTION = 0.62f

/** True when the user has turned animations off in Android's accessibility settings. */
@Composable
fun animationsOff(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/**
 * The orb's picture for one moment. Phone and watch each decide how often it changes and what it does.
 *
 * Everything that changes is read while drawing, so a new frame never runs a composable again.
 * [modifier] must include a layer of its own, or each frame would redraw what is behind the orb too.
 *
 * @param energy 0 paused, 0.35 ready, 1 in a session.
 * @param crack 0 whole, 1 after the first distraction, 2 after the second. In between, the cracks are running.
 * @param cracks The picture of the cracks, from [crackPicture]. Android 12 and older don't show them.
 * @param motion How it gives way to a finger, if it does.
 */
@Composable
fun OrbSurface(look: Look, time: State<Float>, fill: () -> Float, energy: () -> Float, alarm: () -> Float,
    modifier: Modifier = Modifier, crack: () -> Float = { 0f }, cracks: () -> Bitmap? = { null }, motion: () -> OrbMotion? = { null }) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ShaderOrb(look, time, fill, energy, alarm, crack, cracks, motion, modifier)
    else DrawnOrb(look, fill, energy, alarm, modifier)
}

/** The cracks as the shader reads them. Takes a moment, so not on the main thread. */
fun crackPicture(glass: GlassCracks): Bitmap =
    Bitmap.createBitmap(glass.map(CRACK_SIDE), CRACK_SIDE, CRACK_SIDE * 2, Bitmap.Config.ARGB_8888)

private const val CRACK_SIDE = 384

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun ShaderOrb(look: Look, time: State<Float>, fill: () -> Float, energy: () -> Float, alarm: () -> Float,
    crack: () -> Float, cracks: () -> Bitmap?, motion: () -> OrbMotion?, modifier: Modifier) {
    val shader = remember(look) { RuntimeShader(ORB_SHADER).apply { wear(look) } }
    // [modifier] already is its own layer, so a new orb frame doesn't redraw the sky behind it.
    Spacer(modifier.drawWithCache {
        shader.setFloatUniform("size", size.width, size.height)
        val glass = cracks()
        // The shader wants a picture even when nothing is broken.
        val picture = glass ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        shader.setFloatUniform("crackSide", picture.width.toFloat())
        // As a buffer, not as a colour: its numbers are measurements and must not be corrected for the screen.
        shader.setInputBuffer("cracks", BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        })
        val brush = ShaderBrush(shader)
        onDrawBehind {
            // Read here, not in composition: a new frame then only redraws,
            // instead of running the composable again 60 times a second.
            shader.setFloatUniform("time", time.value)
            shader.setFloatUniform("fill", fill())
            shader.setFloatUniform("energy", energy())
            shader.setFloatUniform("alarm", alarm())
            shader.setFloatUniform("crack", if (glass == null) 0f else crack())
            val moved = motion()
            shader.setFloatUniform("slosh", moved?.sloshX ?: 0f, moved?.sloshY ?: 0f)
            shader.setFloatUniform("churn", moved?.churn ?: 0f)
            shader.setFloatUniform("oval", moved?.ovalX ?: 0f, moved?.ovalY ?: 0f)
            drawRect(brush)
        }
    })
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
fun RuntimeShader.setColour(name: String, colour: Color) = setFloatUniform(name, colour.red, colour.green, colour.blue)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun RuntimeShader.wear(look: Look) {
    look.liquid.zip(listOf("hueA", "hueB", "hueC", "hueD")) { colour, name -> setColour(name, colour) }
    setColour("deep", look.deep)
    setColour("pale", look.pale)
    setColour("alert", look.alert)
    setFloatUniform("vivid", if (look.vivid) 1f else 0f)
}

/** The orb in the middle of a session, standing still. For choosing a theme. */
@Composable
fun OrbPicture(look: Look, modifier: Modifier = Modifier) =
    OrbSurface(look, remember { mutableFloatStateOf(31f) }, { 0.55f }, { 1f }, { 0f }, modifier.graphicsLayer())

/** Android 9 to 12 can't run AGSL, so the same states are drawn with gradients. */
@Composable
private fun DrawnOrb(look: Look, fill: () -> Float, energy: () -> Float, alarm: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val outer = size.minDimension / 2
        val radius = outer * ORB_RADIUS_FRACTION
        val glow = lerp(look.liquid[0], look.alert, alarm())
        drawCircle(Brush.radialGradient(
            0.55f to glow.copy(alpha = 0.18f + 0.35f * energy()), 1f to Color.Transparent,
            center = center, radius = outer), outer)
        val body = (if (look.vivid) look.liquid else look.liquid.take(1)).map { lerp(it, look.alert, alarm() * 0.6f) } + look.deep
        drawCircle(Brush.radialGradient(body,
            center = center - Offset(radius * 0.3f, radius * 0.4f), radius = radius * 1.6f), radius)
        if (fill() > 0f) {
            val ball = Path().apply { addOval(Rect(center, radius)) }
            clipPath(ball) {
                val top = center.y + radius - 2 * radius * fill()
                drawRect(look.pale.copy(alpha = 0.35f), Offset(center.x - radius, top),
                    Size(radius * 2, center.y + radius - top))
            }
        }
        drawCircle(Brush.radialGradient(listOf(look.pale.copy(alpha = 0.45f), Color.Transparent),
            center = center - Offset(radius * 0.36f, radius * 0.46f), radius = radius * 0.5f), radius)
    }
}

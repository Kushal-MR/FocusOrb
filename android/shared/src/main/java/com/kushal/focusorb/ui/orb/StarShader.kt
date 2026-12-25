package com.kushal.focusorb.ui.orb

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import com.kushal.focusorb.ui.theme.LocalLook
import com.kushal.focusorb.ui.theme.Look
import java.util.UUID

/** 0..1, always the same for one session, so its star looks the same everywhere. */
fun starSeed(session: UUID) = (session.hashCode() and 0xFFFF) / 65536f

/**
 * Draws one star after another with a single shader. There is only one of these: preparing the
 * shader takes several frames' time, which would make a list stutter if every row had its own.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
object StarPainter {
    private val shader = RuntimeShader(STAR_SHADER)
    /** Its light is added to the sky, because light doesn't cover what it shines on. */
    private val paint = Paint().apply { blendMode = BlendMode.SCREEN }

    /**
     * @param half Half the side of the square it is drawn in. The longest rays reach its edge.
     * @param worth 0..3, from a short session to a long one.
     */
    fun draw(canvas: Canvas, look: Look, x: Float, y: Float, half: Float, seed: Float, worth: Int, flawless: Boolean, time: Float,
        light: Float, sloshX: Float = 0f, sloshY: Float = 0f) {
        shader.setFloatUniform("size", half * 2, half * 2)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("seed", seed)
        shader.setFloatUniform("worth", worth.toFloat())
        shader.setFloatUniform("pure", if (flawless) 1f else 0f)
        shader.setFloatUniform("slosh", sloshX, sloshY)
        // Always the same colour for one session, like its shape.
        val own = (seed * 997f).toInt()
        shader.setColour("hue", look.stars[own % look.stars.size])
        shader.setColour("tip", look.stars[(own + 1) % look.stars.size])
        shader.setColour("grain", look.dust[own % look.dust.size])
        shader.setColour("pale", look.heart)
        shader.setFloatUniform("white", if (look.vivid) 0f else 0.35f)
        paint.shader = shader
        paint.alpha = (light * 255).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(x - half, y - half)
        canvas.drawRect(0f, 0f, half * 2, half * 2, paint)
        canvas.restore()
    }
}

/** One session's star on its own. It stands still unless [alive]. [worth] is 0..3, from a short session to a long one. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
fun Star(session: UUID, worth: Int, flawless: Boolean, alive: Boolean, modifier: Modifier = Modifier) {
    var time by remember { mutableFloatStateOf(7f) }
    val look = LocalLook.current
    val moving = alive && !animationsOff()
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            if (now - last >= 16_000_000L) {
                time += ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
            }
        }
    }
    Spacer(modifier.graphicsLayer().drawBehind {
        drawIntoCanvas {
            StarPainter.draw(it.nativeCanvas, look, size.width / 2, size.height / 2, size.minDimension / 2, starSeed(session), worth, flawless, time, 1f)
        }
    })
}

/**
 * A star's picture, in AGSL, like the orb's: a small round heart, four long rays that start broad and
 * end finer than a hair, four faint ones between them, and a soft glow. Light runs out along the rays,
 * the glow drifts and breathes, and stardust passes through it. The longer the session, the stronger
 * the rays and the more dust. The rays between the long ones are clearer when nothing distracted you.
 */
internal const val STAR_SHADER = """
uniform float2 size;
uniform float time;
uniform float seed;    // 0..1, different for every session
uniform float worth;   // 0..3, from a short session to a long one
uniform float pure;    // 1 when nothing distracted you
uniform float2 slosh;  // how a push bends its light

// The theme.
uniform float3 hue;    // its light near the heart
uniform float3 tip;    // its light at the ends of the rays
uniform float3 pale;   // the heart
uniform float3 grain;  // the stardust
uniform float white;   // how pale its light is where it isn't bright

float hash(float3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
}

float noise(float3 p) {
    float3 i = floor(p);
    float3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(mix(hash(i), hash(i + float3(1, 0, 0)), f.x),
                   mix(hash(i + float3(0, 1, 0)), hash(i + float3(1, 1, 0)), f.x), f.y),
               mix(mix(hash(i + float3(0, 0, 1)), hash(i + float3(1, 0, 1)), f.x),
                   mix(hash(i + float3(0, 1, 1)), hash(i + float3(1, 1, 1)), f.x), f.y), f.z);
}

float2 spin(float2 p, float a) {
    float c = cos(a);
    float s = sin(a);
    return float2(c * p.x - s * p.y, s * p.x + c * p.y);
}

// Four rays: broad at the heart, then thinner and thinner, like light through a telescope.
// Light runs outward along each of them.
float rays(float2 p, float sharp, float fade, float px, float id) {
    float2 q = abs(p);
    bool upright = q.y > q.x;
    float along = max(q.x, q.y);
    float across = min(q.x, q.y);
    if (across > 0.05) return 0.0;
    float fine = 1.0 / (sharp * max(along, 0.0001));
    // Never thinner than a pixel, but dimmer instead, so it stays smooth.
    float wide = max(fine, px);
    float line = smoothstep(0.0, 1.0, 1.0 - across / wide) * min(1.0, fine / wide + 0.15);
    float side = upright ? (p.y > 0.0 ? 1.0 : 2.0) : (p.x > 0.0 ? 3.0 : 4.0);
    float travel = noise(float3(along * 9.0 - time * 0.55, id * 7.0 + side * 3.0, seed * 40.0));
    return line * exp(-along * fade) * (0.60 + 0.90 * travel);
}

// Stardust: specks that drift slowly out through the star's light, and catch it when they are near.
float stardust(float2 way, float r, float t, float px, float many) {
    float light = 0.0;
    for (int i = 0; i < 2; i++) {
        float k = float(i);
        // The two layers turn against each other.
        float2 to = spin(way, (k - 0.5) * t * 0.10 + k * 2.0);
        float a = atan(to.y, to.x) * (2.2282 + 1.2732 * k) + 14.0;
        float lane = floor(a);
        float rings = 6.0 + 3.0 * k;
        float along = r * rings - t * (0.45 + 0.2 * k) + hash(float3(lane, 3.0 + k, seed * 50.0)) * 9.0;
        float h = hash(float3(lane, floor(along) + 31.0 * k, seed * 80.0));
        if (h > many) continue;
        float2 off = float2((fract(a) - 0.25 - 0.5 * fract(h * 57.0)) * r / (2.2282 + 1.2732 * k), (fract(along) - 0.5) / rings);
        float s = max(0.0035 + 0.006 * fract(h * 91.0) * fract(h * 91.0), px * 0.7);
        float twinkle = 0.65 + 0.35 * sin(time * (0.8 + fract(h * 23.0)) + h * 90.0);
        light += exp(-dot(off, off) / (s * s)) * twinkle * (0.45 + 0.55 * fract(h * 37.0));
    }
    return light * smoothstep(0.07, 0.16, r) * smoothstep(0.92, 0.25, r);
}

half4 main(float2 pixel) {
    float halfSize = 0.5 * min(size.x, size.y);
    float2 uv = (pixel - 0.5 * size) / halfSize;
    float px = 1.0 / halfSize;
    float w = worth / 3.0;
    float r = length(uv);
    if (r > 1.0) return half4(0.0);
    // A push bends the light: the tips trail behind the heart.
    uv += slosh * r * r * 0.5;
    float t = time * 0.35 + seed * 40.0;
    // Every star is turned its own way, and turns a little more all the time.
    float tilt = 0.30 + (fract(seed * 7.3) - 0.5) * 0.50 + 0.08 * sin(time * 0.17 + seed * 30.0);
    float2 p = spin(uv, tilt) * 0.7;
    float d = max(length(p), 0.0001);
    float breath = 0.5 + 0.5 * sin(time * 0.8 + seed * 50.0);

    // The heart: a small round disc, too bright to look into.
    float light = smoothstep(0.036, 0.020, d) * 1.3 + 0.9 * exp(-d * d / 0.0011);
    // Its glow on the sky around it, which drifts like mist and slowly breathes.
    float mist = noise(float3(uv * 3.2, t * 0.5)) * 0.6 + noise(float3(uv * 7.5 + 4.0, t * 0.8)) * 0.4;
    light += 0.0100 / d * (0.75 + 0.35 * breath) * mix(0.55, 1.45, mist) * smoothstep(1.0, 0.10, r) * smoothstep(1.0, 0.30, r);
    // Four long rays, and four faint ones between them. A flawless session has them clearer and longer.
    float power = mix(0.30, 0.95, w) * (0.92 + 0.16 * breath);
    light += rays(p, 900.0, 7.0, px * 0.8, 1.0) * power;
    float2 q = float2(p.x - p.y, p.x + p.y) * 0.7071;
    light += rays(q, 1500.0, mix(13.0, 9.0, pure), px * 0.8, 2.0) * power * mix(0.35, 0.70, pure);

    float3 color = mix(mix(hue, tip, smoothstep(0.05, 0.60, r)), pale, clamp(white + light, 0.0, 1.0)) * light;
    // The longer the session, the more dust its star has gathered.
    float dust = stardust(uv / max(r, 0.0001), r, t, px, mix(0.22, 0.55, w));
    color += grain * dust * 0.75;
    // Rolls off softly near white, as film does. A coloured star keeps its colour further in.
    color = 1.0 - exp(-color * mix(2.3, 1.5, white / 0.35));
    color *= smoothstep(1.0, 0.80, r) * mix(0.90, 1.0, w);
    float bright = max(color.r, max(color.g, color.b));
    return half4(half3(color), half(bright));
}
"""

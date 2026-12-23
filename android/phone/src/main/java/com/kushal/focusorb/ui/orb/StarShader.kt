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
import com.kushal.focusorb.insights.StarTier
import java.util.UUID

/** 0..1, always the same for one session, so its star looks the same everywhere. */
internal fun starSeed(session: UUID) = (session.hashCode() and 0xFFFF) / 65536f

/**
 * Draws one star after another with a single shader. There is only one of these: preparing the
 * shader takes several frames' time, which would make a list stutter if every row had its own.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object StarPainter {
    private val shader = RuntimeShader(STAR_SHADER)
    /** Its light is added to the sky, because light doesn't cover what it shines on. */
    private val paint = Paint().apply { blendMode = BlendMode.SCREEN }

    /** @param half Half the side of the square it is drawn in. The longest rays reach its edge. */
    fun draw(canvas: Canvas, x: Float, y: Float, half: Float, seed: Float, tier: StarTier, flawless: Boolean, time: Float,
        light: Float, sloshX: Float = 0f, sloshY: Float = 0f) {
        shader.setFloatUniform("size", half * 2, half * 2)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("seed", seed)
        shader.setFloatUniform("worth", tier.ordinal.toFloat())
        shader.setFloatUniform("pure", if (flawless) 1f else 0f)
        shader.setFloatUniform("slosh", sloshX, sloshY)
        paint.shader = shader
        paint.alpha = (light * 255).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(x - half, y - half)
        canvas.drawRect(0f, 0f, half * 2, half * 2, paint)
        canvas.restore()
    }
}

/** One session's star on its own. It stands still unless [alive]. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun Star(session: UUID, tier: StarTier, flawless: Boolean, alive: Boolean, modifier: Modifier = Modifier) {
    var time by remember { mutableFloatStateOf(7f) }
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
            StarPainter.draw(it.nativeCanvas, size.width / 2, size.height / 2, size.minDimension / 2, starSeed(session), tier, flawless, time, 1f)
        }
    })
}

/**
 * A star's picture, in AGSL, like the orb's. It is a star as telescopes see one: a heart too bright
 * to have an edge and rays that taper to a point. The orb's silver flows out inside them, in threads
 * around them, and carries specks of stardust along. The longer the session, the thicker the rays and
 * the richer the silver. A flawless one has an extra set of rays.
 */
internal const val STAR_SHADER = """
uniform float2 size;
uniform float time;
uniform float seed;    // 0..1, different for every session
uniform float worth;   // 0..3, from a short session to a long one
uniform float pure;    // 1 when nothing distracted you
uniform float2 slosh;  // how a push bends its light

const float3 WARM = float3(1.00, 0.93, 0.84);
const float3 COLD = float3(0.74, 0.90, 1.00);
const float3 PALE = float3(0.92, 0.975, 1.00);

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

// One line of light through the heart, reaching out both ways. As in a telescope it is a bundle of
// very thin lines that pulse along their length, and its colours separate a little.
float3 spike(float2 uv, float angle, float reach, float strength, float px, float id) {
    float2 p = spin(uv, -angle);
    float side = p.x > 0.0 ? 1.0 : 2.0;
    float x = abs(p.x);
    float y = abs(p.y);
    if (x > reach || y > 0.09) return float3(0.0);
    float out1 = x / reach;
    float fade = pow(1.0 - out1, 1.25);
    // Never thinner than a pixel, but dimmer instead, so it stays smooth.
    float thin = 0.0050 * (1.0 - 0.75 * out1);
    float wide = max(thin, px * 0.8);
    float line = exp(-y * y / (wide * wide)) * min(1.0, thin / wide + 0.30);
    float skirt = exp(-y / (0.004 + 0.012 * (1.0 - out1))) * 0.26;
    // The pulses along it, like beads of light. Too small to see on a small star, so they fade out there.
    float k = 105.0 + 30.0 * hash(float3(id, side, seed * 90.0));
    float shown = smoothstep(0.022, 0.008, px) * smoothstep(0.04, 0.16, x);
    float beads = mix(1.0, 0.52 + 0.62 * pow(0.5 + 0.5 * cos(x * k), 1.5), shown);
    // Light travels outward along it.
    float travel = 0.72 + 0.56 * noise(float3(x * 6.0 - time * 0.5, id * 5.0 + side * 3.0, seed * 40.0));
    float light = (line * beads + skirt * (0.6 + 0.4 * beads)) * fade * travel * strength * (0.50 + 0.70 * exp(-x * 5.0));
    float3 tint = mix(COLD, WARM, smoothstep(0.35, 0.65, noise(float3(x * 19.0, id * 7.0 + side, seed * 20.0))));
    return mix(PALE, tint, 0.85 * shown) * light;
}

// The crown of hair-fine rays an eye sees around any bright point. Each has its own length and drifts.
float crown(float2 way, float r, float fineness, float reach, float t) {
    float n1 = noise(float3(way * fineness, r * 1.2 + t));
    float n2 = noise(float3(way * fineness * 2.3 + 9.0, r * 2.5 - t * 1.3));
    float hairs = pow(max(0.0, 1.0 - abs(2.0 * n1 - 1.0)), 7.0) * (0.25 + 0.75 * n2) + pow(n2, 5.0) * 0.9;
    float len = reach * (0.45 + 0.9 * n2);
    return hairs * exp(-r * r / (len * len)) * exp(-r / reach * 0.8);
}

// Faint silver threads between the rays: the orb's liquid, as light.
float mist(float2 way, float r, float reach, float t) {
    float bend = noise(float3(way * 2.0, r * 3.0 + t)) * 1.6;
    float n = noise(float3(way * 9.0 + bend, r * 5.0 - t * 1.2));
    float soft = noise(float3(way * 2.6 + 5.0, r * 2.0 - t * 0.6));
    return (pow(max(0.0, 1.0 - abs(2.0 * n - 1.0)), 4.0) * 0.8 + 0.25) * soft * exp(-r / reach * 2.4) * smoothstep(0.0, 0.08, r);
}

// A ray with a body: thick at the heart, tapering to a point, with silver flowing out inside it.
float3 ray(float2 uv, float angle, float reach, float thick, float t, float px, float id) {
    float2 p = spin(uv, -angle);
    float x = abs(p.x) / reach;
    if (x > 1.0) return float3(0.0);
    float side = p.x > 0.0 ? 1.0 : 2.0;
    float taper = (1.0 - x) * (1.0 - x) * (1.0 - x);
    float wide = max(thick * taper, px * 0.8);
    float y = p.y / wide;
    float body = 0.0;
    if (abs(y) < 2.5) {
        float flow = noise(float3(x * 5.0 - t * 1.4, y * 1.3 + id * 7.0, side * 3.0 + seed * 40.0));
        float silver = pow(max(0.0, 1.0 - abs(2.0 * flow - 1.0)), 2.0);
        body = exp(-y * y * 1.1) * (0.30 + 0.85 * silver) * smoothstep(0.0, 0.35, taper + 0.05);
    }
    return mix(COLD, PALE, 0.6) * body + spike(uv, angle, reach, 1.25, px, id);
}

// Specks of the galaxy's dust, drifting out through the star's light.
float motes(float2 way, float r, float t, float px) {
    float a = atan(way.y, way.x) * 2.8648 + 9.0;
    float lane = floor(a);
    float along = r * 6.0 - t * 0.7 + hash(float3(lane, 3.0, seed * 50.0)) * 9.0;
    float h = hash(float3(lane, floor(along), seed * 80.0));
    if (h < 0.5) return 0.0;
    float2 off = float2((fract(a) - 0.3 - 0.4 * fract(h * 7.0)) * r * 0.349, (fract(along) - 0.5) / 6.0);
    float s = max(0.004 + 0.005 * fract(h * 13.0), px * 0.7);
    return exp(-dot(off, off) / (s * s)) * smoothstep(0.10, 0.25, r) * smoothstep(0.85, 0.40, r);
}

float3 heart(float2 uv, float r, float core, float t) {
    // Too bright to have an edge. Close up, its light is grainy and moves.
    float grain = 0.86 + 0.28 * noise(float3(uv * 55.0, t * 1.5));
    float light = exp(-r * r / (core * core)) * 2.6 * grain + exp(-r / (core * 1.7)) * 0.95 + core * 0.10 / (r + 0.03) * smoothstep(1.0, 0.15, r);
    return mix(COLD, float3(1.0), clamp(light, 0.0, 1.0)) * light;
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
    float2 way = uv / max(r, 0.0001);
    float t = time * 0.35 + seed * 40.0;
    // Nearly upright, all of them: seen through one telescope, every star has its rays the same way.
    float tilt = (seed - 0.5) * 0.10 + 0.025 * sin(time * 0.21 + seed * 30.0);
    float breath = 1.0 + 0.05 * sin(time * 0.8 + seed * 50.0);
    float core = mix(0.034, 0.030, w);
    float3 light = heart(uv, r, core, t);

    // Four long rays and four short ones between them, so it is a star and not a plus.
    float grow = 1.0 + 0.45 * w;
    light += ray(uv, tilt + 1.5708, 0.98 * breath, 0.034 * grow, t, px, 1.0) * 1.15;
    light += ray(uv, tilt, 0.76 * breath, 0.030 * grow, t, px, 2.0);
    float between = mix(0.46, 0.60, w) + 0.10 * pure;
    light += ray(uv, tilt + 0.7854, between * breath, 0.025 * grow, t, px, 3.0) * 0.85;
    light += ray(uv, tilt - 0.7854, between * (2.0 - breath), 0.025 * grow, t, px, 4.0) * 0.85;
    // The cloud of silver threads that streams outward.
    light += mix(COLD, PALE, 0.4) * mist(way, r, 0.34 + 0.20 * w, t * 1.3) * (0.7 + 0.5 * w);
    light += PALE * crown(way, r, 7.0, 0.22 + 0.18 * w, t * 0.6) * (0.25 + 0.35 * w);
    // On a very small star they would only look like a dotted ring.
    light += PALE * motes(way, r, t, px) * 0.7 * smoothstep(0.022, 0.010, px);
    // Nothing distracted you: a last set of fine rays fills the gaps.
    if (pure > 0.5) for (int i = 0; i < 4; i++) light += spike(uv, tilt + 0.3927 + float(i) * 0.7854, 0.40, 0.5, px, 5.0 + float(i));
    // Rolls off softly near white, as film does, so the middle keeps its shape.
    light = 1.0 - exp(-light * 1.35);
    light *= smoothstep(1.0, 0.86, r);
    float bright = max(light.r, max(light.g, light.b));
    return half4(half3(light), half(bright));
}
"""

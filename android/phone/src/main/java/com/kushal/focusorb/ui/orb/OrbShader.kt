package com.kushal.focusorb.ui.orb

/**
 * The orb's picture, in AGSL: a small program the graphics chip runs once for
 * every pixel, every frame. Given a pixel's position it returns that pixel's colour.
 *
 * In order: find the wobbling outline, pretend the flat disc is a ball, swirl
 * some noise over it for the liquid, light it from the bottom up as the session
 * passes, then add the rim, the reflection, a skin of glass and the glow outside.
 */
internal const val ORB_SHADER = """
uniform float2 size;
uniform float time;
uniform float fill;    // 0..1, how much of the session has passed
uniform float energy;  // 0..1, how alive the orb is
uniform float alarm;   // 0..1, flares when a distraction lands
uniform float2 slosh;  // where the liquid's weight has moved to, in ball radii
uniform float churn;   // extra flow after a scroll
uniform float2 oval;   // how far the ball is pulled out of round, and along which line

const half3 DEEP = half3(0.050, 0.070, 0.082);
const half3 FROST = half3(0.390, 0.475, 0.510);
const half3 PALE = half3(0.900, 0.970, 1.000);
const half3 CORAL = half3(1.000, 0.480, 0.420);

float hash(float2 p) {
    float3 q = fract(float3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1, 0)), f.x),
               mix(hash(i + float2(0, 1)), hash(i + float2(1, 1)), f.x), f.y);
}

float flow(float2 p) {
    return noise(p) * 0.6 + noise(p * 2.03 + 7.1) * 0.28 + noise(p * 4.1 + 3.7) * 0.12;
}

half4 main(float2 pixel) {
    float halfSize = 0.5 * min(size.x, size.y);
    float2 uv = (pixel - 0.5 * size) / halfSize;
    float r = length(uv);
    float angle = atan(uv.y, uv.x);

    // Whole-number multiples of the angle, so the outline meets itself with no seam.
    float wobble = 0.55 * sin(angle * 2.0 + time * 0.9) + 0.45 * sin(angle * 3.0 - time * 1.2);
    float shake = sin(angle * 5.0 + time * 22.0) * alarm;
    // 0 when ready, 1 in a session. A ready orb is a little smaller and unlit.
    float focus = smoothstep(0.35, 1.0, energy);
    float radius = 0.62 * mix(0.93, 1.0, focus) * (1.0 + wobble * (0.014 + 0.030 * energy) + shake * 0.028);
    // A soft ball: longer one way and narrower across, with a bulge where the weight is.
    float2 way = uv / max(r, 0.001);
    float lean = dot(way, slosh);
    // The square root makes it a true oval. Simply adding the stretch would dent the long sides.
    float longer = dot(oval, float2(way.x * way.x - way.y * way.y, 2.0 * way.x * way.y));
    radius *= inversesqrt(1.0 - 1.55 * longer) + 0.20 * lean + 0.6 * lean * lean * lean;
    float d = r / radius;

    half3 glowColor = mix(FROST, CORAL, half(alarm));
    float glow = exp(-max(d - 1.0, 0.0) * 5.5) * (0.10 + focus * (0.18 + 0.38 * fill) + 0.25 * alarm);
    glow *= smoothstep(1.0, 0.72, r);

    float edge = 1.5 / (halfSize * radius);
    float inside = 1.0 - smoothstep(1.0 - edge, 1.0 + edge, d);

    // Height of a ball above this pixel: 1 in the middle, 0 at the rim.
    float z = sqrt(max(0.0, 1.0 - d * d));
    float2 n = uv / radius;
    // Sampling closer together near the rim makes the pattern wrap around.
    // The liquid takes the ball's shape. Its middle gives way, but at the wall it stays put:
    // sliding the whole pattern would look like a ball that turns.
    float2 q = (n - slosh * 0.85 * z * z) / (0.55 + 0.75 * z);

    float t = time * (0.10 + 0.12 * energy);
    // Churning changes the pattern on the spot. It must not reach the last line, which moves it along.
    float c = t + churn;
    float2 warp = float2(flow(q * 1.3 + float2(c, -c * 0.6)), flow(q * 1.3 + float2(5.2 - c * 0.7, 1.3 + c)));
    float f = flow(q * 1.5 + warp * 2.4 + float2(0.0, t));
    float ribbon = smoothstep(0.50, 0.74, f) * (0.45 + 0.55 * z);

    float level = mix(1.05, -1.34, fill);
    float wave = 0.014 * sin(n.x * 4.2 + time * 1.5) + 0.008 * sin(n.x * 7.5 - time * 2.1);
    // A wide, soft edge: it should look like light, not like water in a glass.
    float lit = smoothstep(-0.26, 0.30, n.y - level - wave) * step(0.001, fill);

    half3 color = mix(DEEP, FROST, half(smoothstep(0.22, 0.70, f) * 0.85));
    color = mix(color, PALE, half(ribbon * 0.62));
    color *= half(mix(0.40, 0.46 + 0.42 * lit, focus));
    color += mix(FROST, PALE, half(0.30 + 0.5 * f)) * half(lit * (0.32 + 0.28 * z));

    // Thicker where it has piled up, thinner where it came from.
    color *= half(clamp(1.0 + 1.1 * dot(slosh, n) * (0.4 + 0.6 * z), 0.6, 1.5));

    float rim = pow(1.0 - z, 2.6);
    color += mix(FROST, PALE, 0.45) * half(rim * mix(0.36, 0.30 + 0.56 * lit, focus));
    color *= half(0.74 + 0.36 * smoothstep(0.9, -0.8, n.y + n.x * 0.35));
    float shine = exp(-dot(n - float2(-0.36, -0.46), n - float2(-0.36, -0.46)) * 15.0);
    color += PALE * half(shine * 0.26);
    // A thin, uneven edge of light, as if the drop had a skin of glass.
    float facing = smoothstep(-0.5, 1.0, dot(uv / max(r, 0.001), float2(-0.55, -0.83)));
    float skin = smoothstep(0.90, 0.975, d) * (1.0 - smoothstep(0.985, 1.0, d));
    color += PALE * half(skin * (0.04 + 0.17 * facing + 0.22 * lit * focus));
    color = mix(color, CORAL * (color.b * 0.8 + 0.2), half(alarm * 0.92));

    // Only a paused orb drops below 0.3.
    float awake = mix(0.45, 1.0, smoothstep(0.0, 0.3, energy));
    color *= half(awake);
    glow *= awake;

    float outsideAlpha = glow * (1.0 - inside);
    half3 result = clamp(color, half3(0.0), half3(1.0)) * half(inside) + glowColor * half(outsideAlpha);
    // Android expects colour already multiplied by its opacity.
    return half4(result, half(clamp(inside + outsideAlpha, 0.0, 1.0)));
}
"""

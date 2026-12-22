package com.kushal.focusorb.ui.orb

/**
 * The orb's picture, in AGSL: a small program the graphics chip runs once for
 * every pixel, every frame. Given a pixel's position it returns that pixel's colour.
 *
 * In order: find the wobbling outline, pretend the flat disc is a ball, swirl
 * some noise over it for the liquid, raise a lit level inside, then add the
 * rim, the reflection and the glow outside.
 */
internal const val ORB_SHADER = """
uniform float2 size;
uniform float time;
uniform float fill;    // 0..1, how much of the session has passed
uniform float energy;  // 0..1, how alive the orb is
uniform float alarm;   // 0..1, flares when a distraction lands

const half3 DEEP = half3(0.030, 0.075, 0.330);
const half3 BLUE = half3(0.190, 0.410, 1.000);
const half3 PALE = half3(0.760, 0.890, 1.000);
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
    float radius = 0.62 * (1.0 + wobble * (0.014 + 0.030 * energy) + shake * 0.028);
    float d = r / radius;

    half3 glowColor = mix(BLUE, CORAL, half(alarm));
    float glow = exp(-max(d - 1.0, 0.0) * 5.5) * (0.16 + 0.42 * energy + 0.25 * alarm);
    glow *= smoothstep(1.0, 0.72, r);

    float edge = 1.5 / (halfSize * radius);
    float inside = 1.0 - smoothstep(1.0 - edge, 1.0 + edge, d);

    // Height of a ball above this pixel: 1 in the middle, 0 at the rim.
    float z = sqrt(max(0.0, 1.0 - d * d));
    float2 n = uv / radius;
    // Sampling closer together near the rim makes the pattern wrap around.
    float2 q = n / (0.55 + 0.75 * z);

    float t = time * (0.10 + 0.12 * energy);
    float2 warp = float2(flow(q * 1.3 + float2(t, -t * 0.6)), flow(q * 1.3 + float2(5.2 - t * 0.7, 1.3 + t)));
    float f = flow(q * 1.5 + warp * 2.4 + float2(0.0, t));
    float ribbon = smoothstep(0.50, 0.74, f) * (0.45 + 0.55 * z);

    float level = mix(1.06, -1.06, fill);
    float wave = 0.045 * sin(n.x * 4.2 + time * 1.5) + 0.025 * sin(n.x * 7.5 - time * 2.1);
    float lit = smoothstep(-0.05, 0.10, n.y - level - wave) * step(0.001, fill);

    half3 color = mix(DEEP, BLUE, half(smoothstep(0.22, 0.70, f) * 0.85));
    color = mix(color, PALE, half(ribbon * 0.62));
    color *= half(0.62 + 0.28 * energy);
    color += mix(BLUE, PALE, half(0.30 + 0.5 * f)) * half(lit * (0.30 + 0.26 * z));

    // A bright line where the light meets the dark, only while there is a level to show.
    float surface = exp(-abs(n.y - level - wave) * 26.0) * step(0.001, fill) * z;
    color += PALE * half(surface * 0.40);

    float rim = pow(1.0 - z, 2.6);
    color += mix(BLUE, PALE, 0.45) * half(rim * (0.42 + 0.30 * energy));
    color *= half(0.74 + 0.36 * smoothstep(0.9, -0.8, n.y + n.x * 0.35));
    float shine = exp(-dot(n - float2(-0.36, -0.46), n - float2(-0.36, -0.46)) * 15.0);
    color += PALE * half(shine * 0.26);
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

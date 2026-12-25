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

// Cracks in the glass, see GlassCracks. 0 whole, 1 after the first distraction, 2 after the second.
uniform float crack;
uniform float crackSide;   // how many pixels wide the picture of the cracks is
uniform shader cracks;

// The theme. Four colours flow through each other in the liquid; Frost has the same silver four times.
uniform float3 deep;
uniform float3 hueA;
uniform float3 hueB;
uniform float3 hueC;
uniform float3 hueD;
uniform float3 pale;
uniform float3 alert;
uniform float vivid;   // 0 for silver, 1 for a theme whose colours should show even in a resting orb

// Mixes the four colours. Halfway between two colours a plain mix turns grey, so it is squared and
// its colour is strengthened a little. Neither changes a mix of one colour with itself in Frost.
half3 blend(float x, float y) {
    float3 mixed = mix(mix(hueA * hueA, hueB * hueB, x), mix(hueC * hueC, hueD * hueD, x), y);
    mixed = sqrt(mixed);
    float grey = dot(mixed, float3(0.30, 0.55, 0.15));
    return half3(clamp(mix(float3(grey), mixed, 1.0 + 0.15 * vivid), 0.0, 1.0));
}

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

    half3 DEEP = half3(deep);
    half3 CORAL = half3(alert);
    half3 around = blend(0.5 + 0.5 * sin(angle + time * 0.13), 0.5 + 0.5 * cos(angle - time * 0.09));
    half3 glowColor = mix(around, CORAL, half(alarm));
    float glow = exp(-max(d - 1.0, 0.0) * 5.5) * (0.10 + focus * (0.18 + 0.38 * fill) + 0.25 * alarm);
    glow *= smoothstep(1.0, 0.72, r);

    float edge = 1.5 / (halfSize * radius);
    float inside = 1.0 - smoothstep(1.0 - edge, 1.0 + edge, d);

    // Only a paused orb drops below 0.3.
    float awake = mix(0.45, 1.0, smoothstep(0.0, 0.3, energy));
    // Most of the square lies outside the ball. There is only glow there, so skip all the work below.
    if (d > 1.0 + edge) return half4(glowColor * half(glow * awake), half(clamp(glow * awake, 0.0, 1.0)));

    // Height of a ball above this pixel: 1 in the middle, 0 at the rim.
    float z = sqrt(max(0.0, 1.0 - d * d));
    float2 n = uv / radius;
    float2 spot = (n * 0.5 + 0.5) * crackSide;
    half3 broken = crack > 0.0 ? cracks.eval(spot).rgb : half3(0.0);
    // Each loose piece of glass sits at its own slight angle, so the liquid behind it looks shifted.
    float loose = broken.b < 0.5 ? smoothstep(0.35, 0.95, crack) : smoothstep(1.35, 1.95, crack);
    float2 tilt = float2(sin(broken.b * 97.0), cos(broken.b * 61.0)) * loose;

    // Sampling closer together near the rim makes the pattern wrap around.
    // The liquid takes the ball's shape. Its middle gives way, but at the wall it stays put:
    // sliding the whole pattern would look like a ball that turns.
    float2 q = (n + tilt * 0.13 - slosh * 0.85 * z * z) / (0.55 + 0.75 * z);

    float t = time * (0.10 + 0.12 * energy);
    // Churning changes the pattern on the spot. It must not reach the last line, which moves it along.
    float c = t + churn;
    float2 warp = float2(flow(q * 1.3 + float2(c, -c * 0.6)), flow(q * 1.3 + float2(5.2 - c * 0.7, 1.3 + c)));
    float f = flow(q * 1.5 + warp * 2.4 + float2(0.0, t));
    float ribbon = smoothstep(0.50, 0.74, f) * (0.45 + 0.55 * z);
    // The colours follow the same currents as the light, so they swirl together instead of lying in stripes.
    float2 where = smoothstep(float2(0.20), float2(0.80), warp + 0.16 * float2(n.x, n.y));
    half3 FROST = blend(where.x, where.y);
    // Bright liquid is a lighter shade of its own colour, not white.
    half3 PALE = mix(half3(pale), FROST * 0.95 + half3(pale) * 0.34, half(vivid));

    float level = mix(1.05, -1.34, fill);
    float wave = 0.014 * sin(n.x * 4.2 + time * 1.5) + 0.008 * sin(n.x * 7.5 - time * 2.1);
    // A wide, soft edge: it should look like light, not like water in a glass.
    float lit = smoothstep(-0.26, 0.30, n.y - level - wave) * step(0.001, fill);

    half3 color = mix(DEEP, FROST, half(smoothstep(0.22, 0.70, f) * 0.85));
    color = mix(color, PALE, half(ribbon * 0.62));
    color *= half(mix(0.40 + 0.38 * vivid, 0.46 + 0.16 * vivid + 0.42 * lit, focus));
    color += mix(FROST, PALE, half(0.30 + 0.5 * f)) * half(lit * (0.32 + 0.28 * z));

    // Thicker where it has piled up, thinner where it came from.
    color *= half(clamp(1.0 + 1.1 * dot(slosh, n) * (0.4 + 0.6 * z), 0.6, 1.5));

    float rim = pow(1.0 - z, 2.6);
    color += mix(FROST, PALE, 0.45) * half(rim * mix(0.36, 0.30 + 0.56 * lit, focus));
    color *= half(0.74 + 0.36 * smoothstep(0.9, -0.8, n.y + n.x * 0.35));
    // Folds of light and shade, like silk, so a full orb of colour isn't flat.
    color *= half(mix(1.0, 0.50 + 0.75 * smoothstep(0.30, 0.68, f), vivid));
    // Holds back only the brightness of a strong colour. Left alone it would run into white.
    float most = max(float(max(color.r, max(color.g, color.b))), 0.001);
    color *= half(mix(1.0, (1.0 - exp(-1.7 * most)) / most, vivid));
    float shine = exp(-dot(n - float2(-0.36, -0.46), n - float2(-0.36, -0.46)) * 15.0);
    color += half3(pale) * half(shine * 0.26);
    // A thin, uneven edge of light, as if the drop had a skin of glass.
    float facing = smoothstep(-0.5, 1.0, dot(uv / max(r, 0.001), float2(-0.55, -0.83)));
    float skin = smoothstep(0.90, 0.975, d) * (1.0 - smoothstep(0.985, 1.0, d));
    color += half3(pale) * half(skin * (0.04 + 0.17 * facing + 0.22 * lit * focus));
    color = mix(color, CORAL * (color.b * 0.8 + 0.2), half(alarm * 0.92));

    if (crack > 0.0) {
        // Loose pieces catch the light differently, and a damaged orb loses a little of its own.
        color *= half(1.0 - 0.14 * loose + 0.20 * dot(tilt, float2(-0.55, -0.83)));
        float open = smoothstep(broken.g - 0.004, broken.g + 0.03, crack * 0.5);
        // Most of the glass has no crack nearby, and then none of this is needed.
        if (broken.r * open > 0.0) {
            float wide = max(cracks.eval(spot + float2(0.0, crackSide)).r, 0.05);
            float ballPixels = halfSize * radius;
            float away = (1.0 - broken.r) * 0.12;      // from the crack, in ball radii
            float near = clamp(1.0 - away / (0.12 * wide), 0.0, 1.0);
            // Looking a little towards the light tells which side of the crack this is.
            float side = cracks.eval(spot + float2(-0.0055, -0.0085) * crackSide).r - broken.r;
            // Broken edges glint only where they face the light, and that wanders slowly.
            float glint = smoothstep(0.30, 0.75, noise(n * 6.0 + float2(time * 0.10, -time * 0.07)));
            // A crack runs down into the glass. On one side its wall is seen as a faint sheet of light.
            float wall = smoothstep(0.02, 0.12, side) * near;
            color += PALE * half(open * wall * wall * (0.10 + 0.34 * glint));
            float shade = 1.0 - smoothstep(0.0, 1.8 + 0.030 * wide * ballPixels, away * ballPixels);
            color *= half(1.0 - 0.60 * open * smoothstep(0.02, 0.12, -side) * shade);
            // Light from inside gets out through the gap. Hot while the hit is fresh.
            half3 escaping = mix(mix(FROST, half3(pale), 0.45), CORAL, half(alarm * 0.7));
            color += escaping * half(open * near * near * near * (0.05 + 0.16 * lit * focus + 0.55 * alarm));
            // The crack itself is a hair. Towards its tip it gets fainter, but never thinner than a pixel,
            // or it would fall apart into dots.
            float hair = 1.0 - smoothstep(0.10 + 0.005 * wide * ballPixels, 1.15 + 0.007 * wide * ballPixels, away * ballPixels);
            color += half3(pale) * half(open * hair * (0.35 + 0.65 * wide) * (0.12 + 0.88 * glint) * (0.7 + 0.3 * lit) * (1.0 + alarm));
        }
        // Crushed to white grains where it was hit.
        float crushed = (1.0 - smoothstep(0.004, 0.02, broken.b)) * smoothstep(0.0, 0.1, crack);
        if (crushed > 0.0) color = mix(color, half3(pale), half(crushed * (0.12 + 0.75 * smoothstep(0.45, 0.8, noise(n * 46.0)))));
    }

    color *= half(awake);
    glow *= awake;

    float outsideAlpha = glow * (1.0 - inside);
    half3 result = clamp(color, half3(0.0), half3(1.0)) * half(inside) + glowColor * half(outsideAlpha);
    // Android expects colour already multiplied by its opacity.
    return half4(result, half(clamp(inside + outsideAlpha, 0.0, 1.0)));
}
"""

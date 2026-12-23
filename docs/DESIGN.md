# FocusOrb phone design

The rules every phone screen follows. `design-plan.md` holds the research and stages; this file holds the decisions.

**Purpose:** in a few seconds, show how today's focus is going and how last night went. Then get out of the way.

## The idea
Your focus becomes a sky. While you focus, the orb fills with light. When you finish, that light leaves the orb and becomes a star. The star stays.

## What we took from Gentler Streak
It won an Apple Design Award for social impact, not for decoration. What carries over:

| What it does | What FocusOrb does |
|---|---|
| Explains numbers instead of only showing them | Every large number has one plain sentence below it |
| Compares you only with your own past | "Your usual" is the only comparison. No scores, no streaks to lose |
| Treats a low day as normal | An empty sky says "Your sky is clear", never "You missed your goal" |
| Is useful in a short look | Today answers its question without scrolling |

We take the thinking, not the Apple look.

## Android, not Apple
- Material 3 parts and behaviour: navigation bar with a pill indicator, system back, ripples, edge-to-edge.
- No frosted glass, no large collapsing titles, no grouped grey lists with chevrons, no bottom sheets imitating iOS.
- Springs that settle quickly, following Material 3 motion.

## Rules
1. **One bright thing per screen.** The orb, the sky or one chart. Everything else is neutral.
2. **Colour has a job.** The app is Frost: near-black, silver and white, no blue or purple. Coral is the only real colour, and it is only a distraction or a problem to fix.
3. **Colour is never the only signal.** It always comes with a word, a size or a shape.
4. **Motion has a cause.** The orb and the sky are the exceptions: they drift slowly. The screen itself never shifts. When "remove animations" is on, it stands still.
5. **Never pretend.** If data can't be read, say so. Never show it as zero.
6. **Space before boxes.** Rows sit on the background. A surface is used only for something you act on.
7. **Plain words.** No batch IDs, package names or error codes outside sync details.

## Colour
| Name | Value | Use |
|---|---|---|
| Night | `#090B0C` | Background |
| Surface | `#151A1C` | Cards, things to act on |
| SurfaceHigh | `#20282B` | Selected pill, fields |
| Ink | `#EEF3F4` | Main text |
| InkMuted | `#9CA8AC` | Supporting text |
| Line | `#283033` | Rare dividers |
| Starlight | `#DCEDF2` | Selected, links, chart line |
| OrbFrost | `#637982` | Inside the orb |
| OrbDeep | `#0D1215` | Inside the orb |
| Coral | `#FF9A8B` | Distraction, problem to fix |

## Type
Two weights, Regular and Medium. Sizes: 64 countdown, 40 main number, 22 title, 16 body, 14 supporting. Large sizes get slightly tighter letter spacing. Until a typeface is chosen, the phone's own font is used; changing it is one line in `Type.kt`.

## Spacing and shape
8dp grid, 24dp screen edges, 40dp between groups. Corners: 24dp surfaces, 12dp fields, full pills for buttons.

## Components

### Orb
A drop of liquid light, drawn by our own shader. Inspired by React Bits' Signal Orb; no code is copied.

| State | Looks like | Text with it |
|---|---|---|
| Ready | A little smaller, dark, almost no glow | Focus time today |
| Focusing | Bigger. Light rises from the bottom as the session passes, with a soft edge that never looks like water. The glow grows with it | Countdown, "15 of 30 minutes done" |
| Distracted | One quick wobble and a coral flush, then it settles | "2 distractions" |
| Paused | Dimmer, nearly still, keeps its level | "Paused" and time left |

Android 13 and newer use the shader. Older phones get a drawn orb with the same states. It redraws about 60 times a second while focusing and 30 while ready, and stops when the app isn't visible.

### Rolling counter
Each digit is a small wheel. When time drops, only the digits that changed roll, taking the shortest way, so 10:00 to 09:59 rolls down. Each wheel has a fixed width, so nothing shifts sideways. Screen readers get "24 minutes 10 seconds left", not five separate digits.

### How the orb moves
It behaves like a soft skin filled with a thick, heavy liquid (`OrbMotion.kt`).

- It stretches the way you scroll, a third more for up and down, and moves at most 14 dp from its place.
- Each wobble is smaller than the last. A slow scroll only stretches it, a hard flick gives three wobbles.
- The liquid runs to the side you scroll to, gets brighter there and comes back last.
- It never turns. Swirls change on the spot and must not slide around the ball.

### Sky
One sky lies behind Today and Galaxy, so switching tabs never restarts it.

- **Background:** four layers of small stars drift slowly towards you, twinkle, and part around a finger. It follows the "Galaxy" background from React Bits (see `third-party.md`), but each star is calculated and drawn as a small picture, not as a full-screen shader. That is far less work for the phone.
- **Sessions are the stars with rays.** One per completed session. Size shows length: 20, 30, 40 or 60 minutes.
- They look scattered and never lined up. The session ID decides a star's place and a new star works around older ones, so finishing a session doesn't rearrange the sky.
- All of the month fits on one screen. No zoom.
- Tapping a star scrolls down to its session in the list below, opened. The other stars dim until it is there.
- Session stars float slowly, bigger ones further, and swing back when a finger pushes them. Their rays turn a few degrees and each star glints on its own, every 14 to 24 seconds.
- What you collect, so the sky always shows the work behind it:
  - **Stardust:** every focused minute is one speck in the band across the sky.
  - **Star:** a real star, never a ball and never a plus: a heart too bright to have an edge, four long and four shorter rays that are thick at the heart and taper to a point (`StarShader.kt`). The orb's silver flows inside and around them and carries specks of stardust. Longer sessions have thicker rays and richer silver. An opened session shows its star in the same proportions as the sky, so a short one is clearly smaller there too.
  - **Flawless:** 40 minutes or more without a distraction adds an extra set of rays.
- On Today, only today's stars have rays. They keep clear of the orb and the words.
- **Star birth:** if Today is open when a session finishes, the light leaves the orb and travels to its place, with one haptic tick. This is the only celebration in the app.

## Screens, in build order
1. **Today:** sky, orb, countdown or focus time, last night in one line.
2. **Galaxy:** one page. The month's sky fills the screen and all sessions are below it, grouped by day. A session opens in place to show its heart rate. Back, or the Galaxy tab, returns to the sky.
3. **Settings:** permissions, blocked apps, sync.
4. **Sleep:** last night, heart-rate line, 14, 30 and 90 nights. Gets its tab when it is ready, not before.

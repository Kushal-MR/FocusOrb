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
2. **Colour has a job.** Blue is focus. Gold is only a 60-minute star. Coral is only a distraction or a problem to fix.
3. **Colour is never the only signal.** It always comes with a word, a size or a shape.
4. **Motion has a cause.** The orb is the one exception: it moves slowly because it is the live thing. When "remove animations" is on, it stands still.
5. **Never pretend.** If data can't be read, say so. Never show it as zero.
6. **Space before boxes.** Rows sit on the background. A surface is used only for something you act on.
7. **Plain words.** No batch IDs, package names or error codes outside sync details.

## Colour
| Name | Value | Use |
|---|---|---|
| Night | `#080B14` | Background |
| Surface | `#121827` | Navigation bar, things to act on |
| SurfaceHigh | `#1C2438` | Selected pill, fields |
| Ink | `#E9EDF7` | Main text |
| InkMuted | `#9AA5BD` | Supporting text |
| Line | `#232C42` | Rare dividers |
| Starlight | `#A9CCFF` | Focus, selected, links |
| OrbBlue | `#3D74FF` | Inside the orb |
| OrbDeep | `#0E1F6B` | Inside the orb |
| Gold | `#FFE2A0` | 60-minute star only |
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
| Ready | Slow drift, faint glow | Focus time today |
| Focusing | Light rises inside as the session passes, stronger glow, a wave on the surface | Countdown |
| Distracted | One quick wobble and a coral flush, then it settles | "2 distractions" |
| Paused | Dimmer, nearly still, keeps its level | "Paused" and time left |

Android 13 and newer use the shader. Older phones get a drawn orb with the same states. It redraws about 60 times a second while focusing and 30 while ready, and stops when the app isn't visible.

### Rolling counter
Each digit is a small wheel. When time drops, only the digits that changed roll, taking the shortest way, so 10:00 to 09:59 rolls down. Each wheel has a fixed width, so nothing shifts sideways. Screen readers get "24 minutes 10 seconds left", not five separate digits.

### Sky
- One star per completed session. Size shows length: 20, 30, 40 or 60 minutes. Only 60 is gold.
- A star's place comes from its session ID, so it never moves between launches.
- Background specks are much smaller and dimmer than any earned star.
- On Today, stars keep clear of the orb.
- **Star birth:** if the app is open when a session finishes, the light leaves the orb and travels to its place, with one haptic tick. This is the only celebration in the app.

## Screens, in build order
1. **Today:** sky, orb, countdown or focus time, last night in one line.
2. **Focus:** the month's sky, total, what distracted you, sessions.
3. **Settings:** permissions, blocked apps, sync.
4. **Sleep:** last night, heart-rate line, 14, 30 and 90 nights. Gets its tab when it is ready, not before.

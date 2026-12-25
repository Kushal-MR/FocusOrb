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
2. **Colour has a job.** The theme colours the orb, the sky, links and the chart line, and nothing else. Backgrounds and text are the same in every theme. Coral text is only a distraction or a problem to fix.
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
| Coral | `#FF9A8B` | Distraction, problem to fix |

### Themes
Chosen in Settings. All their colours are in `Look.kt`. A theme changes colours only, never a shape, size, movement or word.

| Theme | Colours |
|---|---|
| Frost | Silver, near-black and white. The calm one, and the one the app starts with |
| Aurora | Emerald, sea blue, soft green, a little rose |
| Nebula | Teal, gold and copper, like photographs of real nebulas |
| Opal | Mint, rose, pale gold, peach |
| Dusk | Crimson, orange, plum, gold |

- The colours follow the same currents as the light in the orb, in wide soft blends with dark folds, like silk. No hard patches and no neon.
- Every session's star has one colour of the theme, and the ends of its rays have the next. Its heart is always almost white.
- A distraction always turns the orb red. `LookTest` checks that this red stays far from the theme's own colours.
- Charts use one colour, because a line that changes colour looks as if the colour means something.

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
  - **Star:** the shape of the first galaxy preview: a small round heart, four long rays that start broad and end very fine, four faint ones between them, each star tilted its own way (`StarShader.kt`). What makes it alive: light running out along the rays, a glow that drifts and breathes, and stardust passing through. Never a ball or a plus. Longer sessions have stronger rays and more dust. An opened session shows its star in the same proportions as the sky, so a short one is clearly smaller there too.
  - **Flawless:** 40 minutes or more without a distraction makes the rays between the long ones clearer and longer.
- On Today, only today's stars have rays. They keep clear of the orb and the words.
- **Star birth:** if Today is open when a session finishes, the light leaves the orb and travels to its place, with one haptic tick. This is the only celebration in the app.

## Watch
The orb, its movement, the themes and the rolling digits are the same code as on the phone (`android/shared`), so they can't drift apart. Only the layout differs (`OrbScreen.kt`):

- The orb sits a little above the middle, on true black. Under it is one thing to read: the chosen minutes before a session, the countdown during one.
- A finger on the screen moves the liquid, as on the phone.
- About 30 frames a second, and 60 only under a finger or while something happens. The liquid is painted at 70% size and stretched, which looks the same and halves the work.
- **A distraction cracks the glass** (`GlassCracks.kt`). A white spark where it was hit, the cracks run out in two jumps together with the two jolts on the wrist, the ball jolts away and flushes red, then the cracks cool down to hair-thin lines. The second distraction opens the rest of the same cracks. Every session breaks differently.
  - Drawn inside the orb's shader, never on top of it: cracks follow the ball's curve and its wobble, light leaks out, and each loose piece shifts the liquid behind it a little.
  - All pieces are laid out from the start, so the orb breaks along the lines already seen.
- **The third distraction breaks the orb** (`GlassBreak.kt`, `BrokenOrb.kt`). It flushes red, holds still for a moment, then bursts. Each piece keeps its part of the orb's last picture and tumbles away, catching the light. The light that was inside rises and goes out. It should feel like a quiet loss, not like fireworks. A tap brings a new orb.
- **Words after an ending are written by dust** (`Dust.kt`, `DustWords.kt`). The pieces fall, then for a moment there is only dust. It drifts together and settles along the letters, which light up behind it: "Focus lost" and the minutes that did go well. Never let such words simply fade in.
- **A finished session becomes a star** (`StarBirth.kt`). The orb draws all its light into one point, holds its breath, and a star lights up. The dust from the flash writes "20 min focused". It is the same star the phone shows for this session, because both get its shape from the session's ID (`SessionId.kt`, `StarShader.kt`). The longer the session, the larger the star. The vibration (`Feel.birth`) follows the times in `Birth`.
- **The time picker** (`RingPicker.kt`) is a ring at the edge of the screen: 5 to 60 minutes, in steps of 5. Once around is an hour, like a clock. The owner set the limit there because the star doesn't grow after 60. Reached with a swipe or a tap on the minutes under the orb. The owner chose this over a wheel and a list.
  - The star in the middle is as large as the one the session will earn. 20, 30, 40 and 60 minutes have a mark and a stronger tick.
  - Moving along the ring turns it, and moving straight in from the edge goes back. Turning past 60 stops there; it never jumps to nothing.
  - The choice is remembered. The first one is 20 minutes. Each star keeps its exact minutes (`StarStorage`).
  - The orb behind it stands still, so only one thing is drawn at a time.
- **The theme choice** (`ThemePicker.kt`) works like changing a watch face: hold the orb before a session, swipe, and what is in the middle is chosen. During a session, holding still gives up.
  - The orb steps back to make room and returns to exactly the same place, with the same liquid (`OrbTouch.time`). So it is one orb, not two screens.
  - Swiping makes the liquid lag behind its glass. Two orbs in view take turns repainting, which keeps 60 frames a second.
  - Watch and phone each remember their own theme.
- **The vibrations** (`Feel.kt`) are one language: rising is a beginning, falling is an end, hard and uneven is glass, soft never asks for attention.
  - Never use `performHapticFeedback` or Android's ready-made effects on the watch. The OnePlus Watch 2R has none and silently ignores most of them, so every beat is written out with its own length and strength.
  - Start rises, pause falls, giving up fades away. Every ten minutes there is one slow, soft breath.
  - The first distraction is two jolts, the second is harder and keeps trembling, the third is the hit, the burst and the pieces.
  - The end has two parts. If nobody is looking, three rising buzzes say that the time is over. The star's own rhythm plays when the star is actually on the screen, and it lands harder after a longer session.
  - What belongs to the timer is sent as an alarm, or Android would drop it while another app is open.
  - The countdown sleeps with the watch, so an alarm wakes it for the end and for every ten minutes (`FocusViewModel`).
- **The galaxy** (`WatchSky.kt`) is one sky for each month, with the phone's stars, band of dust (one grain per focused minute) and small stars. The only button is a small cross to leave, which the owner asked for because the swipe was hard.
  - The sky lies on a globe (`Globe.kt`): what is in front is large, and it shrinks and rolls out of sight at the edge. A finger turns it, it glides on when let go, and it pushes the stars apart as well. The owner asked for this back from the first version. On the phone the sky stays still.
  - A tap on a star turns it to the front, shows its minutes and when it was earned, and dims the rest. A quick flick straight down or up goes to an older or newer month. A swipe from the left edge also leaves.
  - The words step aside while the sky moves.
  - The way in is a button that says "Galaxy" (`GalaxyButton.kt`). A plain star was not clear enough, and a tiny drawn galaxy looked childish.
  - After a session the new star flies from where it was born to its own place, and the sky appears around it.
  - Stars collected before the watch kept their date are under "Earlier", at most 30 in one sky. The old list of stars is still written exactly as before (`StarStorage`), because it exists nowhere else.
  - Each star is a layer of its own that only moves. The stars take turns at being painted again, a few in every frame.
- **Draw many small things in one call** (`Sparks.kt`, `GlassPainter`). On the watch, one call per piece made up to a quarter of the frames late.
- With the wrist down (if always-on is turned on): a thin ring that closes as time passes, and minutes only, because the screen then refreshes about once a minute.

## Screens, in build order
1. **Today:** sky, orb, countdown or focus time, last night in one line.
2. **Galaxy:** one page. The month's sky fills the screen and all sessions are below it, grouped by day. A session opens in place to show its heart rate. Back, or the Galaxy tab, returns to the sky.
3. **Settings:** permissions, blocked apps, sync.
4. **Sleep:** last night, heart-rate line, 14, 30 and 90 nights. Gets its tab when it is ready, not before.

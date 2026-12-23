# FocusOrb redesign plan

Status, 2026-12-20: D1, D3 and D4 are done. D2 was skipped: the owner asked to go straight to building. Today, Focus and Settings are built with the orb, counter and sky. Next: the Sleep screen. Decisions are in `DESIGN.md`. Each item marked **Decide** needs the owner's choice.

## The idea
**Your focus becomes a sky.** On the watch, every finished session already turns into a star in a galaxy. That is the one thing in this project nobody else has, and the phone app doesn't show it at all. The redesign brings the sky to the phone and keeps everything around it quiet.

The app answers two questions in a few seconds: *How did I sleep?* and *How is my focus today?*

## What makes it look unfinished today
| Problem | Where |
|---|---|
| Three unrelated looks: purple-red ring icon, cyan buttons on the phone, blue and gold stars on the watch | icon, phone, watch |
| No chosen typeface, only the phone's default | `ui/theme/Type.kt` |
| Purple and pink colours left over from the project template | `ui/theme/Color.kt` |
| The server address and token form sits near the top of the home screen | `SyncSection` |
| Every block is the same grey card, so nothing looks more important than anything else | phone dashboard |
| Technical text shown to the user: package names, batch IDs, "backfill" | app picker, sync section |

CueSeek looks polished mainly because it has written rules (`docs/DESIGN.md` in that repo). FocusOrb needs its own.

## One app, no separate website
- All graphs go in the phone app. The page on the HP stays as a simple backup view and gets no more work.
- **The graphs must not depend on the HP, because it is usually off.** Sleep and heart rate are read from Health Connect on the phone, and focus sessions from the app's own database. The HP is the long-term archive and the source for ML.
- ML results will be calculated elsewhere, sent to the phone once, and kept there.
- OnePlus Health stays. It owns the watch connection. FocusOrb adds what it doesn't do: focus, habits, and how they relate to sleep.

## Screens
Three tabs, plus settings behind an icon.

```
TODAY                     SLEEP                     FOCUS
+--------------------+    +--------------------+    +--------------------+
|              (gear)|    | Last night         |    | December           |
|     today's sky    |    | 7 h 14 min         |    |   the month's sky  |
|    orb + stars     |    | 00:27 -> 07:41     |    |   1 star = 1       |
|                    |    | [heart-rate line]  |    |   session          |
| 1 h 20 min focused |    |                    |    | 14 h 20 min        |
|                    |    | 14 nights  30  90  |    |                    |
| Slept 7 h 14 min > |    | [bed/wake bars]    |    | Sessions         > |
| 2 distractions   > |    | Average, regularity|    | What distracts you |
+--------------------+    +--------------------+    +--------------------+
```

| Screen | Main thing | Also there |
|---|---|---|
| Today | The sky: the orb, plus one star per session today. During a session, the orb and remaining time | Focus time, last night, distractions. Water later, with NFC |
| Sleep | Last night's length, then its heart-rate line | 14/30/90 nights, average, how regular bedtime is, naps. Sleep stages later, with ML |
| Focus | The month's sky. Tap a star to see that session | Session list, which apps distract you, blocked apps |
| Settings | Permissions, blocked apps, sync | Sync is one plain line, such as "Up to date" or "Waiting for your server: 320 readings". Address and token are one level deeper |

Every screen also needs its empty, loading, error and "no permission" version designed. Skipping those is a common reason apps feel unfinished.

## Rules
1. **One bright thing per screen.** The sky or the main chart has colour. Everything else is neutral.
2. **Colour means something.** Star blue for focus, gold only for the longest sessions, red only for a shattered one. Never decoration.
3. **Motion has a cause.** A star appears because a session finished. Nothing moves just to look busy.
4. **Numbers are the heroes.** One large number per screen, with digits of equal width so they don't jump.
5. **Plain words.** "Waiting for your server", not "parked batch".
6. **Spacing before boxes.** Group with space first, a surface second, a line last.

### Starting point for the look
- **Background:** very dark blue, not pure black. Dark theme first, because the sky needs it.
- **Typeface (Decide):** one family for everything. Candidates: [Hanken Grotesk](https://fonts.google.com/specimen/Hanken+Grotesk), [Instrument Sans](https://fonts.google.com/specimen/Instrument+Sans), [Geist](https://fonts.google.com/specimen/Geist). Check for equal-width digits before choosing.
- **Icon:** replace the neon ring with the orb and star from the watch.

### Avoid
Purple gradients, glass cards everywhere, glowing borders, emoji as icons, sparkle effects on text, and a different animation on every element. These are the usual signs of a generated interface.

## References and what to take from each
The components on React Bits, 21st.dev and anime.js are for websites, so their code can't be pasted into a Kotlin app. We take the idea and build it in Jetpack Compose.

### Look at these first
| Link | Look for | Where it would go |
|---|---|---|
| [React Bits: Signal Orb](https://reactbits.dev/micro/signal-orb) | Press Idle, Listening and Thinking. One orb, several clear states | The orb: ready, focusing, cracked |
| [React Bits: Galaxy](https://reactbits.dev/backgrounds/galaxy) | Depth from small and faint stars. Ours would be nearly still | The sky on Today and Focus |
| [React Bits: Counter](https://reactbits.dev/components/counter) | Digits roll to a new value | Focus time, countdown |
| [React Bits: Elastic Slider](https://reactbits.dev/components/elastic-slider) | Stretches slightly when pulled too far | Session length setting |
| [Linear: A calmer interface](https://linear.app/now/behind-the-latest-design-refresh) | The sections on attention and structure | Rules 1 and 6 |
| [Linear: How we redesigned the UI](https://linear.app/now/how-we-redesigned-the-linear-ui) | The order they worked in, and a theme built from 3 values | Our process |
| [Apple: Behind the design of Gentler Streak](https://developer.apple.com/news/?id=3m0ht22s) | Health data that feels kind and compares you only with yourself | Wording on Sleep and Today |
| [CueSeek](https://cueseek.vercel.app/) | Its own rules document | The standard to match |

### The rest of the list
| Site | Use |
|---|---|
| [21st.dev charts](https://21st.dev/community/components/s/chart), [cards](https://21st.dev/community/components/s/card), [numbers](https://21st.dev/community/components/s/number), [empty states](https://21st.dev/community/components/s/empty-state) | Browse for layout ideas. Quality varies because anyone can publish |
| [anime.js](https://animejs.com/) and its [easings](https://animejs.com/documentation/easings) and [SVG drawing](https://animejs.com/documentation/svg) | Learn how timing changes the feel. A chart line drawing itself once is the idea to take |
| [ClickUp](https://clickup.com/) | Little to take. It is a dense office tool, the opposite of this app |
| [Miro](https://miro.com/) | One idea: moving around a large canvas, for a full-year sky |
| [Mobbin](https://mobbin.com/) | Screens from real apps. Better than website galleries for this project. Search sleep and focus apps |

### To learn the craft
- [7 practical animation tips](https://emilkowal.ski/ui/7-practical-animation-tips) and [Great animations](https://emilkowal.ski/ui/great-animations)
- [Invisible details of interaction design](https://rauno.me/craft/interaction-design)
- [Refactoring UI](https://refactoringui.com/) (paid book)

### How it gets built on Android
| Need | Tool |
|---|---|
| Sky and charts | [Compose drawing](https://developer.android.com/develop/ui/compose/graphics/draw/overview), which the watch app already uses. Our charts are few and unusual, so drawing them avoids a generic library look. [Vico](https://github.com/patrykandpatrick/vico) is the fallback |
| Orb surface | [AGSL shaders](https://developer.android.com/develop/ui/views/graphics/agsl/using-agsl), Android 13 and newer, with a simpler drawn orb for older phones. Try ideas in the [shader playground](https://shaders.skia.org/) |
| Movement | [Compose animation](https://developer.android.com/develop/ui/compose/animation/introduction) and [shared elements](https://developer.android.com/develop/ui/compose/animation/shared-elements), so a tapped star grows into its session |
| Touch feel | [Haptics principles](https://developer.android.com/develop/ui/views/haptics/haptics-principles) |
| Standards | [Android mobile design](https://developer.android.com/design/ui/mobile), [Material 3 Expressive](https://m3.material.io/blog/building-with-m3-expressive) |
| Home screen widget, later | [Glance](https://developer.android.com/develop/ui/compose/glance) |

## Stages
| Stage | Result | Who |
|---|---|---|
| D1. References | 3 to 5 things you like, and why | Owner |
| D2. Mockups | Pictures of Today, Sleep and Focus in two styles; pick one | Claude, owner decides |
| D3. Rules | `docs/DESIGN.md` with colours, type, spacing, motion | Claude |
| D4. Data for the screens | Nights, heart rate and focus totals available on the phone with the HP off; night rule matches the backend, with tests | Codex, Claude checks |
| D5. Build the screens | Today, Sleep, Focus, Settings, without decoration | Claude |
| D6. Motion and touch | Orb states, star birth, rolling numbers, haptics | Claude |
| D7. Checks | Real phone, large text, contrast, reduced motion, empty and error states, smooth scrolling | Codex writes tests, Claude and owner review |
| D8. Release | New icon, matching watch colours, README screenshots | Claude |
| Later | A one-page project site like CueSeek's. This is where React Bits and anime.js can be used directly | Claude |

D4 doesn't depend on how the app looks, so it can run alongside D1 and D2. ML starts separately around 23 December. NFC waits for the tags.

## The same process for any project
1. Write one sentence saying what it is for and who uses it.
2. Collect a few references and write down *why* each one works.
3. Find the one idea that belongs only to this project.
4. Design with real data, including empty and error screens.
5. Write the rules down before building.
6. Build it plain. If it doesn't look good without animation, animation won't save it.
7. Add motion last.
8. Use it daily for a week and fix what annoys you.

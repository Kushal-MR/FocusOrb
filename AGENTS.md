# AGENTS.md — context for AI coding agents (Codex, Claude, Gemini)

## What this project is
FocusOrb started as a Wear OS focus timer + phone "shield" that detects distracting apps.
It is growing into a **self-hosted focus, habits & sleep system**:

1. Phone app reads sleep sessions + heart rate from **Android Health Connect** (written there by OHealth from a OnePlus Watch 2R).
2. Habits are logged by **NFC tag taps** (water bottle, desk → start/stop focus session).
3. Everything uploads to a **Spring Boot (Java) + PostgreSQL** backend — the permanent archive.
4. A plain HTML/CSS/JS **dashboard**, and **Python ML**: sleep-stage estimation from heart rate only, plus habit ↔ sleep correlations.

The owner is a 2nd-year CSE student building this to **learn** (Spring Boot, SQL, Android, ML from scratch) and as a resume project. Explain the *why* behind changes; prefer clear, idiomatic code over clever code.

## Repository layout
| Path | What | Build |
|---|---|---|
| `android/` | Gradle root for all Android code | `cd android && ./gradlew assembleDebug` |
| `android/watch` | Wear OS app (Kotlin, Compose for Wear) | |
| `android/phone` | Phone app (Kotlin, Compose M3): focus shield; Health Connect sync, NFC and upload queue go HERE | |
| `android/shared` | What phone and watch must draw the same: the liquid orb, its movement, the rolling digits, the themes | `./gradlew :shared:testDebugUnitTest` |
| `android/spike-healthconnect` | Milestone 0 throwaway spike, applicationId `com.kushal.focusorb.spike` | `./gradlew :spike-healthconnect:testDebugUnitTest` |
| `backend/` | Spring Boot, Java, Postgres, Flyway — schema V1 + ingestion API done | `cd backend && ./gradlew test` (needs Docker) |
| `dashboard/` | One plain web page served by the backend. Kept as a backup view; no more work planned. Graphs go in the phone app (`docs/design-plan.md`) | |
| `ml/` | dataset notes only | |
| `testdata/` | Example nights that both the backend and phone tests must agree on | |
| `docs/architecture.md` | data flow + design decisions — **read before proposing designs** | |
| `tools/apply_icons.py` | regenerates launcher icons | |

## Decisions already made (don't relitigate without a strong reason)
- **One phone app.** Wearable Data Layer needs the same applicationId (`com.kushal.focusorb`) + signing key on watch and phone, so new phone features go in `android/phone`, never a second app.
- **Backend:** Java Spring Boot, PostgreSQL on a home Linux laptop (systemd, no Docker there; Docker for dev/tests), off most of the time, reached from the phone over Tailscale. Data access with `JdbcClient` + handwritten SQL (not JPA). Flyway migrations. Testcontainers tests. GitHub Actions CI.
- **Idempotency:** NFC taps and focus sessions are immutable events with client UUIDs + `ON CONFLICT DO NOTHING`. One exception: a session the phone guessed as `expired` or `unfinished` is replaced by the watch's real outcome. Focus sessions are uploaded only once finished. Health Connect records are mutable/deletable → key on HC `metadata.id`, **upsert only if newer** (`lastModifiedTime`), soft delete. A deleted record comes back only as a version newer than its deletion, because OHealth reuses IDs.
- **Raw vs derived:** raw tables written only by ingestion; cleaned/merged nights, nap separation and ML predictions (with `model_version`) live in recomputable derived tables.
- **Time:** store `timestamptz` + the source zone offset; "which night" is decided in local time.
- **Offline-first phone:** Room queue → WorkManager upload with backoff; Health Connect changes tokens expire (~30 days) → recover by re-reading a window.
- **ML honesty:** train on a public PSG dataset (Walch et al.) with HR resampled to 2 min, no motion; leave-one-subject-out CV; OHealth's on-screen stages are agreement, not ground truth.
- **Graphs live in the phone app and must work with the server off.** Sleep and heart rate come from Health Connect on the phone, focus sessions from Room.

## Known data facts
OHealth writes: sleep sessions (start/end only, **no stages**), heart rate every ~2 min (~700/day, ~240/night), daily resting HR. One night can split into several sessions; naps are separate sessions.

## Roadmap
See `docs/roadmap.md` for what is done, what is next and in which order. Read `docs/security.md` before changing anything about tokens, uploads, backups or the deploy scripts.

## Rules for agents
- **Never run git commit/push or add any AI co-author / "Generated with" lines.** The owner makes all commits under his own account.
- Don't modify `android/watch` or `android/phone` behaviour unless the task says so — they are shipped apps.
- Kotlin: Android Gradle Plugin 9 (built-in Kotlin), version catalog in `android/gradle/libs.versions.toml`; add dependencies there, not inline.
- To judge the design, use the demo apps: `./gradlew :phone:assembleDemo` or `:watch:assembleDemo`. They install beside the real one with made-up sessions and no internet access. Never put fake sessions into the real app, because they would upload to the archive.
- Keep pure logic separate from Android/framework code so it can be unit-tested on the JVM (see `NightReport.kt` vs `HealthReader.kt`).
- When reviewing, rank findings by severity and say what would actually break; skip style nits unless asked.

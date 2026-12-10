# Milestone 0 — Health Connect feasibility spike: results

**Verdict: PASS.** OHealth's Health Connect data is good enough to build on, and it arrives without opening OHealth.

- **Setup:** OnePlus CPH2707, Android 16, OnePlus Watch 2R → OHealth (`com.heytap.health.international`) → Health Connect.
- **Spike app:** `android/spike-healthconnect`, a WorkManager job scheduled for 09:30 daily.
- **Period:** 2026-11-28 → 2026-12-10. That's 12 nights, 13 background runs and 1 manual run.

## Pass criteria
| Criterion | Target | Result |
|---|---|---|
| Heart-rate samples during sleep | ≥ 150 / night | **167 – 253** (every night) |
| Largest gap during sleep | ≤ 15 min | **3.3 – 6.7 min**, zero gaps > 15 min on any night |
| History depth | months | **back to 2025-09-26** (14 months) with `READ_HEALTH_DATA_HISTORY` |
| Arrives in background | most mornings | **11 of 13** runs: sleep was written before OHealth was opened at all. The other 2 (12-08, 12-09) had OHealth opened first, so they prove nothing either way. |

## Findings that change the design
1. **One heart-rate record = one sample.** OHealth writes a separate Health Connect record per reading, roughly 500–730 a day. Each has its own `metadata.id`, so every reading is an individual upsert.
2. **Huge bursts happen.** On 2026-12-06 the Changes API reported **13,040** heart-rate upserts in one day: OHealth re-wrote about 19 days of history. The phone must therefore **split uploads into bounded batches** (e.g. ≤ 1,000 items), and the server's newer-wins rule must make rewrites with an unchanged `lastModified` cheap no-ops.
3. **Sleep sessions are rewritten 2–4 times per day** even when there was only one night. OHealth updates the same record repeatedly, which confirms the "mutable source → upsert if newer" design.
4. **Data lands 2–36 min after waking** (median ~18 min), measured as session end → `lastModifiedTime`.
5. **Split nights are rare:** 1 of 12 nights (12-06, a 38-min wake-up). Naps never fell inside the 18:00–14:00 window.
6. **Zero deletions** in 12 days. Tombstones stay in the design, but they're a rare path.
7. **No sleep stages, ever** (`stages = 0` on every session). The heart-rate-only ML plan stands.
8. **Resting HR was never present at 09:30.** No resting record fell inside any night window. OHealth most likely writes it later in the day, so sync must not treat a day as "complete" in the morning. Not yet verified when exactly it lands.
9. **WorkManager ran the job twice in the same minute** on 12-03. The changes-token mutex worked: the second run saw 0 changes. That's real proof that background jobs repeat, so server-side idempotency is required, not theoretical.
10. Schedule drift: 09:32 → 09:50 over 12 days (~1.5 min/day). That's fine for sync.
11. Zone offset was always `+05:30`, and OHealth was the only data source (no second app writing heart rate).

## Not tested
- Watch-side NFC (waiting for tags).
- Behaviour after a changes token expires (it never got near 30 days).

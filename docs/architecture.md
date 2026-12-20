# Architecture

## Data flow

```
OnePlus Watch 2R ──► OHealth ──► Health Connect ──┐
                                                  ├──► phone app ──► Spring Boot API ──► PostgreSQL ──► dashboard
NFC tags (bottle, desk) ──► phone app ────────────┘    (Room queue,     (ingestion,        (raw archive  └──► ML jobs
FocusOrb watch app ◄──Data Layer──► phone app            WorkManager)     idempotency)       + derived)
```

| Part | Folder | Language |
|---|---|---|
| Wear OS focus timer | `android/watch` | Kotlin |
| Phone app: focus shield, Health Connect sync, NFC, upload queue | `android/phone` | Kotlin |
| Ingestion + read API | `backend/` | Java (Spring Boot) |
| Web UI | `dashboard/` | HTML/CSS/JS |
| Sleep-stage model, habit insights | `ml/` | Python |

## Key decisions

**One phone app, not two.** The Wearable Data Layer only connects apps with the same application ID and signing key, so all new phone features live in the existing `android/phone` app.

**The server is the permanent archive.** Health Connect only gives a new app ~30 days of history without an extra permission, and its change tokens expire after ~30 days. The phone syncs incrementally. When a token expires it re-reads a time window, which is harmless because writes are idempotent.

**Two kinds of idempotency.**
- Events the system creates (NFC taps, focus sessions) are immutable and carry a client-generated UUID → insert once, ignore duplicates.
- Health Connect records can be edited or deleted by OHealth → keyed on the Health Connect record ID, updated only if the incoming version is newer, deletions recorded as soft deletes.

**Raw vs derived data.** Raw tables are only ever written by ingestion. Merged nights, nap separation, the date a night belongs to, and model predictions (tagged with a model version) live in derived tables that can be dropped and rebuilt when a rule changes.

**Time.** Instants are stored as `timestamptz` alongside the device's zone offset; "which night" is decided in local time.

**Hosting.** A home Linux laptop running Postgres and the server as systemd services, reachable from the phone over Tailscale. It is off most of the time: the phone's queue holds data until it is on, and checks for it every hour.

## Known data facts
- OHealth writes sleep sessions (start/end only, no stages), heart rate every ~2 min (~700 readings/day), and daily resting heart rate.
- One night can be split into several sessions by brief wake-ups; naps appear as separate sessions.

# Milestone 3 phone sync — review draft

## Room outbox

Room holds unsent work while the home PC or Tailscale is offline. Committing each source change alongside its queue entry lets collection continue independently of delivery.

| Entity | Keys, fields and lookup |
|---|---|
| `outbox_item` | Increasing integer `seq` primary key, item type, payload, nullable `batch_id` foreign key. Index `(batch_id, seq)` finds unassigned items in insertion order. |
| `upload_batch` | UUID `batch_id` primary key, immutable body BLOB, state (ready/parked), creation time, last error. Index `(state, created_at)`. |
| `hc_cursor` | Record type primary key, changes token, phase (backfill/recovery/incremental), fixed scan bounds and next page token. |
| `focus_session` | UUID primary key, unique watch start ID, start/end instants, start offset, planned minutes, outcome, total and per-package distractions, started-by. Index start time for history. |

In one Room transaction select the oldest 1–1,000 unassigned items, generate a batch UUID, encode the complete JSON envelope (`batchId`, typed items) once as UTF-8, insert its bytes and assign its items. Commit **before HTTP**. Send that BLOB directly to `POST /api/v1/batches` with `Authorization: Bearer <device token>`. After a timeout, restart or app upgrade, resend the stored bytes and UUID. On accepted or duplicate success, delete items and batch together.

## Health Connect collection

1. Check availability and grants for sleep, heart rate and resting HR. Require `READ_HEALTH_DATA_HISTORY` for backfill and background-read permission for worker reads. Show missing grants in setup and retain the checkpoint.
2. For each type, acquire its own changes token **before** scanning. Persist it and the scan bounds from local midnight 2025-09-26 to now. Page through raw records, committing each page's items and next page position together. After the last page, switch to incremental mode in that transaction. Drain the saved token to catch edits made during the scan.
3. Follow `hasMore`, transactionally enqueueing each changes page and saving `nextChangesToken`. Preserve HC ID, origin, modification instant, source offsets, sleep intervals/stages and every sample within its HR record. A deletion carries only an ID, so take its type from the cursor and enqueue a tombstone with observation time. Poll resting HR throughout the day, including changes dated earlier.
4. On expiry, capture a fresh token first and rescan the affected type over the previous 30 days. With the final page, enqueue one `sync_gap` containing type and actual scan bounds. Resume from the fresh token. Missing records cannot prove deletion. The spike's 13,040 HR upserts fit into 14 uploads at the item limit.

## WorkManager delivery

Unique periodic `hc-collect` (every six hours, offline-capable) and `outbox-sweep` (same cadence) use KEEP. After collection, session closure or a future NFC tap commits, enqueue unique one-shot `outbox-send` with KEEP and CONNECTED. Expedite tap-triggered requests with ordinary-work fallback on quota exhaustion. The sweep schedules the same sender, covering a crash between commit and scheduling.

| Result | Sender action |
|---|---|
| Network failure, timeout, 5xx | Keep frozen batch ready. Return retry with exponential backoff starting at 30 seconds. |
| 401 | Park batch, pause sending, prompt for a valid credential for the same device. Resume original bytes after correction. |
| 400 / 409 | Park intact, show batch ID and validation error / identity or content conflict. Continue other ready batches. Owner reviews before repair. |

## Focus history cutover

Gate every history reader and writer on one import. Decode up to 100 entries from `focusorb_history/entries`. In one Room transaction assign stable UUIDs, copy counts and watch start milliseconds, and set a migration marker. Preserve the original JSON on failure and report decode errors. Route subsequent history operations through Room.

Map COMPLETED/SHATTERED/CANCELLED/EXPIRED/UNFINISHED to their lowercase backend equivalents. Null outcome covers running and paused sessions. Resume reuses the UUID. Starting another session closes the abandoned one as unfinished. Capture offset at start and end time at closure. Atomically close once and enqueue the final watch-origin snapshot. Count distractions only while open. Imported entries lacking required timestamps or offsets stay local.

## Implementation and checks

Under `android/phone`, use `com.kushal.focusorb.sync.core` for pure Kotlin mapping, chunking and retry decisions. JVM-test 1,000/1,001/13,040 items, typed deletes and all outcomes. Android packages `sync.db`, `sync.health`, `sync.work` and `sync.http` own Room/import, HC, scheduling and transport. Instrument crash/restart at page commit and after server acceptance, compare replay bytes, repeat migration, race pause/resume/close, and simulate expiry and late resting HR.

## Owner review

- Accept 30-day recovery coverage? Older rewrites and missed deletions can escape recovery.
- Keep incomplete legacy metadata local permanently?

**Summary**  
Checkpoint HC pages with their queued records.  
Freeze each batch before sending and replay its bytes until acknowledged.  
Upload focus sessions once their final fields are known.

## Decisions (Kushal + Claude, 2026-12-10)
1. **Token-expiry recovery re-reads from the last successful sync, minus a 2-day margin**, not a fixed 30 days. A fixed window loses data whenever the phone went more than 30 days without syncing. The phone stores the time of its last successful sync for each record type.
2. **Legacy `SessionHistoryStore` sessions are not migrated or uploaded.** They were mostly test sessions; the new Room history starts empty.

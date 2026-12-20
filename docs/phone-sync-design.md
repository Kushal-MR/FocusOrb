# Milestone 3 phone sync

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

## Corrections before implementation (Claude, 2026-12-19)
Where these disagree with the draft above, **these win**.

1. **Cap batches by bytes as well as items.** Android reads Room rows through a ~2 MB `CursorWindow`, so a larger BLOB can be written but never read back, and the batch is stuck forever. A batch closes at 1,000 items **or** 1 MiB of JSON. HR items also obey the API's sample caps. One item that alone exceeds 1 MiB stores its body in a file, or is split if the API allows it; OHealth's one-sample records never get near this.
2. **Never mix health items with our own events in one batch.** The server rejects a batch as a whole, so one bad focus session would otherwise block up to 999 valid heart-rate readings. Each item has a `lane` (`health` / `event`), and a batch takes items from one lane only.
3. **The sender is enqueued with `APPEND_OR_REPLACE`, not `KEEP`.** With `KEEP`, work queued while the sender is finishing its last check is dropped, and the new items wait up to six hours for the sweep. Appending always runs once more.
4. **Backfill walks time windows, not saved page tokens.** The cursor stores "backfilled up to T", and each step reads one 7-day window completely and commits its items with the new T in one transaction. Nothing guarantees that a Health Connect page token survives a process restart. A repeated window is harmless because the server is newer-wins.
5. **Backfill has back-pressure.** 14 months is about 300,000 readings, far too much to queue while the PC is off. Collection pauses when more than 20,000 items are pending and resumes after the sender drains them. It starts from the oldest record Health Connect returns, not a hardcoded date.
6. **Sync state is excluded from Android backup.** The phone app has `allowBackup="true"`. Restoring an old outbox, cursor or device token onto a new phone would replay stale positions. The sync database and credential preferences are excluded from both cloud backup and device transfer.
7. **The connection is HTTPS.** Android blocks plain HTTP by default, and that stays true in release builds. `tailscale serve` gives the PC a real certificate. Debug builds additionally allow `http://localhost`, for testing over USB with `adb reverse`.
8. **The device token is encrypted at rest** with an Android Keystore AES-GCM key and is never logged.
9. **Timestamps are truncated to microseconds** before encoding, because the API rejects anything finer.
10. **Focus session UUIDs are derived from the watch's session ID** (`UUID.nameUUIDFromBytes("focusorb:watch-session:<id>")`), so a duplicate "started" message cannot create a second session. Sessions with `plannedMinutes <= 0` (very old watch builds) stay local, because the API requires a positive length.
11. **400, 409, 413 and 415 park the batch; 401 pauses the sender.** Everything else retries, including 404 and redirects: those mean a wrong address, and parking would set aside the whole queue one batch at a time.
12. **Sleep nights are computed on read for now**, by a pure Java rule in the backend. A stored `sleep_night` table arrives when ML needs to join against it. Fourteen nights are cheap to compute, and a stored table would need invalidating every time OHealth rewrites a session.

### Night rule (backend)
- Use live sleep sessions only. Sessions less than 90 minutes apart form one block; the spike saw one 38-minute split.
- A block belongs to the **local date it ends on**, using the session's own end offset.
- For each date, the longest block of at least 3 hours is the night. Every other block is a nap.
- `asleepMinutes` is the merged session time. `inBedMinutes` is the block's start to its end.

## First real run (2026-12-20)
OnePlus CPH2707 to the PC over USB (`adb reverse`). The whole history arrived: 236,359 heart-rate records (304,744 samples), 598 sleep sessions and 404 resting readings. The link was cut mid-upload; the app showed the error, then finished by itself with nothing pending or parked.

For ML: 3,249 timestamps have more than one heart-rate reading, and 2,825 of those disagree on bpm. All are from before 2026-11-05. The raw archive keeps every reading, so the derived layer must pick one or average them.

## Live on the home server (2026-12-20)
The history was moved to the home laptop with a database backup, and the phone now uploads there over Tailscale. A focus session cancelled on the watch was on the server 1.4 seconds later. The phone's retry delay no longer grows to five hours: it gives up after a few quick tries and checks again every hour, because the server is off most of the time.

# Batch ingestion API

The phone sends `POST /api/v1/batches` with `Content-Type: application/json` and `Authorization: Bearer <device token>`. The batch UUID belongs to the phone's upload queue. Save both the UUID and the serialized request bytes before the first attempt so the same upload can be retried after a timeout.

## Request

A batch contains 1 through 1,000 items, inclusive. Split larger uploads at item boundaries. An HR record and all its samples form **one** item. Each HR item accepts up to 10,000 samples, with at most 50,000 across the batch. The serialized body may contain up to 2 MiB (2,097,152 bytes) by default, and at most 400,000 JSON tokens. Configure this with `focusorb.ingest.max-body-bytes`. The server enforces the byte limit before parsing JSON, including for chunked uploads. Each item's `type` selects its fields. This example includes all seven types.

```json
{
  "batchId": "f49cb306-f8d9-4e1e-bc62-cbee1e11d326",
  "items": [
    {
      "type": "hc_sleep_upsert",
      "hcId": "sleep-241",
      "startTime": "2026-12-08T18:00:00Z",
      "endTime": "2026-12-09T01:00:00Z",
      "startZoneOffsetS": 19800,
      "endZoneOffsetS": 19800,
      "stages": null,
      "dataOrigin": "com.heytap.health.international",
      "hcLastModified": "2026-12-09T01:03:00Z"
    },
    {
      "type": "hc_heart_rate_upsert",
      "record": {
        "hcId": "hr-921",
        "startTime": "2026-12-08T23:00:00Z",
        "endTime": "2026-12-08T23:00:00Z",
        "startZoneOffsetS": 19800,
        "endZoneOffsetS": 19800,
        "dataOrigin": "com.heytap.health.international",
        "hcLastModified": "2026-12-09T01:03:00Z"
      },
      "samples": [{"sampleTime": "2026-12-08T23:00:00Z", "bpm": 58}]
    },
    {
      "type": "hc_resting_heart_rate_upsert",
      "hcId": "rest-18",
      "time": "2026-12-09T03:00:00Z",
      "zoneOffsetS": 19800,
      "bpm": 61,
      "dataOrigin": "com.heytap.health.international",
      "hcLastModified": "2026-12-09T03:01:00Z"
    },
    {
      "type": "hc_delete",
      "recordType": "heart_rate",
      "hcId": "hr-920",
      "observedAt": "2026-12-09T03:02:00Z"
    },
    {
      "type": "sync_gap",
      "recordType": "sleep",
      "windowStart": "2026-11-09T00:00:00Z",
      "windowEnd": "2026-12-09T00:00:00Z"
    },
    {
      "type": "focus_session",
      "sessionId": "90c6a324-80ab-48cd-82b8-d8331fc5f9e9",
      "startedAt": "2026-12-09T04:00:00Z",
      "endedAt": "2026-12-09T04:25:00Z",
      "zoneOffsetS": 19800,
      "plannedMinutes": 25,
      "outcome": "completed",
      "distractions": 1,
      "distractionsPerApp": {"com.instagram.android": 1},
      "startedBy": "watch"
    },
    {
      "type": "tap",
      "eventId": "17e2aee9-d7c5-491f-9f91-adf12e3bf272",
      "action": "water",
      "tagId": "bottle-1",
      "tappedAt": "2026-12-09T04:26:00Z",
      "zoneOffsetS": 19800,
      "source": "phone"
    }
  ]
}
```

- Text fields and JSON keys and string values (including in `stages` and `distractionsPerApp`) must be free of U+0000.
- `hcId` is at most 512 characters.
- Send ISO-8601 UTC strings for instants. V1 stores microseconds in PostgreSQL. Send times exactly representable at that precision, including ordinary whole seconds and milliseconds. The API rejects finer values to avoid merging distinct sample keys or versions. Years 0001–9999 are supported. The separate integer offset fields preserve the original local offset in seconds, from −64800 to +64800 inclusive. HC offsets and sleep stages may be omitted or null.
- Sleep requires `endTime > startTime`. HR allows equal endpoints for single-sample records. Each sample time must be unique within its record. Both BPM fields are integers from 1 through 300. Supply the complete samples array on each HR revision, including an empty array when appropriate.
- For deletes and gaps, `recordType` accepts `sleep`, `heart_rate`, or `resting_heart_rate`. Gap windows require `windowEnd >= windowStart`. A gap logs the window that the phone re-read after token expiry. Missing records in that window do not imply deletion.
- Send focus sessions once they have ended. `endedAt >= startedAt`, `plannedMinutes > 0`, and distraction counts must be nonnegative integers. Omitted or null `distractions` and `distractionsPerApp` default to `0` and `{}`. Outcomes are `completed`, `shattered`, `cancelled`, `expired`, and `unfinished`. `startedBy` accepts `watch`, `phone`, or `nfc`.
- Tap actions are `water` and `focus_toggle`. The source is `phone` or `watch`. Each physical event gets its own UUID even when two taps have the same tag and action.

## Atomic writes and retries

Authentication looks up the SHA-256 of the printable token in `device.token_hash` and requires an active device. An MVC interceptor performs this single credential check before reading the body. This endpoint needs no session or role machinery, and MVC can render auth failures with the same problem handler as other request errors.

After validation, the server opens one transaction. Its first statement takes `pg_advisory_xact_lock(1)`. This serializes writers so a later writer sees all committed changes, including tombstones. It claims the UUID with `INSERT ... ON CONFLICT DO NOTHING RETURNING` and processes items in request order.

| Case | Result |
|---|---|
| Previously committed batch UUID, same SHA-256 of the exact request bytes and either the same device or a revoked original sender | Return `duplicate` without applying any items. Whitespace and field order affect the digest. |
| Previously committed batch UUID, different valid body or a different sender while the original device is active | Return 409. |
| New HC record or strictly newer `hcLastModified` | Insert or update the parent and its batch provenance. An accepted HR version replaces the entire sample set. |
| Equal or older HC version, or a version no newer than the ID's tombstone | Ignore the item, including its samples. Both insertion and update check the tombstone. |
| Version newer than the ID's tombstone | Store it and clear `deleted_at`. The version already stored also counts, if it is newer than the tombstone, because the phone can read a rewritten record before it reaches the older deletion. Health Connect keeps the ID when an app deletes a record and writes it again. |
| Delete whose recordType disagrees with any existing parent or tombstone for that hcId | Abort the whole batch with 409. |
| Explicit delete with matching type or unknown ID | The tombstone keeps the greatest `observedAt`, blocking versions up to that time. A visible parent gets that value as `deleted_at` when hidden. Later deletes leave that parent's timestamp alone. Its samples remain archived and disappear from the live view. |
| Existing tap or focus UUID in a new batch | Compare all immutable event fields, excluding upload metadata. Identical content counts as a retry. Different content aborts the whole batch with 409. |
| Focus session stored as `expired` or `unfinished`, now sent with a real outcome | Replace the outcome, end and distractions, and count it as updated. Those two outcomes are the phone's guess after losing contact with the watch. A guess that arrives after the real outcome is ignored. |
| Sync gap | Insert one observation. Resending it in a new batch records another observation. |

A failed transaction rolls back its receipt and every item, including earlier successful writes. After a lost response, retry the original bytes. After a validation or item conflict, correct the cause before retrying.

## Responses

A newly applied batch returns HTTP 200. Counts refer to **items**, so a parent with 1,000 samples contributes one. For the example request against an empty archive the response is

```json
{
  "batchId": "f49cb306-f8d9-4e1e-bc62-cbee1e11d326",
  "status": "applied",
  "counts": {"inserted": 6, "updated": 0, "staleIgnored": 0, "tombstoned": 1, "retried": 0}
}
```

`staleIgnored` includes tombstone-blocked upserts. `tombstoned` counts deletes that create a tombstone or hide a visible parent. `retried` counts identical immutable events and other repeated deletes, even when they advance the tombstone. An exact batch replay returns HTTP 200 with this body

```json
{"batchId":"f49cb306-f8d9-4e1e-bc62-cbee1e11d326","status":"duplicate"}
```

Errors use RFC 9457 `application/problem+json`. Item and sample indexes start at zero.

| HTTP status | Meaning |
|---|---|
| 400 | Invalid JSON, field, item type, item count, or HR sample count. |
| 401 | Missing, unknown, or revoked bearer credential. |
| 409 | Batch UUID conflicts with an existing receipt, an event UUID has different immutable fields, or a delete conflicts with the stored HC type. |
| 413 | Request body exceeds the configured byte limit. |
| 415 | Unsupported request content type. |
| 500 | Unexpected server failure. |

```json
{"title":"Bad Request","status":400,"detail":"items[1].samples[0].bpm must be less than or equal to 300"}
```

## Limits and refusals added in the security review

- The token needs the `upload` or `all` scope. A `read` token gets 403, and the phone then waits for a new token.
- A timestamp more than one day ahead of the server's clock gets 400. Stored as `hcLastModified`, it would beat every later, correct version.
- One upload is processed at a time and two may wait. Any further one gets 503, which the phone retries. Each ingestion statement has a 60-second limit. A database lock wait of 10 seconds returns 503.
- One focus session may name at most 500 apps in `distractionsPerApp`, and a batch with more than 100 invalid counts gets 400 at once.
- `observedAt` on a delete is the latest time the phone knows the record still existed, not the time it noticed the deletion. Otherwise a record written again before the phone looked would be ignored.

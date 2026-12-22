# backend

Spring Boot (Java) + PostgreSQL. The permanent archive for everything the phone collects.

**Status** — Batch ingestion runs on schema V1. The Milestone 3 sleep dashboard is available at `/`. See the [ingestion contract](../docs/api-ingestion.md) and the [dashboard README](../dashboard/README.md).

## Responsibilities
- Batch ingestion API for the phone app, authenticated with a per-device token.
- Idempotent writes: replaying the same upload any number of times stores it once.
  - Tap events (immutable, client UUIDs) → `ON CONFLICT DO NOTHING`.
  - Health Connect records (mutable, can be deleted) → upsert-if-newer on the Health Connect record ID, soft delete.
- The dashboard reads the live archive. It merges split nights, separates naps and assigns dates on each request. Derived tables can be added when ML jobs need to query them.

## Planned stack
Java · Spring Boot · PostgreSQL · Flyway migrations · `JdbcClient` (handwritten SQL) · Testcontainers · Docker Compose

Runs on a home Linux laptop without Docker ([setup](deploy/README.md)); the phone reaches it over Tailscale. Docker is only used for development and tests.

## Run locally

Install JDK 25 and start Docker Desktop. Run these commands from `backend/`.

1. Run `./gradlew bootRun` to start the backend. Spring Boot's Docker Compose support reads `compose.yaml`, starts PostgreSQL if needed, and supplies the database connection details to the application. PostgreSQL stays running between backend restarts.
2. Open <http://localhost:8080/actuator/health> and look for `"status":"UP"`.
3. Run `./gradlew test` to run the tests. Testcontainers starts a throwaway PostgreSQL container so the tests exercise a real database and can run independently of the local Compose database. It cleans up the container after the test run.

In Windows PowerShell, use `.\gradlew.bat` in place of `./gradlew`.

## Read sleep nights

`GET /api/v1/nights?days=14&to=2026-12-09` accepts the same `Authorization: Bearer <device token>` header as batch ingestion. `days` defaults to 14 and accepts 1 through 90. The optional `to` is an inclusive local calendar date in `YYYY-MM-DD` form (years 0001 through 9999). Without it, the range ends on the latest local date with live sleep data, including nap-only dates.

The JSON array is oldest first. Each entry has `date`, a `night` object or `null`, and a `naps` array. If the archive has no live sleep and `to` is omitted, the response is `[]`. With an explicit `to`, the response includes every requested date even when all are empty. Invalid query parameters and rejected credentials use `application/problem+json`.

- The rule joins sessions separated by less than 90 minutes. Each block belongs to the date of its end in the ending session's offset. A missing end offset falls back to the start offset, then UTC. A missing start offset uses the end offset if present, or UTC.
- A single session longer than 24 hours is ignored as broken data.
- The longest block from start to end on each date is the night if it spans at least three hours. Equal spans favor the earlier block. The remaining blocks are naps. `asleepMinutes` and nap `minutes` sum the union of session intervals. `inBedMinutes` includes gaps within the night. Durations use whole minutes.
- `night.hr` contains `min`, `avg`, and `samples`. Readings at the same instant count once, as their average. It counts live pulse samples from each session's start up to its end, excluding split gaps and naps. With zero samples, `min` and `avg` are `null`.

Gradle copies the dashboard assets from `../dashboard` into the backend's static resources. The page and its assets are public. Sleep data requires the bearer header and is served with `Cache-Control: no-store`.

## Register a phone

From `backend/`, run the following against the same database the server uses.

```sh
./gradlew bootRun --args="--focusorb.register-device=OnePlus-CPH2707 --focusorb.device-scope=upload"
```

Registration runs Flyway, creates a device, prints its bearer token once on its own line, and exits. It runs without opening an HTTP port. Copy the token into the phone's credential storage and send it as `Authorization: Bearer <token>`. Each run generates a fresh 32-byte random secret encoded in URL-safe Base64 without padding. PostgreSQL stores only the SHA-256 digest of the printable token.

The scope is `upload` for a phone, `read` for a browser, or `all`. Registering a name again replaces its token and keeps its device row, so an upload that was waiting for an answer is still recognised. To revoke a token, set `revoked_at` to `now()` on its `device` row. Existing archive rows retain their device provenance.

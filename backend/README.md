# backend

Spring Boot (Java) + PostgreSQL. The permanent archive for everything the phone collects.

**Status** — Milestone 2 implements authenticated batch ingestion on schema V1. See the [ingestion contract](../docs/api-ingestion.md).

## Responsibilities
- Batch ingestion API for the phone app, authenticated with a per-device token.
- Idempotent writes: replaying the same upload any number of times stores it once.
  - Tap events (immutable, client UUIDs) → `ON CONFLICT DO NOTHING`.
  - Health Connect records (mutable, can be deleted) → upsert-if-newer on the Health Connect record ID, soft delete.
- Raw archive tables are never edited in place. Cleaning (merging split nights, separating naps, assigning a night to a date) writes to derived tables that can be recomputed.
- Read API for the dashboard and the ML jobs.

## Planned stack
Java · Spring Boot · PostgreSQL · Flyway migrations · `JdbcClient` (handwritten SQL) · Testcontainers · Docker Compose

Runs on a home PC in Docker; the phone reaches it over Tailscale.

## Run locally

Install JDK 25 and start Docker Desktop. Run these commands from `backend/`.

1. Run `./gradlew bootRun` to start the backend. Spring Boot's Docker Compose support reads `compose.yaml`, starts PostgreSQL if needed, and supplies the database connection details to the application. PostgreSQL stays running between backend restarts.
2. Open <http://localhost:8080/actuator/health> and look for `"status":"UP"`.
3. Run `./gradlew test` to run the tests. Testcontainers starts a throwaway PostgreSQL container so the tests exercise a real database and can run independently of the local Compose database. It cleans up the container after the test run.

In Windows PowerShell, use `.\gradlew.bat` in place of `./gradlew`.

## Register a phone

From `backend/`, run the following against the same database the server uses.

```sh
./gradlew bootRun --args="--focusorb.register-device=OnePlus-CPH2707"
```

Registration runs Flyway, creates a device, prints its bearer token once on its own line, and exits. It runs without opening an HTTP port. Copy the token into the phone's credential storage and send it as `Authorization: Bearer <token>`. Each run generates a fresh 32-byte random secret encoded in URL-safe Base64 without padding. PostgreSQL stores only the SHA-256 digest of the printable token.

To replace a lost credential, register a new one. To revoke the old one, identify its row by `device.id` and set its `revoked_at` to `now()`. Existing archive rows retain their device provenance.

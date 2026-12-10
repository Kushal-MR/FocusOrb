# backend

Spring Boot (Java) + PostgreSQL. The permanent archive for everything the phone collects.

**Status:** Milestone 1 in progress: skeleton done, schema in design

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

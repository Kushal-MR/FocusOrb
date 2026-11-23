# backend

Spring Boot (Java) + PostgreSQL. The permanent archive for everything the phone collects.

**Status:** not started — Milestone 1.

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

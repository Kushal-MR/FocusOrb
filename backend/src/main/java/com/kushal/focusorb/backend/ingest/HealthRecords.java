package com.kushal.focusorb.backend.ingest;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class HealthRecords {
    private final JdbcTemplate jdbc;
    private final JdbcClient client;

    HealthRecords(JdbcTemplate jdbc, JdbcClient client) {
        this.jdbc = jdbc;
        this.client = client;
    }

    static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    // Only these three fixed column lists and SQL tuples are interpolated. All phone
    // values are bound parameters. The casts type the VALUES columns even for null offsets.
    private record Shape(String table, String fields, String tuple) {}
    private static final String INTERVAL = "start_time, end_time, start_zone_offset_s, end_zone_offset_s, data_origin, hc_last_modified";
    private static final String INTERVAL_VALUES = "?::text, ?::timestamptz, ?::timestamptz, ?::int, ?::int, ?::text, ?::timestamptz";
    private static final Shape SLEEP = new Shape("hc_sleep_session", INTERVAL + ", stages", "(" + INTERVAL_VALUES + ", ?::jsonb)");
    private static final Shape HEART = new Shape("hc_heart_rate_record", INTERVAL, "(" + INTERVAL_VALUES + ")");
    private static final Shape RESTING = new Shape("hc_resting_heart_rate",
            "time, zone_offset_s, bpm, data_origin, hc_last_modified",
            "(?::text, ?::timestamptz, ?::int, ?::smallint, ?::text, ?::timestamptz)");

    private record Change(String hcId, boolean updated) {}

    private List<Change> upsert(Shape shape, int size, List<Object> values, UUID batch, BatchWriter.Counts counts) {
        String columns = "hc_id, " + shape.fields();
        // An incoming row has no deleted_at, so an accepted update also brings a deleted record back.
        String mutable = shape.fields() + ", batch_id, updated_at, deleted_at";
        String incoming = "excluded." + mutable.replace(", ", ", excluded.");
        // The outer SELECT reads the table as it stood at statement start. Joining it to
        // RETURNING distinguishes inserts from updates without relying on system columns.
        String sql = """
                WITH input (%s) AS (VALUES %s),
                changed AS (
                    INSERT INTO %s AS target (%s, batch_id, first_seen_at, updated_at)
                    SELECT input.*, ?::uuid, now(), now() FROM input
                    WHERE NOT EXISTS (SELECT 1 FROM hc_tombstone t WHERE t.hc_id = input.hc_id
                                      AND t.observed_at >= input.hc_last_modified)
                    ON CONFLICT (hc_id) DO UPDATE SET (%s) = (%s)
                    WHERE (excluded.hc_last_modified > target.hc_last_modified
                           -- The phone can read a rewritten record before it reaches the deletion that
                           -- came first. The same version then arrives again and must bring it back.
                           OR (excluded.hc_last_modified = target.hc_last_modified AND target.deleted_at IS NOT NULL))
                      AND NOT EXISTS (SELECT 1 FROM hc_tombstone t WHERE t.hc_id = excluded.hc_id
                                      AND t.observed_at >= excluded.hc_last_modified)
                    RETURNING hc_id
                )
                SELECT c.hc_id, old.hc_id IS NOT NULL
                FROM changed c LEFT JOIN %s old ON old.hc_id = c.hc_id
                """.formatted(columns, String.join(", ", Collections.nCopies(size, shape.tuple())),
                        shape.table(), columns, mutable, incoming, shape.table());
        values.add(batch);
        var changed = jdbc.query(sql, (rs, row) -> new Change(rs.getString(1), rs.getBoolean(2)), values.toArray());
        for (var row : changed) {
            if (row.updated()) counts.updated++;
            else counts.inserted++;
        }
        counts.staleIgnored += size - changed.size();
        return changed;
    }

    void sleep(UUID batch, Batch.Sleep s, BatchWriter.Counts counts) {
        var values = new ArrayList<Object>();
        String stages = s.stages() == null || s.stages().isNull() ? null : s.stages().toString();
        Collections.addAll(values, s.hcId(), utc(s.startTime()), utc(s.endTime()), s.startZoneOffsetS(),
                s.endZoneOffsetS(), s.dataOrigin(), utc(s.hcLastModified()), stages);
        upsert(SLEEP, 1, values, batch, counts);
    }

    void resting(UUID batch, Batch.Resting r, BatchWriter.Counts counts) {
        var values = new ArrayList<Object>();
        Collections.addAll(values, r.hcId(), utc(r.time()), r.zoneOffsetS(), r.bpm(), r.dataOrigin(), utc(r.hcLastModified()));
        upsert(RESTING, 1, values, batch, counts);
    }

    void heartRates(UUID batch, List<Batch.HeartRate> items, BatchWriter.Counts counts) {
        var values = new ArrayList<Object>();
        var samples = new HashMap<String, List<Batch.Sample>>();
        for (var item : items) {
            var r = item.record();
            Collections.addAll(values, r.hcId(), utc(r.startTime()), utc(r.endTime()), r.startZoneOffsetS(),
                    r.endZoneOffsetS(), r.dataOrigin(), utc(r.hcLastModified()));
            samples.put(r.hcId(), item.samples());
        }

        var changed = upsert(HEART, items.size(), values, batch, counts);
        var replaced = changed.stream().filter(Change::updated).map(Change::hcId).toList();
        if (!replaced.isEmpty()) {
            client.sql("DELETE FROM hc_heart_rate_sample WHERE hc_id IN (:ids)").param("ids", replaced).update();
        }

        // Only IDs returned by the parent write may contribute children. JDBC batching
        // shares the round trips across records, including OHealth's one-sample records.
        var rows = new ArrayList<Object[]>();
        for (var change : changed) {
            for (var sample : samples.get(change.hcId())) {
                rows.add(new Object[]{change.hcId(), utc(sample.sampleTime()), sample.bpm(), batch});
            }
        }
        if (!rows.isEmpty()) jdbc.batchUpdate("""
                INSERT INTO hc_heart_rate_sample (hc_id, sample_time, bpm, batch_id) VALUES (?, ?, ?, ?)
                """, rows);
    }

    void delete(UUID batch, int index, Batch.Delete d, BatchWriter.Counts counts) {
        boolean mismatch = client.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM (
                        SELECT 'sleep' AS kind FROM hc_sleep_session WHERE hc_id = :id
                        UNION ALL SELECT 'heart_rate' FROM hc_heart_rate_record WHERE hc_id = :id
                        UNION ALL SELECT 'resting_heart_rate' FROM hc_resting_heart_rate WHERE hc_id = :id
                        UNION ALL SELECT record_type FROM hc_tombstone WHERE hc_id = :id
                    ) known WHERE kind <> :type
                )
                """).param("id", d.hcId()).param("type", d.recordType().name()).query(Boolean.class).single();
        if (mismatch) throw BatchWriter.conflict("items[" + index + "].recordType conflicts with the stored HC type");
        boolean known = client.sql("SELECT EXISTS (SELECT 1 FROM hc_tombstone WHERE hc_id = ?)")
                .param(d.hcId()).query(Boolean.class).single();
        // OnePlus Health's records keep their ID when they are deleted and written again. So a
        // tombstone blocks versions up to its time, not the ID forever.
        jdbc.update("""
                INSERT INTO hc_tombstone AS t (hc_id, record_type, observed_at, batch_id)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (hc_id) DO UPDATE SET observed_at = GREATEST(t.observed_at, excluded.observed_at)
                """, d.hcId(), d.recordType().name(), utc(d.observedAt()), batch);
        // Keep the parent's batch_id as the provenance of the data. The tombstone
        // independently records which upload reported the deletion.
        int deleted = jdbc.update("""
                UPDATE %s AS r SET deleted_at = t.observed_at, updated_at = now()
                FROM hc_tombstone t WHERE t.hc_id = ? AND r.hc_id = t.hc_id AND r.deleted_at IS NULL
                """.formatted(d.recordType().table), d.hcId());
        if (!known || deleted == 1) counts.tombstoned++;
        else counts.retried++;
    }
}

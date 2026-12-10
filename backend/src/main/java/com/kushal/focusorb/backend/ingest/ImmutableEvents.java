package com.kushal.focusorb.backend.ingest;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class ImmutableEvents {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    ImmutableEvents(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    void tap(UUID batch, int index, Batch.Tap t, BatchWriter.Counts counts) {
        var fields = Map.of("action", t.action().name(), "tag", t.tagId(), "time", HealthRecords.utc(t.tappedAt()),
                "offset", t.zoneOffsetS(), "source", t.source().name());
        insertOrCompare("tap_event", "event_id", t.eventId(), "action, tag_id, tapped_at, zone_offset_s, source",
                ":action, :tag, :time, :offset, :source", fields, batch, index, counts);
    }

    void focus(UUID batch, int index, Batch.Focus f, BatchWriter.Counts counts) {
        var fields = Map.of("start", HealthRecords.utc(f.startedAt()), "end", HealthRecords.utc(f.endedAt()),
                "offset", f.zoneOffsetS(), "minutes", f.plannedMinutes(), "outcome", f.outcome().name(),
                "count", f.distractions(), "apps", json.writeValueAsString(f.distractionsPerApp()), "by", f.startedBy().name());
        insertOrCompare("focus_session", "session_id", f.sessionId(),
                "started_at, ended_at, zone_offset_s, planned_minutes, outcome, distractions, distractions_per_app, started_by",
                ":start, :end, :offset, :minutes, :outcome, :count, CAST(:apps AS jsonb), :by",
                fields, batch, index, counts);
    }

    private void insertOrCompare(String table, String key, UUID id, String columns, String values,
                                 Map<String, ?> fields, UUID batch, int index, BatchWriter.Counts counts) {
        var params = new HashMap<String, Object>(fields);
        params.put("id", id);
        params.put("batch", batch);
        var inserted = jdbc.sql("""
                INSERT INTO %s (%s, %s, batch_id) VALUES (:id, %s, :batch)
                ON CONFLICT (%s) DO NOTHING RETURNING %s
                """.formatted(table, key, columns, values, key, key)).params(params).query(UUID.class).optional();
        if (inserted.isPresent()) {
            counts.inserted++;
            return;
        }
        // Reuse the exact immutable field list. SQL compares timestamps as instants and
        // jsonb as objects, so changing JSON key order alone is an identical event.
        boolean identical = jdbc.sql("SELECT (%s) = (%s) FROM %s WHERE %s = :id".formatted(columns, values, table, key))
                .params(params).query(Boolean.class).single();
        if (!identical) throw BatchWriter.conflict("items[" + index + "] reuses " + key + " with different fields");
        counts.retried++;
    }
}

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
        if (settleGuess(batch, f, fields, counts)) return;
        insertOrCompare("focus_session", "session_id", f.sessionId(),
                "started_at, ended_at, zone_offset_s, planned_minutes, outcome, distractions, distractions_per_app, started_by",
                ":start, :end, :offset, :minutes, :outcome, :count, CAST(:apps AS jsonb), :by",
                fields, batch, index, counts);
    }

    /**
     * The one exception to "events never change". When the phone loses contact with the watch it
     * can only guess how a session ended: "expired" or "unfinished". The watch's real outcome may
     * arrive hours later and replaces the guess. A guess never replaces a real outcome.
     */
    private boolean settleGuess(UUID batch, Batch.Focus f, Map<String, ?> fields, BatchWriter.Counts counts) {
        String sameSession = """
                 WHERE session_id = :id AND started_at = :start AND planned_minutes = :minutes AND started_by = :by
                """;
        var params = new HashMap<String, Object>(fields);
        params.put("id", f.sessionId());
        params.put("batch", batch);
        if (f.outcome().name().equals("expired") || f.outcome().name().equals("unfinished")) {
            boolean known = jdbc.sql("SELECT EXISTS (SELECT 1 FROM focus_session" + sameSession
                    + " AND outcome NOT IN ('expired', 'unfinished'))").params(params).query(Boolean.class).single();
            if (known) counts.staleIgnored++;
            return known;
        }
        int settled = jdbc.sql("""
                UPDATE focus_session SET ended_at = :end, outcome = :outcome, distractions = :count,
                    distractions_per_app = CAST(:apps AS jsonb), batch_id = :batch, updated_at = now()
                """ + sameSession + " AND outcome IN ('expired', 'unfinished')").params(params).update();
        counts.updated += settled;
        return settled == 1;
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

package com.kushal.focusorb.backend.ingest;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class BatchWriter {
    private final JdbcTemplate jdbc;
    private final JdbcClient client;
    private final HealthRecords health;
    private final ImmutableEvents events;
    private final int lockTimeoutMs;

    BatchWriter(JdbcTemplate jdbc, JdbcClient client, HealthRecords health, ImmutableEvents events,
                @Value("${focusorb.ingest.lock-timeout-ms:10000}") int lockTimeoutMs) {
        if (lockTimeoutMs < 1) throw new IllegalArgumentException("lock-timeout-ms must be positive");
        this.lockTimeoutMs = lockTimeoutMs;
        this.jdbc = jdbc;
        this.client = client;
        this.health = health;
        this.events = events;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Result(UUID batchId, String status, Counts counts) {}
    static class Counts {
        public int inserted, updated, staleIgnored, tombstoned, retried;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Result apply(long deviceId, byte[] hash, Batch batch) {
        jdbc.execute("SET LOCAL lock_timeout = " + lockTimeoutMs);
        jdbc.execute("SET LOCAL statement_timeout = '60s'");
        // Take the lock in its own statement. After waiting, READ COMMITTED gives the
        // claim and tombstone checks a fresh view of the previous writer's commit.
        jdbc.execute("SELECT pg_advisory_xact_lock(1)");
        UUID id = batch.batchId();
        var claimed = client.sql("""
                INSERT INTO upload_batch (batch_id, device_id, payload_sha256, item_count)
                VALUES (?, ?, ?, ?) ON CONFLICT (batch_id) DO NOTHING RETURNING batch_id
                """).param(id).param(deviceId).param(hash).param(batch.items().size()).query(UUID.class).optional();
        if (claimed.isEmpty()) {
            boolean matches = client.sql("""
                    SELECT (b.device_id = ? OR d.revoked_at IS NOT NULL) AND b.payload_sha256 = ?
                    FROM upload_batch b JOIN device d ON d.id = b.device_id WHERE b.batch_id = ?
                    """).param(deviceId).param(hash).param(id).query(Boolean.class).single();
            if (!matches) throw conflict("batchId already belongs to another payload or device");
            return new Result(id, "duplicate", null);
        }

        var counts = new Counts();
        var items = batch.items();
        int i = 0;
        while (i < items.size()) {
            int index = i++;
            switch (items.get(index)) {
                case Batch.HeartRate first -> {
                    // Distinct parents are independent. Stop at a repeated ID or another item
                    // type so a later version or delete always sees the preceding item's writes.
                    var group = new ArrayList<Batch.HeartRate>();
                    var ids = new HashSet<String>();
                    group.add(first);
                    ids.add(first.record().hcId());
                    while (i < items.size() && items.get(i) instanceof Batch.HeartRate next
                            && ids.add(next.record().hcId())) {
                        group.add(next);
                        i++;
                    }
                    health.heartRates(id, group, counts);
                }
                case Batch.Sleep sleep -> health.sleep(id, sleep, counts);
                case Batch.Resting resting -> health.resting(id, resting, counts);
                case Batch.Gap gap -> {
                    jdbc.update("INSERT INTO sync_gap (record_type, window_start, window_end, batch_id) VALUES (?, ?, ?, ?)",
                            gap.recordType().name(), HealthRecords.utc(gap.windowStart()), HealthRecords.utc(gap.windowEnd()), id);
                    counts.inserted++;
                }
                case Batch.Delete deletion -> health.delete(id, index, deletion, counts);
                case Batch.Tap tap -> events.tap(id, index, tap, counts);
                case Batch.Focus focus -> events.focus(id, index, focus, counts);
            }
        }
        return new Result(id, "applied", counts);
    }

    static ResponseStatusException conflict(String detail) {
        // An unchecked exception crosses the transaction boundary, rolling back even the receipt.
        return new ResponseStatusException(HttpStatus.CONFLICT, detail);
    }
}

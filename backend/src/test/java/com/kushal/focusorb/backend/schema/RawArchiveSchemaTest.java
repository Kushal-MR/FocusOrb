package com.kushal.focusorb.backend.schema;

import com.kushal.focusorb.backend.TestcontainersConfiguration;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RawArchiveSchemaTest {

    private static final OffsetDateTime START = OffsetDateTime.parse("2026-12-01T22:00:00+05:30");
    private static final String INSERT_TAP = """
            INSERT INTO tap_event (event_id, action, tag_id, tapped_at, zone_offset_s, source, batch_id)
            VALUES (:id, 'water', 'bottle-1', :time, 19800, 'phone', :batch)
            """;

    @Autowired
    JdbcClient jdbc;
    private UUID batchId;

    @BeforeEach
    void resetArchive() {
        // All raw tables reference upload_batch, which in turn references device.
        jdbc.sql("TRUNCATE TABLE device CASCADE").update();
        batchId = insertBatch(insertDevice());
    }

    private long insertDevice() {
        return jdbc.sql("INSERT INTO device (name, token_hash, scope) VALUES ('test phone', ?, 'upload') RETURNING id")
                .param(new byte[32]).query(Long.class).single();
    }

    private UUID insertBatch(long deviceId) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO upload_batch (batch_id, device_id, payload_sha256, item_count) VALUES (?, ?, ?, 1)")
                .param(id).param(deviceId).param(new byte[32]).update();
        return id;
    }

    @Test
    @DisplayName("Flyway applied V1 and created the ten archive tables and live samples view")
    void v1ObjectsExist() {
        assertThat(jdbc.sql("SELECT success FROM flyway_schema_history WHERE version = '1'")
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """).query(String.class).list()).containsExactlyInAnyOrder(
                "device", "upload_batch", "hc_sleep_session", "hc_heart_rate_record", "hc_heart_rate_sample",
                "hc_resting_heart_rate", "hc_tombstone", "sync_gap", "focus_session", "tap_event");
        assertThat(jdbc.sql("""
                SELECT table_name FROM information_schema.views WHERE table_schema = current_schema()
                """).query(String.class).list()).contains("live_heart_rate_sample");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 301})
    @DisplayName("Both heart-rate tables reject BPM outside the Health Connect range")
    void rejectsInvalidBpm(int bpm) {
        insertHeartRecord("hr");
        assertSqlState("23514", () -> insertSample("hr", bpm));
        assertSqlState("23514", () -> insertRestingBpm(bpm));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 300})
    @DisplayName("Both heart-rate tables accept the inclusive BPM boundaries")
    void acceptsBoundaryBpm(int bpm) {
        insertHeartRecord("hr");
        assertThat(insertSample("hr", bpm)).isOne();
        assertThat(insertRestingBpm(bpm)).isOne();
    }

    private void insertHeartRecord(String id) {
        jdbc.sql("""
                INSERT INTO hc_heart_rate_record
                    (hc_id, start_time, end_time, data_origin, hc_last_modified, batch_id, first_seen_at, updated_at)
                VALUES (?, ?, ?, 'test', now(), ?, now(), now())
                """).param(id).param(START).param(START.plusMinutes(1)).param(batchId).update();
    }

    private int insertSample(String id, int bpm) {
        return jdbc.sql("""
                INSERT INTO hc_heart_rate_sample (hc_id, sample_time, bpm, batch_id) VALUES (?, ?, ?, ?)
                """).param(id).param(START).param(bpm).param(batchId).update();
    }

    private int insertRestingBpm(int bpm) {
        return jdbc.sql("""
                INSERT INTO hc_resting_heart_rate
                    (hc_id, time, bpm, data_origin, hc_last_modified, batch_id, first_seen_at, updated_at)
                VALUES ('resting', ?, ?, 'test', now(), ?, now(), now())
                """).param(START).param(bpm).param(batchId).update();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0})
    @DisplayName("Sleep must end strictly after it starts")
    void rejectsInvalidSleepInterval(int durationHours) {
        assertSqlState("23514", () -> upsertSleep(START.plusHours(durationHours), START));
    }

    @Test
    @DisplayName("A newer sleep version updates the row and a late older version leaves it intact")
    void newerSleepWins() {
        OffsetDateTime newerEnd = START.plusHours(8);
        assertThat(upsertSleep(START.plusHours(6), START.plusDays(1))).isOne();
        assertThat(upsertSleep(newerEnd, START.plusDays(3))).isOne();
        assertThat(upsertSleep(START.plusHours(7), START.plusDays(2))).isZero();
        assertThat(jdbc.sql("""
                SELECT end_time = ? AND hc_last_modified = ? FROM hc_sleep_session WHERE hc_id = 'sleep-1'
                """).param(newerEnd).param(START.plusDays(3)).query(Boolean.class).single()).isTrue();
    }

    @Test
    @DisplayName("A tombstone received first prevents the initial sleep insert")
    void tombstoneBlocksFreshInsert() {
        jdbc.sql("""
                INSERT INTO hc_tombstone (hc_id, record_type, observed_at, batch_id)
                VALUES ('sleep-1', 'sleep', now(), ?)
                """).param(batchId).update();
        assertThat(upsertSleep(START.plusHours(8), START.plusDays(1))).isZero();
        assertThat(jdbc.sql("SELECT hc_id FROM hc_sleep_session").query(String.class).list()).isEmpty();
    }

    private int upsertSleep(OffsetDateTime end, OffsetDateTime modified) {
        return jdbc.sql("""
                INSERT INTO hc_sleep_session
                    (hc_id, start_time, end_time, data_origin, hc_last_modified, batch_id, first_seen_at, updated_at)
                SELECT :id, :start, :end, 'test', :modified, :batch, now(), now()
                WHERE NOT EXISTS (SELECT 1 FROM hc_tombstone t WHERE t.hc_id = :id)
                ON CONFLICT (hc_id) DO UPDATE SET
                    start_time = excluded.start_time,
                    end_time = excluded.end_time,
                    data_origin = excluded.data_origin,
                    hc_last_modified = excluded.hc_last_modified,
                    batch_id = excluded.batch_id,
                    updated_at = excluded.updated_at
                WHERE excluded.hc_last_modified > hc_sleep_session.hc_last_modified
                  AND NOT EXISTS (SELECT 1 FROM hc_tombstone t WHERE t.hc_id = excluded.hc_id)
                """).param("id", "sleep-1").param("start", START).param("end", end)
                .param("modified", modified).param("batch", batchId).update();
    }

    @Test
    @DisplayName("Soft-deleting a heart-rate record hides only its samples from the live view")
    void viewFiltersDeletedParents() {
        insertHeartRecord("keep");
        insertSample("keep", 60);
        insertHeartRecord("deleted");
        insertSample("deleted", 70);
        jdbc.sql("UPDATE hc_heart_rate_record SET deleted_at = now() WHERE hc_id = 'deleted'").update();
        assertThat(jdbc.sql("SELECT hc_id FROM hc_heart_rate_sample").query(String.class).list())
                .containsExactlyInAnyOrder("keep", "deleted");
        assertThat(jdbc.sql("SELECT hc_id FROM live_heart_rate_sample").query(String.class).list())
                .containsExactly("keep");
    }

    @Test
    @DisplayName("Replaying a tap UUID returns an ID only for the first insert")
    void tapReplayReturnsNothing() {
        UUID id = UUID.randomUUID();
        var insert = jdbc.sql(INSERT_TAP + "ON CONFLICT (event_id) DO NOTHING RETURNING event_id")
                .param("id", id).param("time", START).param("batch", batchId);
        assertThat(insert.query(UUID.class).list()).containsExactly(id);
        assertThat(insert.query(UUID.class).list()).isEmpty();
    }

    @Test
    @DisplayName("A raw event requires a non-null batch ID referencing an existing upload")
    void rawEventRequiresBatch() {
        var insert = jdbc.sql(INSERT_TAP).param("id", UUID.randomUUID()).param("time", START);
        assertSqlState("23502", () -> insert.param("batch", null).update());
        assertSqlState("23503", () -> insert.param("batch", UUID.randomUUID()).update());
    }

    private static void assertSqlState(String expected, Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().isInstanceOfSatisfying(SQLException.class,
                        cause -> assertThat(cause.getSQLState()).isEqualTo(expected));
    }
}

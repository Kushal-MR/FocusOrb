package com.kushal.focusorb.backend.ingest;

import com.kushal.focusorb.backend.TestcontainersConfiguration;
import com.kushal.focusorb.backend.device.DeviceCredentials;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Collections;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "focusorb.ingest.lock-timeout-ms=1500")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class BatchIngestionTest {
    @Autowired DataSource dataSource;
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired DeviceCredentials devices;
    @Autowired JsonMapper json;
    String token;

    private static final String GAP = """
            {"type":"sync_gap","recordType":"sleep","windowStart":"2026-12-01T00:00:00Z","windowEnd":"2026-12-02T00:00:00Z"}
            """;
    private static final String DELETE = """
            {"type":"hc_delete","recordType":"heart_rate","hcId":"pulse","observedAt":"2026-12-03T00:00:00Z"}
            """;
    private static final String SLEEP = """
            {"type":"hc_sleep_upsert","hcId":"sleep","startTime":"2026-12-01T00:00:00Z",
             "endTime":"2026-12-01T08:00:00Z","hcLastModified":"2026-12-02T00:00:00Z","dataOrigin":"test"}
            """;
    private static final String RESTING = """
            {"type":"hc_resting_heart_rate_upsert","hcId":"rest","time":"2026-12-01T00:00:00Z",
             "bpm":61,"zoneOffsetS":19800,"hcLastModified":"2026-12-02T00:00:00Z","dataOrigin":"test"}
            """;
    private static final String TAP = """
            {"type":"tap","eventId":"03274550-b86d-4cd2-9259-23ac16e83df6","action":"water","tagId":"bottle",
             "tappedAt":"2026-12-01T00:00:00Z","zoneOffsetS":19800,"source":"phone"}
            """;
    private static final String FOCUS = """
            {"type":"focus_session","sessionId":"7dc47440-252e-4c4b-a1b9-54d677540fcb","startedAt":"2026-12-01T00:00:00Z",
             "endedAt":"2026-12-01T00:25:00Z","zoneOffsetS":0,"plannedMinutes":25,"outcome":"completed",
             "distractions":3,"distractionsPerApp":{"a":1,"b":2},"startedBy":"watch"}
            """;

    @BeforeEach
    void reset() {
        jdbc.sql("TRUNCATE TABLE device CASCADE").update();
        token = devices.register("test phone", DeviceCredentials.Scope.UPLOAD);
    }

    private static String batch(UUID id, String... items) {
        return """
                {"batchId":"%s","items":[%s]}
                """.formatted(id, String.join(",", items));
    }

    private static String sample(int seconds, int bpm) {
        return """
                {"sampleTime":"%s","bpm":%d}
                """.formatted(Instant.parse("2026-12-01T00:00:00Z").plusSeconds(seconds), bpm);
    }

    private static String hr(String id, int version, String samples) {
        return """
                {"type":"hc_heart_rate_upsert","record":{"hcId":"%s","dataOrigin":"test",
                 "startTime":"2026-12-01T00:00:00Z","endTime":"2026-12-01T01:00:00Z",
                 "hcLastModified":"2026-12-01T01:00:%02dZ"},"samples":[%s]}
                """.formatted(id, version, samples);
    }

    private MockHttpServletResponse postBatch(String body, String credential) throws Exception {
        var request = post("/api/v1/batches").contentType(MediaType.APPLICATION_JSON).content(body);
        if (credential != null) request.header("Authorization", "Bearer " + credential);
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode response(String body, String credential, int status) throws Exception {
        var result = postBatch(body, credential);
        assertThat(result.getStatus()).as(result.getContentAsString()).isEqualTo(status);
        if (status >= 400) {
            assertThat(result.getContentType()).startsWith("application/problem+json");
        }
        if (status == 401) {
            assertThat(result.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        }
        return json.readTree(result.getContentAsByteArray());
    }

    private JsonNode apply(String... items) throws Exception {
        return response(batch(UUID.randomUUID(), items), token, 200).get("counts");
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    @Test
    void fiveIdenticalDeliveriesShareOneReceipt() throws Exception {
        String body = batch(UUID.randomUUID(), GAP);
        for (int i = 0; i < 5; i++) {
            var result = response(body, token, 200);
            assertThat(result.get("status").asString()).isEqualTo(i == 0 ? "applied" : "duplicate");
        }
        assertThat(count("upload_batch")).isOne();
        assertThat(count("sync_gap")).isOne();
    }

    @Test
    void documentedBatchAppliesAndReplaysWithTheDocumentedResponses() throws Exception {
        // Read the published JSON directly so this test catches drift in the example.
        String doc = Files.readString(Path.of("..", "docs", "api-ingestion.md"));
        String requestBlock = doc.split("```", 3)[1];
        assertThat(requestBlock).startsWith("json");
        String body = requestBlock.substring(requestBlock.indexOf('\n') + 1);
        assertThat(response(body, token, 200)).isEqualTo(json.readTree("""
                {"batchId":"f49cb306-f8d9-4e1e-bc62-cbee1e11d326","status":"applied",
                 "counts":{"inserted":6,"updated":0,"staleIgnored":0,"tombstoned":1,"retried":0}}
                """));
        assertThat(response(body, token, 200)).isEqualTo(json.readTree("""
                {"batchId":"f49cb306-f8d9-4e1e-bc62-cbee1e11d326","status":"duplicate"}
                """));
    }

    @Test
    void reusedReceiptRequiresSameBytesAndSenderUnlessOriginalDeviceWasRevoked() throws Exception {
        UUID id = UUID.randomUUID();
        String body = batch(id, GAP);
        response(body, token, 200);
        response(body + " ", token, 409);
        response(batch(id, TAP), token, 409);
        String replacement = devices.register("replacement", DeviceCredentials.Scope.UPLOAD);
        response(body, replacement, 409);
        response(body, token, 200);
        jdbc.sql("UPDATE device SET revoked_at = now() WHERE name = 'test phone'").update();
        response(body + " ", replacement, 409);
        assertThat(response(body, replacement, 200).get("status").asString()).isEqualTo("duplicate");
        assertThat(count("upload_batch")).isOne();
        assertThat(count("sync_gap")).isOne();
        assertThat(count("tap_event")).isZero();
    }

    @Test
    void newerHeartVersionReplacesAllSamplesAndOlderAndEqualVersionsLeaveThemIntact() throws Exception {
        assertThat(apply(hr("pulse", 6, sample(0, 60) + "," + sample(1, 61))).get("inserted").asInt()).isOne();
        assertThat(apply(hr("pulse", 8, sample(2, 80))).get("updated").asInt()).isOne();
        assertThat(apply(hr("pulse", 7, sample(0, 70)), hr("pulse", 8, sample(0, 99)))
                .get("staleIgnored").asInt()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT bpm FROM hc_heart_rate_sample").query(Integer.class).list()).containsExactly(80);
        assertThat(jdbc.sql("""
                SELECT hc_last_modified = '2026-12-01T01:00:08Z' AND r.batch_id = s.batch_id
                FROM hc_heart_rate_record r JOIN hc_heart_rate_sample s USING (hc_id)
                """).query(Boolean.class).single()).isTrue();
    }

    @Test
    void deletionCanPrecedeFirstRecordOrHideExistingSamples() throws Exception {
        assertThat(apply(DELETE).get("tombstoned").asInt()).isOne();
        assertThat(apply(hr("pulse", 8, sample(0, 80))).get("staleIgnored").asInt()).isOne();
        assertThat(count("hc_heart_rate_record")).isZero();
        assertThat(count("hc_heart_rate_sample")).isZero();
        var counts = apply(hr("other", 6, sample(0, 60)), DELETE.replace("pulse", "other"),
                hr("other", 8, sample(0, 80)), DELETE.replace("pulse", "other"));
        assertThat(counts.get("retried").asInt()).isOne();
        assertThat(counts.get("staleIgnored").asInt()).isOne();
        assertThat(count("hc_tombstone")).isEqualTo(2);
        assertThat(count("live_heart_rate_sample")).isZero();
        assertThat(jdbc.sql("SELECT bpm FROM hc_heart_rate_sample").query(Integer.class).single()).isEqualTo(60);
    }

    @Test
    void heartRateDeleteTakesEffectBeforeTheNextItemInTheSameBatch() throws Exception {
        // The second version must see the tombstone created earlier in the same transaction.
        var counts = apply(hr("a", 1, sample(0, 60)), DELETE.replace("\"pulse\"", "\"a\""),
                hr("a", 2, sample(0, 80)));
        assertThat(counts.get("inserted").asInt()).isOne();
        assertThat(counts.get("tombstoned").asInt()).isOne();
        assertThat(counts.get("staleIgnored").asInt()).isOne();
        assertThat(counts.get("updated").asInt()).isZero();
        assertThat(deletedAt("hc_heart_rate_record", "a")).isEqualTo(OffsetDateTime.parse("2026-12-03T00:00:00Z"));
        assertThat(jdbc.sql("SELECT bpm FROM hc_heart_rate_sample WHERE hc_id = 'a'")
                .query(Integer.class).single()).isEqualTo(60);
    }

    @Test
    void wrongDeleteTypeRollsBackAndLeavesHeartRecordUpdatable() throws Exception {
        apply(hr("pulse", 1, sample(0, 60)));
        String wrongType = DELETE.replace("heart_rate", "sleep");
        response(batch(UUID.randomUUID(), GAP, wrongType), token, 409);
        assertThat(count("upload_batch")).isOne();
        assertThat(count("sync_gap")).isZero();
        assertThat(count("hc_tombstone")).isZero();
        assertThat(apply(hr("pulse", 2, sample(1, 80))).get("updated").asInt()).isOne();
        assertThat(jdbc.sql("SELECT bpm FROM live_heart_rate_sample").query(Integer.class).list()).containsExactly(80);
    }

    @Test
    void tombstoneAloneRejectsDeleteOfAnotherType() throws Exception {
        apply(DELETE);
        response(batch(UUID.randomUUID(), GAP, DELETE.replace("heart_rate", "sleep")), token, 409);
        assertThat(count("upload_batch")).isOne();
        assertThat(count("sync_gap")).isZero();
        assertThat(jdbc.sql("SELECT record_type FROM hc_tombstone").query(String.class).single()).isEqualTo("heart_rate");
    }

    @Test
    void nulInTagRejectsTheEntireBatch() throws Exception {
        var result = response(batch(UUID.randomUUID(), GAP, TAP.replace("bottle", "bot\\u0000tle")), token, 400);
        assertThat(result.get("detail").asString()).contains("items[1].tagId");
        assertThat(count("upload_batch")).isZero();
        assertThat(count("sync_gap")).isZero();
        assertThat(count("tap_event")).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("healthConnectIdFields")
    void oversizedHealthConnectIdsAreRejectedBeforeWriting(String field, String item) throws Exception {
        // A repetitive ID can compress enough to fit in the PostgreSQL index.
        var random = new Random(0);
        var longId = new StringBuilder(3000);
        for (int i = 0; i < 3000; i++) {
            longId.append((char) ('a' + random.nextInt(26)));
        }
        var result = response(batch(UUID.randomUUID(), item.formatted(longId)), token, 400);
        assertThat(result.get("detail").asString()).contains(field + " size must be between 0 and 512");
        assertThat(count("upload_batch")).isZero();
    }

    private static Stream<Arguments> healthConnectIdFields() {
        return Stream.of(
                Arguments.of("items[0].hcId", SLEEP.replace("\"sleep\"", "\"%s\"")),
                Arguments.of("items[0].record.hcId", hr("pulse", 1, sample(0, 60)).replace("\"pulse\"", "\"%s\"")),
                Arguments.of("items[0].hcId", RESTING.replace("\"rest\"", "\"%s\"")),
                Arguments.of("items[0].hcId", DELETE.replace("\"pulse\"", "\"%s\"")));
    }

    @Test
    void loneSurrogateEscapeInDataOriginIsAccepted() throws Exception {
        // Send the literal JSON escape so the HTTP encoder cannot replace the surrogate.
        String sleep = SLEEP.replace("\"test\"", "\"\\ud800\"");
        response(batch(UUID.randomUUID(), sleep), token, 200);
    }

    @Test
    void sleepAndRestingUseSourceVersions() throws Exception {
        assertThat(apply(SLEEP, RESTING).get("inserted").asInt()).isEqualTo(2);
        var counts = apply(SLEEP.replace("12-02", "12-03").replace("08:00", "09:00"),
                RESTING.replace("12-02", "12-03").replace("61", "63"), SLEEP, RESTING);
        assertThat(counts.get("updated").asInt()).isEqualTo(2);
        assertThat(counts.get("staleIgnored").asInt()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT end_time = '2026-12-01T09:00:00Z' FROM hc_sleep_session")
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT bpm FROM hc_resting_heart_rate").query(Integer.class).single()).isEqualTo(63);
    }

    @Test
    void onlyAVersionNewerThanTheDeletionBringsARecordBack() throws Exception {
        // OnePlus Health deletes and rewrites records under the same ID.
        apply(SLEEP, RESTING);
        String sleepDelete = DELETE.replace("heart_rate", "sleep").replace("pulse", "sleep");
        String restingDelete = DELETE.replace("heart_rate", "resting_heart_rate").replace("pulse", "rest");
        assertThat(apply(sleepDelete, restingDelete).get("tombstoned").asInt()).isEqualTo(2);
        var deletedAt = OffsetDateTime.parse("2026-12-03T00:00:00Z");
        assertThat(deletedAt("hc_sleep_session", "sleep")).isEqualTo(deletedAt);
        assertThat(deletedAt("hc_resting_heart_rate", "rest")).isEqualTo(deletedAt);

        // Written before the deletion, but arriving after it.
        String late = SLEEP.replace("12-02T00", "12-02T12");
        assertThat(apply(late).get("staleIgnored").asInt()).isOne();
        assertThat(deletedAt("hc_sleep_session", "sleep")).isEqualTo(deletedAt);

        var counts = apply(SLEEP.replace("12-02", "12-04"), RESTING.replace("12-02", "12-04"));
        assertThat(counts.get("updated").asInt()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM hc_sleep_session WHERE deleted_at IS NULL")
                .query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM hc_resting_heart_rate WHERE deleted_at IS NULL")
                .query(Integer.class).single()).isOne();

        // Deleting it a second time works too.
        assertThat(apply(sleepDelete.replace("12-03", "12-05")).get("tombstoned").asInt()).isOne();
        assertThat(apply(SLEEP.replace("12-02", "12-04")).get("staleIgnored").asInt()).isOne();
        assertThat(deletedAt("hc_sleep_session", "sleep")).isEqualTo(OffsetDateTime.parse("2026-12-05T00:00:00Z"));
    }

    @Test
    void aRewrittenRecordReadBeforeItsOldDeletionSurvives() throws Exception {
        // A history scan reads the rewritten version first. The change log then lists the older
        // deletion on one page and the same rewritten version on the next.
        String deletedBeforeRewrite = DELETE.replace("heart_rate", "sleep").replace("pulse", "sleep").replace("12-03", "12-01");
        apply(SLEEP);
        assertThat(apply(deletedBeforeRewrite).get("tombstoned").asInt()).isOne();
        assertThat(apply(SLEEP).get("updated").asInt()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM hc_sleep_session WHERE deleted_at IS NULL")
                .query(Integer.class).single()).isOne();
    }

    private OffsetDateTime deletedAt(String table, String id) {
        return jdbc.sql("SELECT deleted_at FROM " + table + " WHERE hc_id = ?")
                .param(id).query(OffsetDateTime.class).single();
    }

    @Test
    void theWatchsOutcomeReplacesThePhonesGuessButNeverTheOtherWayRound() throws Exception {
        String guess = FOCUS.replace("completed", "expired").replace("00:25:00Z", "00:26:00Z");
        assertThat(apply(guess).get("inserted").asInt()).isOne();
        assertThat(apply(FOCUS).get("updated").asInt()).isOne();
        assertThat(apply(FOCUS).get("retried").asInt()).isOne();
        // A guess that was stuck on the phone and arrives last changes nothing.
        assertThat(apply(guess).get("staleIgnored").asInt()).isOne();
        assertThat(jdbc.sql("SELECT outcome || ' ' || extract(epoch FROM ended_at - started_at)::int FROM focus_session")
                .query(String.class).single()).isEqualTo("completed 1500");
        // Another session under the same ID is still a mistake, guess or not.
        response(batch(UUID.randomUUID(), guess.replace("\"plannedMinutes\":25", "\"plannedMinutes\":40")), token, 409);
    }

    @Test
    void immutableConflictsRollBackEverythingIncludingTheClaim() throws Exception {
        assertThat(apply(TAP, FOCUS).get("inserted").asInt()).isEqualTo(2);
        assertThat(apply(TAP, FOCUS.replace("\"a\":1,\"b\":2", "\"b\":2,\"a\":1")).get("retried").asInt()).isEqualTo(2);
        UUID id = UUID.randomUUID();
        response(batch(id, GAP, TAP.replace("bottle", "desk")), token, 409);
        response(batch(id, GAP, FOCUS.replace("completed", "shattered")), token, 409);
        assertThat(count("sync_gap")).isZero();
        assertThat(count("upload_batch")).isEqualTo(2);
        assertThat(count("tap_event")).isOne();
        assertThat(count("focus_session")).isOne();
        assertThat(response(batch(id, GAP), token, 200).get("status").asString()).isEqualTo("applied");
    }

    @Test
    void authenticationPrecedesJsonParsing() throws Exception {
        // Even an unreadable request gets the bearer challenge and problem response.
        response("bad json", null, 401);
        response("bad json", "unknown", 401);
        jdbc.sql("UPDATE device SET revoked_at = now()").update();
        response("bad json", token, 401);
        assertThat(count("upload_batch")).isZero();
    }

    @Test
    void twoAuthorizationHeadersAreRejectedEvenWithMatchingTokens() throws Exception {
        // A request must carry exactly one credential.
        mvc.perform(post("/api/v1/batches").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token, "Bearer " + token)
                        .content(batch(UUID.randomUUID(), GAP)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
        assertThat(count("upload_batch")).isZero();
    }

    @Test
    void lowercaseBearerSchemeIsAccepted() throws Exception {
        // HTTP authentication scheme names are case-insensitive.
        mvc.perform(post("/api/v1/batches").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "bearer " + token)
                        .content(batch(UUID.randomUUID(), GAP)))
                .andExpect(status().isOk());
        assertThat(count("upload_batch")).isOne();
    }

    @Test
    void revokedDeviceCannotReplayAnAlreadyAppliedBatch() throws Exception {
        // Receipt lookup must never let a revoked credential bypass authentication.
        String body = batch(UUID.randomUUID(), GAP);
        assertThat(response(body, token, 200).get("status").asString()).isEqualTo("applied");
        jdbc.sql("UPDATE device SET revoked_at = now()").update();
        response(body, token, 401);
        assertThat(count("upload_batch")).isOne();
        assertThat(count("sync_gap")).isOne();
    }

    @Test
    void plainTextIsUnsupportedEvenWithValidCredentialsAndJsonBytes() throws Exception {
        // The media type is part of the contract even when the body happens to be JSON.
        mvc.perform(post("/api/v1/batches").contentType(MediaType.TEXT_PLAIN)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .content(batch(UUID.randomUUID(), GAP)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
        assertThat(count("upload_batch")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-01T00:00:00.000000001Z", "2026-12-01T05:30:00+05:30"})
    void timestampsMustBeUtcAndExactlyRepresentableInPostgres(String timestamp) throws Exception {
        // Reject instants that would require rounding or carry a non-UTC offset.
        var result = response(batch(UUID.randomUUID(), TAP.replace("2026-12-01T00:00:00Z", timestamp)), token, 400);
        assertThat(result.get("detail").asString()).contains("items[0].tappedAt");
        assertThat(count("upload_batch")).isZero();
    }

    @Test
    void microsecondTimestampIsAcceptedAndStoredPrecisely() throws Exception {
        // The smallest supported fraction must survive the SQL write.
        String timestamp = "2026-12-01T00:00:00.000001Z";
        assertThat(apply(TAP.replace("2026-12-01T00:00:00Z", timestamp)).get("inserted").asInt()).isOne();
        assertThat(jdbc.sql("SELECT tapped_at FROM tap_event").query(OffsetDateTime.class).single())
                .isEqualTo(OffsetDateTime.parse(timestamp));
    }

    @Test
    void unknownItemTypeNamesTheDiscriminatorField() throws Exception {
        // The indexed path tells the phone which item cannot be decoded.
        var result = response(batch(UUID.randomUUID(), GAP.replace("sync_gap", "future_item")), token, 400);
        assertThat(result.get("detail").asString()).contains("items[0].type");
    }

    @Test
    void unknownPropertyIsRejected() throws Exception {
        // A misspelled field must not be silently discarded.
        String withUnknownProperty = GAP.replace("\"windowEnd\"", "\"windowEndd\":null,\"windowEnd\"");
        var result = response(batch(UUID.randomUUID(), withUnknownProperty), token, 400);
        assertThat(result.get("detail").asString()).contains("items[0].windowEndd");
    }

    @Test
    void trailingJsonValueIsRejected() throws Exception {
        // The decoder must read the whole body, including anything after the first object.
        response(batch(UUID.randomUUID(), GAP) + "{}", token, 400);
        assertThat(count("upload_batch")).isZero();
    }

    @Test
    void registrationPersistsOnlyTheDigestOfThePrintableToken() throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);
        assertThat(jdbc.sql("SELECT token_hash FROM device").query((rs, i) -> rs.getBytes(1)).single()).isEqualTo(hash);
        assertThat(jdbc.sql("SELECT to_jsonb(device)::text FROM device").query(String.class).single()).doesNotContain(token);
    }

    @Test
    void validationNamesItemAndFieldAndRejectsOversizeBatches() throws Exception {
        String tooMany = String.join(",", Collections.nCopies(1001, GAP));
        assertThat(response(batch(UUID.randomUUID(), tooMany), token, 400).get("detail").asString()).contains("items");
        assertThat(response(batch(UUID.randomUUID(), TAP, hr("pulse", 7, sample(0, 301))), token, 400)
                .get("detail").asString()).contains("items[1].samples[0].bpm");
        assertThat(response(batch(UUID.randomUUID(), TAP.replace("water", "unknown")), token, 400)
                .get("detail").asString()).contains("items[0].action");
        assertThat(response(batch(UUID.randomUUID(), TAP.replace("\"water\"", "0")), token, 400)
                .get("detail").asString()).contains("items[0].action");
        assertThat(count("upload_batch")).isZero();
    }

    @Test
    void intervalAndOffsetErrorsIdentifyTheirItemAndZeroLengthHeartRecordsAreAllowed() throws Exception {
        String equalEndpoints = hr("pulse", 7, sample(0, 60)).replace("01:00:00Z", "00:00:00Z");
        String backwards = equalEndpoints.replace("\"endTime\":\"2026-12-01", "\"endTime\":\"2026-11-30");
        var invalidEnd = response(batch(UUID.randomUUID(), TAP, backwards), token, 400);
        assertThat(invalidEnd.get("detail").asString()).contains("items[1]", "endTime");
        var invalidOffset = response(batch(UUID.randomUUID(), TAP.replace("19800", "64801")), token, 400);
        assertThat(invalidOffset.get("detail").asString()).contains("items[0].zoneOffsetS");
        assertThat(apply(equalEndpoints).get("inserted").asInt()).isOne();
    }

    @Test
    void lockTimeoutLeavesNoReceiptAndThePhoneCanRetry() throws Exception {
        String body = batch(UUID.randomUUID(), GAP);
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SELECT pg_advisory_xact_lock(1)");
            var problem = org.junit.jupiter.api.Assertions.assertTimeout(Duration.ofSeconds(5),
                    () -> response(body, token, 503));
            assertThat(problem.get("detail").asString()).isEqualTo("Database is busy");
            assertThat(count("upload_batch")).isZero();
            connection.rollback();
        }
        assertThat(response(body, token, 200).get("status").asString()).isEqualTo("applied");
    }

    @Test
    void ingestionWaitsForAdvisoryLockBeforeClaimingReceipt() throws Exception {
        UUID id = UUID.randomUUID();
        try (var worker = Executors.newSingleThreadExecutor();
             var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            int holder;
            try (var rs = statement.executeQuery("SELECT pg_backend_pid(), pg_advisory_lock(1)")) {
                rs.next();
                holder = rs.getInt(1);
            }
            Future<JsonNode> upload;
            try {
                upload = worker.submit(() -> response(batch(id, GAP), token, 200));
                // Wait for the writer to actually reach this lock, even on slow CI.
                var waiter = jdbc.sql("""
                        SELECT pid FROM pg_locks WHERE locktype = 'advisory' AND NOT granted
                        AND :holder = ANY(pg_blocking_pids(pid))
                        """).param("holder", holder);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                var waitingPid = waiter.query(Integer.class).optional();
                while (waitingPid.isEmpty() && System.nanoTime() < deadline) {
                    Thread.sleep(25);
                    waitingPid = waiter.query(Integer.class).optional();
                }
                assertThat(waitingPid).isPresent();
                assertThat(upload.isDone()).isFalse();
                assertThat(count("upload_batch")).isZero();
                // An uncommitted claim would also be invisible, but its table lock would be visible.
                assertThat(jdbc.sql("""
                        SELECT count(*) FROM pg_locks WHERE pid = ? AND relation = 'upload_batch'::regclass
                        AND mode = 'RowExclusiveLock'
                        """).param(waitingPid.orElseThrow()).query(Integer.class).single()).isZero();
            } finally {
                statement.execute("SELECT pg_advisory_unlock(1)");
            }
            assertThat(upload.get(10, TimeUnit.SECONDS).get("status").asString()).isEqualTo("applied");
            assertThat(count("upload_batch")).isOne();
        }
    }

    @Test
    void concurrentUploadsConvergeOnVersionEight() throws Exception {
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var futures = new java.util.ArrayList<Future<JsonNode>>();
            for (int version : new int[]{7, 8}) {
                futures.add(workers.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return apply(hr("pulse", version, sample(0, version * 10)));
                }));
            }
            for (var future : futures) future.get(15, TimeUnit.SECONDS);
        }
        assertThat(jdbc.sql("SELECT hc_last_modified = '2026-12-01T01:00:08Z' FROM hc_heart_rate_record")
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT bpm FROM live_heart_rate_sample").query(Integer.class).single()).isEqualTo(80);
    }

    @Test
    void thousandOneSampleRecordsAndOneThousandSampleRecordEachFinishWithinFiveSeconds() throws Exception {
        apply(hr("warmup", 1, sample(0, 60)));
        String records = IntStream.range(0, 1000).mapToObj(i -> hr("r" + i, 1, sample(i, 70))).collect(Collectors.joining(","));
        String samples = IntStream.range(0, 1000).mapToObj(i -> sample(i, 70)).collect(Collectors.joining(","));
        for (var items : new String[]{records, hr("multi", 1, samples)}) {
            String body = batch(UUID.randomUUID(), items);
            long start = System.nanoTime();
            response(body, token, 200);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        }
        assertThat(count("hc_heart_rate_record")).isEqualTo(1002);
        assertThat(count("hc_heart_rate_sample")).isEqualTo(2001);
    }

    @Test
    void rejectsTimesFurtherAheadThanADay() throws Exception {
        // A far-future hcLastModified would win every later comparison, so the correct
        // version of this record could never be stored again.
        String future = Instant.now().plus(Duration.ofDays(2)).truncatedTo(ChronoUnit.SECONDS).toString();
        var result = response(batch(UUID.randomUUID(), SLEEP.replace("2026-12-02T00:00:00Z", future)), token, 400);
        assertThat(result.get("detail").asString()).contains("items[0].hcLastModified");
        assertThat(count("upload_batch")).isZero();
        assertThat(count("hc_sleep_session")).isZero();
    }

    @Test
    void acceptsAPhoneClockSlightlyAheadOfTheServer() throws Exception {
        String soon = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS).toString();
        apply(SLEEP.replace("2026-12-02T00:00:00Z", soon));
        assertThat(count("hc_sleep_session")).isEqualTo(1);
    }
}

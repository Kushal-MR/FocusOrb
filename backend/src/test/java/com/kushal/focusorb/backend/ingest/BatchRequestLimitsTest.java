package com.kushal.focusorb.backend.ingest;

import jakarta.validation.Validation;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BatchRequestLimitsTest {
    private static final String BATCH = "{\"batchId\":\"56361950-ce68-4867-aaae-0a301af80d7e\",\"items\":[%s]}";
    private static final String HR = """
            {"type":"hc_heart_rate_upsert","record":{"hcId":"pulse","dataOrigin":"test",
             "startTime":"2026-12-01T00:00:00Z","endTime":"2026-12-01T00:00:00Z",
             "hcLastModified":"2026-12-01T00:00:00Z"},"samples":[%s]}
            """;
    private static final String SAMPLE = """
            {"sampleTime":"%s","bpm":60}
            """;

    private String reject(int limit, String body, boolean knownLength, int status) throws Exception {
        var writer = mock(BatchWriter.class);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var mvc = MockMvcBuilders.standaloneSetup(new BatchController(factory, writer, limit))
                    .setControllerAdvice(new ApiErrors()).build();
            var result = mvc.perform(context -> {
                var request = new MockHttpServletRequest(context, "POST", "/api/v1/batches") {
                    @Override public int getContentLength() { return knownLength ? super.getContentLength() : -1; }
                    @Override public long getContentLengthLong() { return getContentLength(); }
                };
                request.setAttribute(DeviceAuthentication.DEVICE_ID, 1L);
                request.setContentType(MediaType.APPLICATION_JSON_VALUE);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                request.setContent(bytes);
                if (knownLength) request.addHeader("Content-Length", bytes.length);
                else request.addHeader("Transfer-Encoding", "chunked");
                return request;
            }).andReturn().getResponse();
            assertThat(result.getStatus()).as(result.getContentAsString()).isEqualTo(status);
            assertThat(result.getContentType()).startsWith("application/problem+json");
            verifyNoInteractions(writer);
            return result.getContentAsString();
        }
    }

    @Test
    void oversizedInvalidJsonGets413WithAndWithoutContentLength() throws Exception {
        for (boolean knownLength : new boolean[]{true, false}) {
            reject(128, "x".repeat(129), knownLength, 413);
            reject(128, "x".repeat(128), knownLength, 400);
        }
    }

    @Test
    void tinyJsonPiecesCannotFillTheMemory() throws Exception {
        // About 1 MB of text that would become hundreds of megabytes of objects.
        String stages = "{}" + ",{}".repeat(350_000);
        reject(2_097_152, "{\"batchId\":\"7dc47440-252e-4c4b-a1b9-54d677540fcb\",\"items\":[{\"type\":"
                + "\"hc_sleep_upsert\",\"stages\":[" + stages + "]}]}", true, 400);
    }

    @Test
    void manyInvalidSamplesStopAtAnIndexedFieldError() throws Exception {
        String record = HR.formatted("{}" + ",{}".repeat(9_999));
        String body = BATCH.formatted(String.join(",", Collections.nCopies(5, record)));
        var writer = mock(BatchWriter.class);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var mvc = MockMvcBuilders.standaloneSetup(new BatchController(factory, writer, 2_097_152))
                    .setControllerAdvice(new ApiErrors())
                    .defaultRequest(post("/api/v1/batches").requestAttr(DeviceAuthentication.DEVICE_ID, 1L)
                            .contentType(MediaType.APPLICATION_JSON)).build();
            org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(5), () -> {
                var result = mvc.perform(post("/api/v1/batches").content(body))
                        .andExpect(status().isBadRequest()).andReturn();
                assertThat(result.getResponse().getContentAsString()).contains("items[0].samples[0].");
            });
            verifyNoInteractions(writer);
            String valid = HR.formatted(SAMPLE.formatted("2026-12-01T00:00:00Z"));
            mvc.perform(post("/api/v1/batches").content(BATCH.formatted(valid))).andExpect(status().isOk());
            verify(writer).apply(eq(1L), any(), any());
        }
    }

    @Test
    void manyInvalidAppCountsAreRefusedQuickly() throws Exception {
        String focus = """
                {"type":"focus_session","sessionId":"7dc47440-252e-4c4b-a1b9-54d677540fcb",
                 "startedAt":"2026-12-01T00:00:00Z","endedAt":"2026-12-01T00:25:00Z","zoneOffsetS":0,
                 "plannedMinutes":25,"outcome":"completed","startedBy":"watch","distractionsPerApp":{%s}}
                """;
        for (int[] shape : new int[][]{{3000, 1}, {400, 50}}) { // one huge item, then many medium ones
            var apps = new StringBuilder("\"a\":-1");
            for (int i = 0; i < shape[0]; i++) apps.append(",\"a").append(i).append("\":-1");
            String items = String.join(",", java.util.Collections.nCopies(shape[1], focus.formatted(apps)));
            org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(5), () ->
                    assertThat(reject(2_097_152, "{\"batchId\":\"7dc47440-252e-4c4b-a1b9-54d677540fcb\",\"items\":[" + items + "]}",
                            true, 400)).contains("distractionsPerApp"));
        }
    }

    @Test
    void tooManyItemsAreRefusedBeforeEachOneIsChecked() throws Exception {
        String items = "null" + ",null".repeat(1000);
        assertThat(reject(2_097_152, "{\"batchId\":\"7dc47440-252e-4c4b-a1b9-54d677540fcb\",\"items\":[" + items + "]}", true, 400))
                .contains("items size must be between 1 and 1000");
    }

    @Test
    void nulInJsonKeysAndValuesIdentifiesTheItemAndField() throws Exception {
        String sleep = """
                {"type":"hc_sleep_upsert","hcId":"sleep","startTime":"2026-12-01T00:00:00Z",
                 "endTime":"2026-12-01T08:00:00Z","hcLastModified":"2026-12-02T00:00:00Z",
                 "dataOrigin":"test","stages":[%s]}
                """;
        for (String stages : new String[]{"{\"bad\\u0000key\":1}", "{\"label\":\"bad\\u0000value\"}"}) {
            assertThat(reject(2048, BATCH.formatted(sleep.formatted(stages)), true, 400))
                    .contains("items[0].stages");
        }
        String focus = """
                {"type":"focus_session","sessionId":"7dc47440-252e-4c4b-a1b9-54d677540fcb",
                 "startedAt":"2026-12-01T00:00:00Z","endedAt":"2026-12-01T00:25:00Z","zoneOffsetS":0,
                 "plannedMinutes":25,"outcome":"completed","distractionsPerApp":{%s},"startedBy":"watch"}
                """;
        for (String apps : new String[]{"\"bad\\u0000key\":1", "\"app\":\"1\\u0000\""}) {
            assertThat(reject(2048, BATCH.formatted(focus.formatted(apps)), true, 400))
                    .contains("items[0].distractionsPerApp");
        }
    }

    @Test
    void rejectsTooManySamplesPerRecordAndAcrossBatch() throws Exception {
        Instant start = Instant.parse("2026-12-01T00:00:00Z");
        String samples = IntStream.range(0, 10_000)
                .mapToObj(i -> SAMPLE.formatted(start.plusNanos(i * 1_000L)))
                .collect(Collectors.joining(","));
        String extra = SAMPLE.formatted(start.plusSeconds(1));
        String oversized = HR.formatted(samples + "," + extra);
        assertThat(reject(8 << 20, BATCH.formatted(oversized), true, 400)).contains("items[0].samples", "10000");
        String fiveFull = String.join(",", Collections.nCopies(5, HR.formatted(samples)));
        assertThat(reject(8 << 20, BATCH.formatted(fiveFull + "," + HR.formatted(extra)), true, 400))
                .contains("50000");
    }
}

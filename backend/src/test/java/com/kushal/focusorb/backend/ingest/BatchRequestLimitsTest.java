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
import static org.mockito.Mockito.verifyNoInteractions;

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
            var mvc = MockMvcBuilders.standaloneSetup(new BatchController(factory.getValidator(), writer, limit))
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

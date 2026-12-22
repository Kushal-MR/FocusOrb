package com.kushal.focusorb.backend.sleep;

import com.kushal.focusorb.backend.TestcontainersConfiguration;
import com.kushal.focusorb.backend.device.DeviceCredentials;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class NightsApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired DeviceCredentials devices;
    String token;

    @BeforeEach
    void reset() {
        jdbc.sql("TRUNCATE TABLE device CASCADE").update();
        token = devices.register("test phone", DeviceCredentials.Scope.ALL);
    }

    @Test
    void readsLiveSessionsAndPulseAfterIngestion() throws Exception {
        ingest(sleep("earlier-night", "06T18:00", "06T22:00"),
                sleep("first", "08T17:30", "08T21:00"), sleep("overlap", "08T18:00", "08T19:00"),
                sleep("second", "08T21:38", "09T00:30"), sleep("nap", "09T08:00", "09T09:00"),
                sleep("deleted-night", "09T10:45", "09T19:00"),
                pulse("first-pulse", "08T18:30", 60), pulse("second-pulse", "08T21:38", 72),
                pulse("split-gap", "08T21:20", 30), pulse("nap-pulse", "09T08:30", 35),
                pulse("deleted-pulse", "08T20:00", 20), pulse("at-wake", "09T00:30", 40));
        ingest(deletion("sleep", "deleted-night"), deletion("heart_rate", "deleted-pulse"));

        mvc.perform(get("/api/v1/nights").param("days", "3").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].date").value("2026-12-07"))
                .andExpect(jsonPath("$[0].night.hr.min").value(nullValue()))
                .andExpect(jsonPath("$[0].night.hr.avg").value(nullValue()))
                .andExpect(jsonPath("$[0].night.hr.samples").value(0))
                .andExpect(jsonPath("$[1].date").value("2026-12-08"))
                .andExpect(jsonPath("$[1].night").value(nullValue()))
                .andExpect(jsonPath("$[1].naps", hasSize(0)))
                .andExpect(jsonPath("$[2].date").value("2026-12-09"))
                .andExpect(jsonPath("$[2].night.start").value("2026-12-08T17:30:00Z"))
                .andExpect(jsonPath("$[2].night.end").value("2026-12-09T00:30:00Z"))
                .andExpect(jsonPath("$[2].night.startOffsetS").value(19_800))
                .andExpect(jsonPath("$[2].night.endOffsetS").value(19_800))
                .andExpect(jsonPath("$[2].night.asleepMinutes").value(382))
                .andExpect(jsonPath("$[2].night.inBedMinutes").value(420))
                .andExpect(jsonPath("$[2].night.sessionCount").value(3))
                .andExpect(jsonPath("$[2].night.hr.min").value(60))
                .andExpect(jsonPath("$[2].night.hr.avg").value(66.0))
                .andExpect(jsonPath("$[2].night.hr.samples").value(2))
                .andExpect(jsonPath("$[2].naps", hasSize(1)))
                .andExpect(jsonPath("$[2].naps[0].start").value("2026-12-09T08:00:00Z"))
                .andExpect(jsonPath("$[2].naps[0].end").value("2026-12-09T09:00:00Z"))
                .andExpect(jsonPath("$[2].naps[0].minutes").value(60));
    }

    @Test
    void keepsTheWholeBlockEvenWhenASplitFallsOutsideTheInitialMargin() throws Exception {
        ingest(sleep("before-margin", "06T20:00", "06T23:30"),
                sleep("day-one", "07T00:15", "08T00:00"),
                sleep("day-two", "08T00:30", "09T00:00"), sleep("day-three", "09T00:30", "09T06:00"), pulse("early-pulse", "06T22:00", 64));

        mvc.perform(get("/api/v1/nights").param("days", "1").param("to", "2026-12-09")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].night.start").value("2026-12-06T20:00:00Z"))
                .andExpect(jsonPath("$[0].night.sessionCount").value(4))
                .andExpect(jsonPath("$[0].night.hr.min").value(64));
    }

    @Test
    void readingsAtTheSameInstantCountOnceAsTheirAverage() throws Exception {
        // The phone does the same, so both show one number for one night.
        ingest(sleep("night", "08T18:00", "09T00:30"), pulse("one", "08T20:00", 60),
                pulse("same-time", "08T20:00", 71), pulse("later", "08T20:02", 90));
        mvc.perform(get("/api/v1/nights").param("days", "1").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(jsonPath("$[0].night.hr.min").value(65.5))
                .andExpect(jsonPath("$[0].night.hr.avg").value(77.75))
                .andExpect(jsonPath("$[0].night.hr.samples").value(2));
    }

    @Test
    void aBrokenDaysLongSessionDoesNotHideRealNights() throws Exception {
        ingest(sleep("broken", "01T00:00", "20T00:00"));
        mvc.perform(get("/api/v1/nights").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        ingest(sleep("real", "08T18:00", "09T00:30"));
        mvc.perform(get("/api/v1/nights").param("days", "1").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(jsonPath("$[0].date").value("2026-12-09"))
                .andExpect(jsonPath("$[0].night.sessionCount").value(1));
    }

    @Test
    void defaultDateIsLatestLocalDateEvenWhenTheLatestUtcEndHasAnEarlierLocalDate() throws Exception {
        ingest(sleep("ends-local-ninth", "08T16:00", "08T21:00"),
                sleep("ends-local-eighth", "08T23:00", "09T04:00").replace("19800", "-36000"));

        mvc.perform(get("/api/v1/nights").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(14)))
                .andExpect(jsonPath("$[12].date").value("2026-12-08"))
                .andExpect(jsonPath("$[12].night.end").value("2026-12-09T04:00:00Z"))
                .andExpect(jsonPath("$[13].date").value("2026-12-09"))
                .andExpect(jsonPath("$[13].night.end").value("2026-12-08T21:00:00Z"));
    }

    @Test
    void emptyArchiveHasNoDefaultAnchorButAnExplicitDateStillReturnsRows() throws Exception {
        mvc.perform(get("/api/v1/nights").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/nights").param("days", "90").param("to", "2026-12-09")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(90)))
                .andExpect(jsonPath("$[89].date").value("2026-12-09"))
                .andExpect(jsonPath("$[89].night").value(nullValue()));
    }

    @ParameterizedTest
    @CsvSource({"days, 0", "days, 91", "days, 1.5", "days, ''", "to, 2026-02-30", "to, 2026-12-09Z"})
    void invalidParametersReturnProblemJson(String parameter, String value) throws Exception {
        mvc.perform(get("/api/v1/nights").param(parameter, value).header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail", containsString(parameter)));
    }

    @Test
    void nightsRequireAnActiveBearerToken() throws Exception {
        assertUnauthorized(null);
        assertUnauthorized("Bearer unknown");
        jdbc.sql("UPDATE device SET revoked_at = now()").update();
        assertUnauthorized(bearer());
    }

    @Test
    void dashboardAndItsAssetsArePublic() throws Exception {
        // MockMvc records the welcome-page forward. Inspect the forwarded resource too.
        mvc.perform(get("/").accept(MediaType.TEXT_HTML)).andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));
        mvc.perform(get("/index.html")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("<title>FocusOrb Sleep</title>")));
        mvc.perform(get("/app.js")).andExpect(status().isOk());
        mvc.perform(get("/style.css")).andExpect(status().isOk());
        mvc.perform(get("/README.md")).andExpect(status().isNotFound());
    }

    private void assertUnauthorized(String credential) throws Exception {
        var request = get("/api/v1/nights");
        if (credential != null) request.header(HttpHeaders.AUTHORIZATION, credential);
        mvc.perform(request).andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    private String bearer() {
        return "Bearer " + token;
    }

    private void ingest(String... items) throws Exception {
        String body = """
                {"batchId":"%s","items":[%s]}
                """.formatted(UUID.randomUUID(), String.join(",", items));
        mvc.perform(post("/api/v1/batches").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    private static String sleep(String id, String start, String end) {
        return """
                {"type":"hc_sleep_upsert","hcId":"%s","startTime":"2026-12-%s:00Z",
                 "endTime":"2026-12-%s:00Z","startZoneOffsetS":19800,"endZoneOffsetS":19800,
                 "dataOrigin":"test","hcLastModified":"2026-12-10T00:00:00Z"}
                """.formatted(id, start, end);
    }

    private static String pulse(String id, String time, int bpm) {
        String instant = "2026-12-" + time + ":00Z";
        return """
                {"type":"hc_heart_rate_upsert","record":{"hcId":"%s","startTime":"%s","endTime":"%s",
                 "dataOrigin":"test","hcLastModified":"2026-12-10T00:00:00Z"},
                 "samples":[{"sampleTime":"%s","bpm":%d}]}
                """.formatted(id, instant, instant, instant, bpm);
    }

    private static String deletion(String type, String id) {
        return """
                {"type":"hc_delete","recordType":"%s","hcId":"%s","observedAt":"2026-12-11T00:00:00Z"}
                """.formatted(type, id);
    }
}

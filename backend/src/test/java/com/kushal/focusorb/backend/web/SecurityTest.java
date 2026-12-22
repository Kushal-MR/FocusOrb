package com.kushal.focusorb.backend.web;

import com.kushal.focusorb.backend.TestcontainersConfiguration;
import com.kushal.focusorb.backend.device.DeviceCredentials;
import com.kushal.focusorb.backend.device.DeviceCredentials.Scope;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class SecurityTest {
    @Autowired org.springframework.context.ApplicationContext context;
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired DeviceCredentials devices;

    @BeforeEach
    void reset() {
        jdbc.sql("TRUNCATE TABLE device CASCADE").update();
    }

    private ResultActions read(String token) throws Exception {
        var request = get("/api/v1/nights");
        if (token != null) request.header("Authorization", "Bearer " + token);
        return mvc.perform(request);
    }

    private ResultActions upload(String token) throws Exception {
        String body = """
                {"batchId":"%s","items":[{"type":"sync_gap","recordType":"sleep",
                 "windowStart":"2026-12-01T00:00:00Z","windowEnd":"2026-12-02T00:00:00Z"}]}
                """.formatted(UUID.randomUUID());
        return mvc.perform(post("/api/v1/batches").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Authorization", "Bearer " + token));
    }

    private static void expectBrowserProtections(ResultActions result) throws Exception {
        result.andExpect(header().string("Content-Security-Policy", SecurityHeaders.POLICY))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void everyKindOfResponseCarriesTheBrowserProtections() throws Exception {
        expectBrowserProtections(mvc.perform(get("/index.html")).andExpect(status().isOk()));
        expectBrowserProtections(mvc.perform(get("/app.js")).andExpect(status().isOk()));
        expectBrowserProtections(read(null).andExpect(status().isUnauthorized()));
        expectBrowserProtections(read(devices.register("browser", Scope.READ)).andExpect(status().isOk()));
        expectBrowserProtections(mvc.perform(get("/no-such-page")).andExpect(status().isNotFound()));
        expectBrowserProtections(mvc.perform(get("/actuator/health")).andExpect(status().isOk()));
    }

    @Test
    void thePolicyAllowsOnlyThisSitesOwnFilesAndNoFraming() {
        assertThat(SecurityHeaders.POLICY).contains("default-src 'none'", "script-src 'self'",
                "frame-ancestors 'none'", "base-uri 'none'").doesNotContain("unsafe");
    }

    @Test
    void onlyHealthIsExposedAmongTheDiagnostics() throws Exception {
        mvc.perform(get("/actuator/info")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/env")).andExpect(status().isNotFound());
    }

    @Test
    void nothingReadsAFormOrFileBodyBeforeTheTokenCheck() {
        // Both would load a body of any size into memory for a caller without a token.
        assertThat(context.getBeansOfType(org.springframework.web.filter.FormContentFilter.class)).isEmpty();
        assertThat(context.getBeansOfType(org.springframework.web.multipart.MultipartResolver.class)).isEmpty();
    }

    @Test
    void aReadTokenCannotUpload() throws Exception {
        String token = devices.register("browser", Scope.READ);
        read(token).andExpect(status().isOk());
        upload(token).andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT count(*) FROM upload_batch").query(Integer.class).single()).isZero();
    }

    @Test
    void anUploadTokenCannotRead() throws Exception {
        String token = devices.register("phone", Scope.UPLOAD);
        upload(token).andExpect(status().isOk());
        read(token).andExpect(status().isForbidden());
    }

    @Test
    void aTokenFromBeforeScopesKeepsBothRights() throws Exception {
        String token = devices.register("old phone", Scope.ALL);
        upload(token).andExpect(status().isOk());
        read(token).andExpect(status().isOk());
    }

    @Test
    void registeringANameAgainReplacesItsTokenButKeepsTheDevice() throws Exception {
        String old = devices.register("phone", Scope.ALL);
        long id = devices.authenticate(old).orElseThrow().id();
        // A duplicate from before names were unique among working tokens.
        jdbc.sql("INSERT INTO device (id, name, token_hash, scope) OVERRIDING SYSTEM VALUE VALUES (0, 'phone', '\\x07', 'all')").update();
        String fresh = devices.register("phone", Scope.UPLOAD);
        assertThat(jdbc.sql("SELECT count(*) FROM device WHERE revoked_at IS NULL").query(Integer.class).single()).isOne();
        read(old).andExpect(status().isUnauthorized());
        assertThat(devices.authenticate(fresh)).contains(new DeviceCredentials.Device(id, Scope.UPLOAD));
    }

    @Test
    void aRevokedNameGetsANewDevice() {
        String lost = devices.register("phone", Scope.UPLOAD);
        long id = devices.authenticate(lost).orElseThrow().id();
        jdbc.sql("UPDATE device SET revoked_at = now()").update();
        assertThat(devices.authenticate(devices.register("phone", Scope.UPLOAD)).orElseThrow().id()).isNotEqualTo(id);
        assertThat(devices.authenticate(lost)).isEmpty();
    }

    @Test
    void aRevokedTokenIsRefusedEverywhere() throws Exception {
        String token = devices.register("lost phone", Scope.ALL);
        jdbc.sql("UPDATE device SET revoked_at = now()").update();
        read(token).andExpect(status().isUnauthorized());
        upload(token).andExpect(status().isUnauthorized());
    }

    @Test
    void theDatabaseOnlyAcceptsKnownScopes() {
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO device (name, token_hash, scope) VALUES ('x', '\\x00', 'admin')
                """).update()).hasMessageContaining("ck_device_scope");
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO device (name, token_hash) VALUES ('x', '\\x01')
                """).update()).hasMessageContaining("column \"scope\"");
    }

    @Test
    void scopeWordsAreStrict() {
        assertThat(Scope.parse("read")).isEqualTo(Scope.READ);
        assertThat(Scope.parse("upload")).isEqualTo(Scope.UPLOAD);
        assertThat(Scope.parse("all")).isEqualTo(Scope.ALL);
        assertThatThrownBy(() -> Scope.parse("READ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Scope.parse("admin")).isInstanceOf(IllegalArgumentException.class);
    }
}

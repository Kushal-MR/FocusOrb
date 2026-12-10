package com.kushal.focusorb.backend.device;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class DeviceCredentials {
    private final JdbcClient jdbc;

    public DeviceCredentials(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String register(String name) {
        if (name.isBlank()) throw new IllegalArgumentException("Device name is required");
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        jdbc.sql("INSERT INTO device (name, token_hash) VALUES (?, ?)")
                .param(name).param(tokenHash(token)).update();
        return token;
    }

    public Optional<Long> authenticate(String token) {
        return jdbc.sql("SELECT id FROM device WHERE token_hash = ? AND revoked_at IS NULL")
                .param(tokenHash(token)).query(Long.class).optional();
    }

    private static byte[] tokenHash(String token) {
        // Hash the text sent on the wire so the phone never needs to decode its credential.
        return sha256(token.getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The Java runtime must supply SHA-256", e);
        }
    }
}

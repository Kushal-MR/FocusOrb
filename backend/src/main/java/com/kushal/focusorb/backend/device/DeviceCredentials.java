package com.kushal.focusorb.backend.device;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceCredentials {
    private final JdbcClient jdbc;

    public DeviceCredentials(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * What a token may do. The phone only uploads and a browser only reads, so a token
     * that leaks from one of them cannot be used for the other job. Tokens issued before
     * scopes existed have ALL.
     */
    public enum Scope {
        ALL, UPLOAD, READ;

        public boolean allowsReading() {
            return this != UPLOAD;
        }

        public boolean allowsUploading() {
            return this != READ;
        }

        /** Accepts the lower-case words used on the command line and in the database. */
        public static Scope parse(String text) {
            for (var scope : values()) {
                if (scope.word().equals(text)) return scope;
            }
            throw new IllegalArgumentException("Device scope must be upload, read or all");
        }

        String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record Device(long id, Scope scope) {}

    /**
     * Returns a new token. Only its hash is stored, so it cannot be shown again.
     *
     * A name that is already in use gets its token replaced. Keeping the same device row
     * matters: a phone may still be waiting to hear that its last upload arrived, and the
     * server only recognises that upload when it comes from the same device.
     */
    @Transactional
    public String register(String name, Scope scope) {
        if (name.isBlank()) throw new IllegalArgumentException("Device name is required");
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        int replaced = jdbc.sql("""
                UPDATE device SET token_hash = ?, scope = ? WHERE id =
                    (SELECT max(id) FROM device WHERE name = ? AND revoked_at IS NULL)
                """).param(tokenHash(token)).param(scope.word()).param(name).update();
        if (replaced == 0) jdbc.sql("INSERT INTO device (name, token_hash, scope) VALUES (?, ?, ?)")
                .param(name).param(tokenHash(token)).param(scope.word()).update();
        // Older versions allowed the same name twice. Only the new token may keep working.
        jdbc.sql("UPDATE device SET revoked_at = now() WHERE name = ? AND revoked_at IS NULL AND token_hash <> ?")
                .param(name).param(tokenHash(token)).update();
        return token;
    }

    public Optional<Device> authenticate(String token) {
        return jdbc.sql("SELECT id, scope FROM device WHERE token_hash = ? AND revoked_at IS NULL")
                .param(tokenHash(token))
                .query((row, number) -> new Device(row.getLong("id"), Scope.parse(row.getString("scope"))))
                .optional();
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

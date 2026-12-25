package com.stressguard.users;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Storage of activation tokens (only their SHA-256). Methods run inside the caller's transaction. */
@Component
class OneTimeTokenStore {

    record Row(UUID id, UUID orgId, UUID userId, String purpose, Instant expiresAt, Instant usedAt) {
    }

    private final JdbcClient jdbc;

    OneTimeTokenStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insertActivation(UUID orgId, UUID userId, String tokenHash, Instant expiresAt) {
        jdbc.sql("INSERT INTO one_time_tokens (org_id, user_id, purpose, token_hash, expires_at)"
                        + " VALUES (:org, :user, 'ACTIVATION', :hash, :expires)")
                .param("org", orgId).param("user", userId).param("hash", tokenHash)
                .param("expires", Timestamp.from(expiresAt)).update();
    }

    Optional<Row> findByHash(String tokenHash) {
        return jdbc.sql("SELECT id, org_id, user_id, purpose, expires_at, used_at FROM one_time_tokens WHERE token_hash = :hash")
                .param("hash", tokenHash)
                .query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("org_id", UUID.class),
                        rs.getObject("user_id", UUID.class), rs.getString("purpose"),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getTimestamp("used_at") == null ? null : rs.getTimestamp("used_at").toInstant()))
                .optional();
    }

    /** Marks the token used. Exactly one caller can win, which makes a token single-use even under a race. */
    boolean markUsed(UUID id) {
        return jdbc.sql("UPDATE one_time_tokens SET used_at = now() WHERE id = :id AND used_at IS NULL")
                .param("id", id).update() == 1;
    }
}

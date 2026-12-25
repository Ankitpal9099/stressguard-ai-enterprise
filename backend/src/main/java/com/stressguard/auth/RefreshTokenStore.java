package com.stressguard.auth;

import com.stressguard.shared.web.ClientInfo;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Storage of refresh tokens. Only the SHA-256 of a token is stored. All methods run inside the caller's
 * transaction and need the caller to have set the tenant context.
 */
@Component
class RefreshTokenStore {

    record Row(UUID id, UUID orgId, UUID userId, UUID familyId, Instant expiresAt, Instant familyExpiresAt,
               Instant usedAt, Instant revokedAt) {
    }

    private final JdbcClient jdbc;

    RefreshTokenStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID id, UUID orgId, UUID userId, UUID familyId, String tokenHash, Instant expiresAt,
                Instant familyExpiresAt, ClientInfo client) {
        jdbc.sql("INSERT INTO refresh_tokens (id, org_id, user_id, family_id, token_hash, expires_at, family_expires_at,"
                        + " user_agent, ip) VALUES (:id, :org, :user, :family, :hash, :expires, :familyExpires, :ua, :ip)")
                .param("id", id).param("org", orgId).param("user", userId).param("family", familyId)
                .param("hash", tokenHash).param("expires", Timestamp.from(expiresAt))
                .param("familyExpires", Timestamp.from(familyExpiresAt))
                .param("ua", client.userAgent()).param("ip", client.ip())
                .update();
    }

    Optional<Row> findByHash(String tokenHash) {
        return jdbc.sql("SELECT id, org_id, user_id, family_id, expires_at, family_expires_at, used_at, revoked_at"
                        + " FROM refresh_tokens WHERE token_hash = :hash")
                .param("hash", tokenHash)
                .query((rs, n) -> new Row(
                        rs.getObject("id", UUID.class), rs.getObject("org_id", UUID.class),
                        rs.getObject("user_id", UUID.class), rs.getObject("family_id", UUID.class),
                        rs.getTimestamp("expires_at").toInstant(), rs.getTimestamp("family_expires_at").toInstant(),
                        instant(rs.getTimestamp("used_at")), instant(rs.getTimestamp("revoked_at"))))
                .optional();
    }

    /** Claims a token for rotation. Exactly one caller can win, even when two requests arrive together. */
    boolean markUsed(UUID id, UUID replacedBy) {
        return jdbc.sql("UPDATE refresh_tokens SET used_at = now(), replaced_by = :replacedBy"
                        + " WHERE id = :id AND used_at IS NULL AND revoked_at IS NULL")
                .param("id", id).param("replacedBy", replacedBy).update() == 1;
    }

    void revokeFamily(UUID familyId) {
        jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE family_id = :family AND revoked_at IS NULL")
                .param("family", familyId).update();
    }

    void revokeAllForUser(UUID userId) {
        jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = :user AND revoked_at IS NULL")
                .param("user", userId).update();
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}

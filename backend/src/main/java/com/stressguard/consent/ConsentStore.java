package com.stressguard.consent;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads and appends consent decisions. Rows are never changed: the newest row per purpose is the current state. */
@Component
class ConsentStore {

    record Row(ConsentPurpose purpose, boolean granted, String policyVersion, java.time.Instant createdAt) {
    }

    private final JdbcClient jdbc;

    ConsentStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> latestPerPurpose(UUID userId) {
        return jdbc.sql("""
                        SELECT DISTINCT ON (purpose) purpose, granted, policy_version, created_at
                        FROM consent_records WHERE user_id = :user ORDER BY purpose, id DESC
                        """)
                .param("user", userId)
                .query((rs, n) -> new Row(ConsentPurpose.valueOf(rs.getString("purpose")), rs.getBoolean("granted"),
                        rs.getString("policy_version"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    Optional<Row> latest(UUID userId, ConsentPurpose purpose) {
        return jdbc.sql("""
                        SELECT purpose, granted, policy_version, created_at
                        FROM consent_records WHERE user_id = :user AND purpose = :purpose ORDER BY id DESC LIMIT 1
                        """)
                .param("user", userId).param("purpose", purpose.name())
                .query((rs, n) -> new Row(ConsentPurpose.valueOf(rs.getString("purpose")), rs.getBoolean("granted"),
                        rs.getString("policy_version"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    void append(UUID orgId, UUID userId, ConsentPurpose purpose, boolean granted, String policyVersion, String ip) {
        jdbc.sql("""
                        INSERT INTO consent_records (org_id, user_id, purpose, granted, policy_version, ip)
                        VALUES (:org, :user, :purpose, :granted, :version, :ip)
                        """)
                .param("org", orgId).param("user", userId).param("purpose", purpose.name())
                .param("granted", granted).param("version", policyVersion).param("ip", ip)
                .update();
    }
}

package com.stressguard.audit;

import com.stressguard.shared.web.PageResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
class AuditLogReader {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AuditLogReader(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** @param org null = every organisation the database policy lets this context see */
    @Transactional(readOnly = true)
    PageResponse<AuditLogResponse> read(UUID org, String action, Instant from, Instant to, int page, int size) {
        int limit = Math.min(Math.max(size, 1), PageResponse.MAX_SIZE);
        int pageNumber = Math.max(page, 0);
        String where = " WHERE (CAST(:org AS uuid) IS NULL OR org_id = CAST(:org AS uuid))"
                + " AND (CAST(:action AS varchar) IS NULL OR action = CAST(:action AS varchar))"
                + " AND (CAST(:from AS timestamptz) IS NULL OR created_at >= CAST(:from AS timestamptz))"
                + " AND (CAST(:to AS timestamptz) IS NULL OR created_at < CAST(:to AS timestamptz))";
        Timestamp fromTs = from == null ? null : Timestamp.from(from);
        Timestamp toTs = to == null ? null : Timestamp.from(to);

        long total = jdbc.sql("SELECT count(*) FROM audit_logs" + where)
                .param("org", org).param("action", action).param("from", fromTs).param("to", toTs)
                .query(Long.class).single();

        List<AuditLogResponse> items = jdbc.sql("SELECT id, org_id, actor_user_id, action, entity_type, entity_id, outcome,"
                        + " ip, created_at, CAST(details AS text) AS details FROM audit_logs" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("org", org).param("action", action).param("from", fromTs).param("to", toTs)
                .param("limit", limit).param("offset", pageNumber * limit)
                .query((rs, n) -> new AuditLogResponse(
                        rs.getLong("id"),
                        rs.getObject("org_id", UUID.class),
                        rs.getObject("actor_user_id", UUID.class),
                        rs.getString("action"),
                        rs.getString("entity_type"),
                        rs.getString("entity_id"),
                        rs.getString("outcome"),
                        rs.getString("ip"),
                        rs.getTimestamp("created_at").toInstant(),
                        json.readValue(rs.getString("details"), MAP)))
                .list();
        return new PageResponse<>(items, pageNumber, limit, total, (int) Math.ceil(total / (double) limit));
    }
}

package com.stressguard.analysis;

import com.stressguard.analysis.AnalysisDtos.ModelRef;
import com.stressguard.analysis.AnalysisDtos.PredictionResponse;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL for stored results and the model cards. Every statement names the person; the database policy filters the same way. */
@Component
class PredictionStore {

    record RegisteredModel(UUID id, String status, boolean clinicallyValidated) {
    }

    private static final String FILTER = """
             WHERE p.user_id = :user
               AND (CAST(:from AS timestamptz) IS NULL OR p.window_start >= CAST(:from AS timestamptz))
               AND (CAST(:to AS timestamptz) IS NULL OR p.window_start < CAST(:to AS timestamptz))
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    PredictionStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<RegisteredModel> model(String name, String version) {
        return jdbc.sql("SELECT id, status, clinically_validated FROM model_versions WHERE name = :name AND version = :version")
                .param("name", name).param("version", version)
                .query((rs, n) -> new RegisteredModel(rs.getObject("id", UUID.class), rs.getString("status"), rs.getBoolean("clinically_validated")))
                .optional();
    }

    UUID insert(UUID orgId, UUID userId, UUID modelId, EngineAnswer.Prediction p, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO stress_predictions (id, org_id, user_id, model_version_id, window_start, window_end, stress_index,
                            level, confidence, data_basis, input_record_count, explanation, created_at)
                        VALUES (:id, :org, :user, :model, :start, :end, :index, :level, :confidence, :basis, :count,
                            CAST(:explanation AS jsonb), :created)
                        """)
                .param("id", id).param("org", orgId).param("user", userId).param("model", modelId)
                .param("start", utc(p.windowStart())).param("end", utc(p.windowEnd()))
                .param("index", p.stressIndex()).param("level", p.level()).param("confidence", p.confidence())
                .param("basis", p.dataBasis()).param("count", p.inputRecordCount())
                .param("explanation", json.writeValueAsString(p.explanation()))
                .param("created", utc(createdAt))
                .update();
        return id;
    }

    List<PredictionResponse> page(UUID userId, Instant from, Instant to, int limit, long offset) {
        return jdbc.sql("""
                        SELECT p.id, p.window_start, p.window_end, p.stress_index, p.level, p.confidence, p.data_basis, p.input_record_count,
                               p.explanation, p.created_at, m.name AS model_name, m.version AS model_version, m.clinically_validated
                        FROM stress_predictions p JOIN model_versions m ON m.id = p.model_version_id""" + FILTER
                        + " ORDER BY p.window_start DESC, p.id LIMIT :limit OFFSET :offset")
                .param("user", userId).param("from", from == null ? null : utc(from)).param("to", to == null ? null : utc(to))
                .param("limit", limit).param("offset", offset)
                .query(this::map).list();
    }

    long count(UUID userId, Instant from, Instant to) {
        return jdbc.sql("SELECT count(*) FROM stress_predictions p" + FILTER)
                .param("user", userId).param("from", from == null ? null : utc(from)).param("to", to == null ? null : utc(to))
                .query(Long.class).single();
    }

    int deleteAll(UUID userId) {
        return jdbc.sql("DELETE FROM stress_predictions WHERE user_id = :user").param("user", userId).update();
    }

    private PredictionResponse map(ResultSet rs, int rowNum) throws SQLException {
        JsonNode explanation = json.readTree(rs.getString("explanation"));
        BigDecimal index = rs.getBigDecimal("stress_index");
        return new PredictionResponse(rs.getObject("id", UUID.class),
                rs.getObject("window_start", OffsetDateTime.class).toInstant(), rs.getObject("window_end", OffsetDateTime.class).toInstant(),
                index, rs.getString("level"), rs.getBigDecimal("confidence"), rs.getString("data_basis"), rs.getInt("input_record_count"),
                new ModelRef(rs.getString("model_name"), rs.getString("model_version"), rs.getBoolean("clinically_validated")),
                explanation, rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}

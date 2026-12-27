package com.stressguard.biometrics;

import com.stressguard.biometrics.BiometricDtos.BiometricResponse;
import com.stressguard.biometrics.BiometricDtos.BiometricSample;
import com.stressguard.biometrics.BiometricDtos.DailySummaryResponse;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** SQL for biometric summaries. Every statement names the person; the database policy filters the same way. */
@Component
class BiometricStore {

    private static final String INSERT = """
            INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, window_seconds, heart_rate_bpm,
                hrv_rmssd_ms, respiration_rate_bpm, skin_temperature_c, eda_microsiemens, steps, quality_score)
            VALUES (:org, :user, :device, :source, :at, :window, :hr, :hrv, :resp, :temp, :eda, :steps, :quality)
            ON CONFLICT ON CONSTRAINT biometric_records_natural_key DO NOTHING
            """;

    private static final String FILTER = """
             WHERE user_id = :user
               AND (CAST(:from AS timestamptz) IS NULL OR recorded_at >= CAST(:from AS timestamptz))
               AND (CAST(:to AS timestamptz) IS NULL OR recorded_at < CAST(:to AS timestamptz))
               AND (CAST(:source AS varchar) IS NULL OR source = :source)
               AND (CAST(:device AS uuid) IS NULL OR device_id = CAST(:device AS uuid))
            """;

    private final JdbcClient jdbc;

    BiometricStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns true when the row was new, false when the same device and window had been stored already. */
    boolean insertIfNew(UUID orgId, UUID userId, BiometricSample s, int windowSeconds) {
        return jdbc.sql(INSERT)
                .param("org", orgId).param("user", userId).param("device", s.deviceId())
                .param("source", s.source().name()).param("at", utc(s.recordedAt())).param("window", windowSeconds)
                .param("hr", s.heartRateBpm()).param("hrv", s.hrvRmssdMs()).param("resp", s.respirationRateBpm())
                .param("temp", s.skinTemperatureC()).param("eda", s.edaMicrosiemens()).param("steps", s.steps())
                .param("quality", s.qualityScore())
                .update() == 1;
    }

    List<BiometricResponse> page(UUID userId, Instant from, Instant to, BiometricSource source, UUID deviceId, int limit, long offset) {
        return filtered(jdbc.sql("""
                        SELECT id, recorded_at, window_seconds, source, device_id, heart_rate_bpm, hrv_rmssd_ms,
                               respiration_rate_bpm, skin_temperature_c, eda_microsiemens, steps, quality_score, received_at
                        FROM biometric_records""" + FILTER + " ORDER BY recorded_at DESC, id LIMIT :limit OFFSET :offset")
                .param("limit", limit).param("offset", offset), userId, from, to, source, deviceId)
                .query(BiometricStore::map).list();
    }

    long count(UUID userId, Instant from, Instant to, BiometricSource source, UUID deviceId) {
        return filtered(jdbc.sql("SELECT count(*) FROM biometric_records" + FILTER), userId, from, to, source, deviceId)
                .query(Long.class).single();
    }

    private static JdbcClient.StatementSpec filtered(JdbcClient.StatementSpec spec, UUID userId, Instant from, Instant to,
                                                     BiometricSource source, UUID deviceId) {
        return spec.param("user", userId).param("from", from == null ? null : utc(from)).param("to", to == null ? null : utc(to))
                .param("source", source == null ? null : source.name()).param("device", deviceId == null ? null : deviceId.toString());
    }

    /**
     * The newest summaries of one person in [from, to], newest first, of ONE data family: real (MEASURED, USER_ENTERED
     * and the gaps of real devices) or simulated (SIMULATED and the gaps of simulator devices). The two families are
     * never mixed, and a gap is counted with the family of the device that recorded it.
     */
    List<BiometricResponse> newestOfFamily(UUID userId, Instant from, Instant to, boolean simulated, int limit) {
        String family = simulated
                ? "(b.source = 'SIMULATED' OR (b.source = 'UNAVAILABLE' AND d.device_type = 'SIMULATOR'))"
                : "(b.source IN ('MEASURED', 'USER_ENTERED') OR (b.source = 'UNAVAILABLE' AND (d.id IS NULL OR d.device_type <> 'SIMULATOR')))";
        String sql = "SELECT b.id, b.recorded_at, b.window_seconds, b.source, b.device_id, b.heart_rate_bpm, b.hrv_rmssd_ms, "
                + "b.respiration_rate_bpm, b.skin_temperature_c, b.eda_microsiemens, b.steps, b.quality_score, b.received_at "
                + "FROM biometric_records b LEFT JOIN devices d ON d.id = b.device_id "
                + "WHERE b.user_id = :user AND b.recorded_at >= :from AND b.recorded_at <= :to AND " + family
                + " ORDER BY b.recorded_at DESC, b.id LIMIT :limit";
        return jdbc.sql(sql)
                .param("user", userId).param("from", utc(from)).param("to", utc(to)).param("limit", limit)
                .query(BiometricStore::map).list();
    }

    /** "day|SOURCE" of every daily summary of this person in the range: those days are closed for new records. */
    Set<String> rolledUpDays(UUID userId, LocalDate from, LocalDate to) {
        Set<String> out = new HashSet<>();
        jdbc.sql("SELECT day, source FROM biometric_daily_summaries WHERE user_id = :user AND day BETWEEN :from AND :to")
                .param("user", userId).param("from", from).param("to", to)
                .query((rs, n) -> rs.getObject("day", LocalDate.class) + "|" + rs.getString("source"))
                .list().forEach(out::add);
        return out;
    }

    List<DailySummaryResponse> dailyPage(UUID userId, LocalDate from, LocalDate to, BiometricSource source, int limit, long offset) {
        return dailyFiltered(jdbc.sql("""
                        SELECT day, source, sample_count, heart_rate_avg, heart_rate_min, heart_rate_max, hrv_rmssd_avg_ms,
                               respiration_rate_avg, skin_temperature_avg_c, eda_avg_microsiemens, steps_total, quality_avg
                        FROM biometric_daily_summaries""" + DAILY_FILTER + " ORDER BY day DESC, source LIMIT :limit OFFSET :offset")
                .param("limit", limit).param("offset", offset), userId, from, to, source)
                .query(BiometricStore::mapDaily).list();
    }

    long dailyCount(UUID userId, LocalDate from, LocalDate to, BiometricSource source) {
        return dailyFiltered(jdbc.sql("SELECT count(*) FROM biometric_daily_summaries" + DAILY_FILTER), userId, from, to, source)
                .query(Long.class).single();
    }

    private static final String DAILY_FILTER = """
             WHERE user_id = :user
               AND (CAST(:from AS date) IS NULL OR day >= CAST(:from AS date))
               AND (CAST(:to AS date) IS NULL OR day <= CAST(:to AS date))
               AND (CAST(:source AS varchar) IS NULL OR source = :source)
            """;

    private static JdbcClient.StatementSpec dailyFiltered(JdbcClient.StatementSpec spec, UUID userId, LocalDate from, LocalDate to,
                                                          BiometricSource source) {
        return spec.param("user", userId).param("from", from).param("to", to).param("source", source == null ? null : source.name());
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static BiometricResponse map(ResultSet rs, int rowNum) throws SQLException {
        return new BiometricResponse(rs.getObject("id", UUID.class), rs.getObject("recorded_at", OffsetDateTime.class).toInstant(),
                rs.getInt("window_seconds"), BiometricSource.valueOf(rs.getString("source")), rs.getObject("device_id", UUID.class),
                integer(rs, "heart_rate_bpm"), rs.getBigDecimal("hrv_rmssd_ms"), rs.getBigDecimal("respiration_rate_bpm"),
                rs.getBigDecimal("skin_temperature_c"), rs.getBigDecimal("eda_microsiemens"), integer(rs, "steps"),
                rs.getBigDecimal("quality_score"), rs.getObject("received_at", OffsetDateTime.class).toInstant());
    }

    private static DailySummaryResponse mapDaily(ResultSet rs, int rowNum) throws SQLException {
        BigDecimal steps = rs.getBigDecimal("steps_total");
        return new DailySummaryResponse(rs.getObject("day", LocalDate.class), BiometricSource.valueOf(rs.getString("source")),
                rs.getInt("sample_count"), rs.getBigDecimal("heart_rate_avg"), integer(rs, "heart_rate_min"), integer(rs, "heart_rate_max"),
                rs.getBigDecimal("hrv_rmssd_avg_ms"), rs.getBigDecimal("respiration_rate_avg"), rs.getBigDecimal("skin_temperature_avg_c"),
                rs.getBigDecimal("eda_avg_microsiemens"), steps == null ? null : steps.longValueExact(), rs.getBigDecimal("quality_avg"));
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}

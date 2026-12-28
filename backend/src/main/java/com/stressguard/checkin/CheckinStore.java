package com.stressguard.checkin;

import com.stressguard.checkin.CheckinDtos.CheckinRequest;
import com.stressguard.checkin.CheckinDtos.CheckinResponse;
import com.stressguard.checkin.CheckinDtos.Saved;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** SQL for the daily check-in. Every statement names the person; the database policy filters the same way. */
@Component
class CheckinStore {

    private static final String COLUMNS = "day, sleep_hours, sleep_quality, mood, source, created_at, updated_at";

    private static final String UPSERT = """
            INSERT INTO wellness_checkins (org_id, user_id, day, sleep_hours, sleep_quality, mood)
            VALUES (:org, :user, :day, :hours, :quality, :mood)
            ON CONFLICT ON CONSTRAINT wellness_checkins_key DO UPDATE
               SET sleep_hours = EXCLUDED.sleep_hours, sleep_quality = EXCLUDED.sleep_quality, mood = EXCLUDED.mood,
                   version = wellness_checkins.version + 1, updated_at = now()
            RETURNING """ + " " + COLUMNS + ", (xmax = 0) AS created";

    private static final String FILTER = """
             WHERE user_id = :user
               AND (CAST(:from AS date) IS NULL OR day >= CAST(:from AS date))
               AND (CAST(:to AS date) IS NULL OR day <= CAST(:to AS date))
            """;

    private final JdbcClient jdbc;

    CheckinStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds the day or replaces it. {@code created} tells which one happened. */
    Saved upsert(UUID orgId, UUID userId, LocalDate day, CheckinRequest request) {
        return jdbc.sql(UPSERT)
                .param("org", orgId).param("user", userId).param("day", day)
                .param("hours", request.sleepHours()).param("quality", request.sleepQuality()).param("mood", request.mood())
                .query((rs, n) -> new Saved(map(rs, n), rs.getBoolean("created")))
                .single();
    }

    List<CheckinResponse> page(UUID userId, LocalDate from, LocalDate to, int limit, long offset) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM wellness_checkins" + FILTER + " ORDER BY day DESC LIMIT :limit OFFSET :offset")
                .param("user", userId).param("from", from).param("to", to).param("limit", limit).param("offset", offset)
                .query(CheckinStore::map).list();
    }

    long count(UUID userId, LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT count(*) FROM wellness_checkins" + FILTER)
                .param("user", userId).param("from", from).param("to", to)
                .query(Long.class).single();
    }

    /** Returns true when a day was removed. */
    boolean delete(UUID userId, LocalDate day) {
        return jdbc.sql("DELETE FROM wellness_checkins WHERE user_id = :user AND day = :day")
                .param("user", userId).param("day", day).update() == 1;
    }

    private static CheckinResponse map(ResultSet rs, int rowNum) throws SQLException {
        int quality = rs.getInt("sleep_quality");
        Integer sleepQuality = rs.wasNull() ? null : quality;
        int mood = rs.getInt("mood");
        Integer moodValue = rs.wasNull() ? null : mood;
        return new CheckinResponse(rs.getObject("day", LocalDate.class), rs.getBigDecimal("sleep_hours"), sleepQuality, moodValue,
                rs.getString("source"), rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}

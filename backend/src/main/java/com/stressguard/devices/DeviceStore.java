package com.stressguard.devices;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** SQL for devices. Every statement names the person; the database policy would filter the same way. */
@Component
class DeviceStore {

    record Row(UUID id, String name, DeviceType type, String manufacturer, String model, DeviceStatus status,
               Instant lastSeenAt, Instant createdAt, Instant revokedAt) {
    }

    private static final String COLUMNS = "id, name, device_type, manufacturer, model, status, last_seen_at, created_at, revoked_at";

    private final JdbcClient jdbc;

    DeviceStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Row insert(UUID orgId, UUID userId, String name, DeviceType type, String manufacturer, String model) {
        return jdbc.sql("INSERT INTO devices (org_id, user_id, name, device_type, manufacturer, model) "
                        + "VALUES (:org, :user, :name, :type, :manufacturer, :model) RETURNING " + COLUMNS)
                .param("org", orgId).param("user", userId).param("name", name).param("type", type.name())
                .param("manufacturer", manufacturer).param("model", model)
                .query(DeviceStore::map).single();
    }

    Optional<Row> find(UUID id, UUID userId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM devices WHERE id = :id AND user_id = :user")
                .param("id", id).param("user", userId).query(DeviceStore::map).optional();
    }

    List<Row> findAll(Collection<UUID> ids, UUID userId) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM devices WHERE user_id = :user AND id IN (:ids)")
                .param("user", userId).param("ids", ids).query(DeviceStore::map).list();
    }

    List<Row> page(UUID userId, DeviceStatus status, DeviceType type, int limit, long offset) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM devices WHERE user_id = :user"
                        + " AND (CAST(:status AS varchar) IS NULL OR status = :status)"
                        + " AND (CAST(:type AS varchar) IS NULL OR device_type = :type)"
                        + " ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset")
                .param("user", userId).param("status", status == null ? null : status.name())
                .param("type", type == null ? null : type.name()).param("limit", limit).param("offset", offset)
                .query(DeviceStore::map).list();
    }

    long count(UUID userId, DeviceStatus status, DeviceType type) {
        return jdbc.sql("SELECT count(*) FROM devices WHERE user_id = :user"
                        + " AND (CAST(:status AS varchar) IS NULL OR status = :status)"
                        + " AND (CAST(:type AS varchar) IS NULL OR device_type = :type)")
                .param("user", userId).param("status", status == null ? null : status.name())
                .param("type", type == null ? null : type.name())
                .query(Long.class).single();
    }

    /** Only an active device can be renamed. Returns the number of rows changed. */
    int rename(UUID id, UUID userId, String name) {
        return jdbc.sql("UPDATE devices SET name = :name, version = version + 1, updated_at = now() "
                        + "WHERE id = :id AND user_id = :user AND status = 'ACTIVE'")
                .param("name", name).param("id", id).param("user", userId).update();
    }

    int revoke(UUID id, UUID userId) {
        return jdbc.sql("UPDATE devices SET status = 'REVOKED', revoked_at = now(), version = version + 1, updated_at = now() "
                        + "WHERE id = :id AND user_id = :user AND status = 'ACTIVE'")
                .param("id", id).param("user", userId).update();
    }

    void markSeen(Collection<UUID> ids, UUID userId) {
        if (!ids.isEmpty()) {
            jdbc.sql("UPDATE devices SET last_seen_at = now(), updated_at = now() WHERE user_id = :user AND id IN (:ids)")
                    .param("user", userId).param("ids", ids).update();
        }
    }

    private static Row map(ResultSet rs, int rowNum) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getString("name"), DeviceType.valueOf(rs.getString("device_type")),
                rs.getString("manufacturer"), rs.getString("model"), DeviceStatus.valueOf(rs.getString("status")),
                instant(rs, "last_seen_at"), instant(rs, "created_at"), instant(rs, "revoked_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}

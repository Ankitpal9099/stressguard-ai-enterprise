package com.stressguard.users;

import com.stressguard.orgs.OrgStatus;
import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Role;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Plain-SQL reads and writes for sign-in. Each method needs the tenant context to be set by the caller first. */
@Component
class UserAuthTx {

    record LoginKey(UUID userId, UUID orgId) {
    }

    private final JdbcClient jdbc;

    UserAuthTx(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Run under TenantContext.forLogin(email): the database lets exactly that e-mail be read. */
    @Transactional(readOnly = true)
    Optional<LoginKey> keyByEmail(String email) {
        return jdbc.sql("SELECT id, org_id FROM users WHERE email = :email").param("email", email)
                .query((rs, n) -> new LoginKey(rs.getObject("id", UUID.class), rs.getObject("org_id", UUID.class)))
                .optional();
    }

    /** Run under TenantContext.forOrg(orgId). */
    @Transactional(readOnly = true)
    Optional<UserAuthView> view(UUID userId, UUID orgId) {
        return jdbc.sql("""
                        SELECT u.id, u.org_id, u.email, u.display_name, u.password_hash, u.role_code, u.status, u.branch_id,
                               u.department_id, u.failed_login_count, u.locked_until, u.password_changed_at,
                               o.type AS org_type, o.status AS org_status
                        FROM users u JOIN organizations o ON o.id = u.org_id
                        WHERE u.id = :id AND u.org_id = :org
                        """)
                .param("id", userId).param("org", orgId)
                .query((rs, n) -> new UserAuthView(
                        rs.getObject("id", UUID.class),
                        rs.getObject("org_id", UUID.class),
                        OrgType.valueOf(rs.getString("org_type")),
                        OrgStatus.valueOf(rs.getString("org_status")),
                        rs.getString("email"),
                        rs.getString("display_name"),
                        rs.getString("password_hash"),
                        Role.valueOf(rs.getString("role_code")),
                        UserStatus.valueOf(rs.getString("status")),
                        rs.getObject("branch_id", UUID.class),
                        rs.getObject("department_id", UUID.class),
                        rs.getInt("failed_login_count"),
                        rs.getTimestamp("locked_until") == null ? null : rs.getTimestamp("locked_until").toInstant(),
                        rs.getTimestamp("password_changed_at") == null ? null : rs.getTimestamp("password_changed_at").toInstant()))
                .optional();
    }

    /**
     * Adds one failed attempt and locks the account until {@code lockUntil} when the limit is reached.
     * Times come from the application clock (the same clock that later checks them). Returns the new count.
     */
    @Transactional
    int addFailedLogin(UUID userId, int maxFailures, Instant lockUntil) {
        return jdbc.sql("""
                        UPDATE users SET
                            failed_login_count = failed_login_count + 1,
                            locked_until = CASE WHEN failed_login_count + 1 >= :max THEN :until ELSE locked_until END,
                            version = version + 1, updated_at = now()
                        WHERE id = :id
                        RETURNING failed_login_count
                        """)
                .param("max", maxFailures).param("until", Timestamp.from(lockUntil)).param("id", userId)
                .query(Integer.class).single();
    }

    @Transactional
    void markSuccessfulLogin(UUID userId) {
        jdbc.sql("UPDATE users SET failed_login_count = 0, locked_until = NULL, last_login_at = now(),"
                        + " version = version + 1, updated_at = now() WHERE id = :id")
                .param("id", userId).update();
    }

    @Transactional
    void replacePassword(UUID userId, String passwordHash, Instant at) {
        jdbc.sql("UPDATE users SET password_hash = :hash, password_changed_at = :at, failed_login_count = 0,"
                        + " locked_until = NULL, version = version + 1, updated_at = now() WHERE id = :id")
                .param("hash", passwordHash).param("at", Timestamp.from(at)).param("id", userId).update();
    }

    /** Sets the first password of an invited person and activates them. False when they were not waiting for it. */
    @Transactional
    boolean activate(UUID userId, String passwordHash, Instant at) {
        return jdbc.sql("UPDATE users SET password_hash = :hash, status = 'ACTIVE', password_changed_at = :at,"
                        + " failed_login_count = 0, version = version + 1, updated_at = now()"
                        + " WHERE id = :id AND status = 'INVITED'")
                .param("hash", passwordHash).param("at", Timestamp.from(at)).param("id", userId).update() == 1;
    }
}

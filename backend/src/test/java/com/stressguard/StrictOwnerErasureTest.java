package com.stressguard;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Database;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * The erasure on a database like a managed host's: the migration owner is NOT a superuser, so row-level security
 * applies to the owner as well (the tables are FORCEd). The ordinary test database has a superuser owner that
 * ignores every policy, which would hide a policy that wrongly blocks an erasure. This test closes that gap:
 * it migrates a brand-new database as a plain, non-superuser role and erases a person through the application role.
 */
class StrictOwnerErasureTest {

    private static final String PW = "strict-owner-test-only-pw";

    @Test
    void anErasureWorksAndStaysNarrowWhenRowLevelSecurityBindsTheOwnerToo() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String owner = "strict_owner_" + suffix;
        String db = "strict_db_" + suffix;
        try (Connection c = Database.owner(); Statement s = c.createStatement()) {
            s.execute("CREATE ROLE " + owner + " LOGIN PASSWORD '" + PW + "' NOSUPERUSER NOBYPASSRLS NOCREATEROLE");
            s.execute("CREATE DATABASE " + db + " OWNER " + owner);
        }
        String url = Database.POSTGRES.getJdbcUrl().replaceFirst("/stressguard(?=\\?|$)", "/" + db);
        try {
            Flyway.configure().dataSource(url, owner, PW).placeholders(Map.of("app_role", Database.APP))
                    .locations("classpath:db/migration").load().migrate();

            UUID leavingOrg = UUID.randomUUID(), leaving = UUID.randomUUID();
            UUID stayingOrg = UUID.randomUUID(), staying = UUID.randomUUID();
            try (Connection strict = DriverManager.getConnection(url, owner, PW)) {
                assertThat(Database.count(strict, "SELECT count(*) FROM pg_roles WHERE rolname = current_user AND (rolsuper OR rolbypassrls)"))
                        .as("the migration owner of this database is an ordinary role").isZero();
                seed(strict, leavingOrg, leaving);
                seed(strict, stayingOrg, staying);
            }

            try (Connection app = DriverManager.getConnection(url, Database.APP, Database.APP_PASSWORD);
                 Connection admin = DriverManager.getConnection(url, Database.OWNER, Database.OWNER_PASSWORD)) {
                for (String table : new String[] {"biometric_records", "biometric_daily_summaries", "devices", "consent_records", "wellness_checkins"}) {
                    assertThat(Database.count(admin, "SELECT count(*) FROM " + table + " WHERE user_id = ?", leaving)).as(table + " before").isEqualTo(1);
                }

                // somebody else's context: refused, and nothing happens
                Database.asContext(app, Map.of("org", stayingOrg.toString(), "user", staying.toString()));
                assertThat(erasureFails(app, leaving)).isEqualTo("42501");
                assertThat(Database.count(admin, "SELECT count(*) FROM users WHERE id = ?", leaving)).isEqualTo(1);

                // the person's own context: erased, although row-level security applies to the owner who runs the function
                Database.asContext(app, Map.of("org", leavingOrg.toString(), "user", leaving.toString()));
                String answer;
                try (PreparedStatement ps = app.prepareStatement("SELECT erase_person(?)::text")) {
                    ps.setObject(1, leaving);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        answer = rs.getString(1);
                    }
                }
                assertThat(answer).contains("\"biometricRecords\": 1").contains("\"consentRecords\": 1").contains("\"checkins\": 1").contains("\"organisationAnonymised\": true");

                for (String table : new String[] {"biometric_records", "biometric_daily_summaries", "devices", "consent_records", "wellness_checkins"}) {
                    assertThat(Database.count(admin, "SELECT count(*) FROM " + table + " WHERE user_id = ?", leaving)).as(table + " after").isZero();
                    assertThat(Database.count(admin, "SELECT count(*) FROM " + table + " WHERE user_id = ?", staying)).as(table + " of the other person").isEqualTo(1);
                }
                assertThat(Database.count(admin, "SELECT count(*) FROM users WHERE id = ?", leaving)).isZero();
                assertThat(Database.count(admin, "SELECT count(*) FROM users WHERE id = ?", staying)).isEqualTo(1);
                assertThat(Database.count(admin, "SELECT count(*) FROM organizations WHERE id = ? AND name = 'Erased account' AND status = 'SUSPENDED'", leavingOrg)).isEqualTo(1);
                assertThat(Database.count(admin, "SELECT count(*) FROM organizations WHERE id = ? AND name <> 'Erased account'", stayingOrg)).isEqualTo(1);
            }
        } finally {
            try (Connection c = Database.owner(); Statement s = c.createStatement()) {
                s.execute("DROP DATABASE IF EXISTS " + db + " WITH (FORCE)");
                s.execute("DROP ROLE IF EXISTS " + owner);
            }
        }
    }

    private static String erasureFails(Connection app, UUID person) throws SQLException {
        try (PreparedStatement ps = app.prepareStatement("SELECT erase_person(?)")) {
            ps.setObject(1, person);
            ps.execute();
            return "NOT REFUSED";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** One person with a device, a consent, a reading, a sleep and mood check-in and a daily summary, written the way the application would. */
    private static void seed(Connection c, UUID org, UUID user) throws SQLException {
        Database.asContext(c, Map.of("org", org.toString(), "user", user.toString()));
        update(c, "INSERT INTO organizations (id, name, slug, type) VALUES (?, 'Strict Test (personal)', ?, 'PERSONAL')", org, "strict-" + org);
        update(c, "INSERT INTO users (id, org_id, email, display_name, password_hash, role_code, status) VALUES (?, ?, ?, 'Strict Person', 'x', 'INDIVIDUAL', 'ACTIVE')",
                user, org, user + "@example.test");
        UUID device = UUID.randomUUID();
        update(c, "INSERT INTO devices (id, org_id, user_id, name, device_type) VALUES (?, ?, ?, 'Band', 'BLE_HEART_RATE_BAND')", device, org, user);
        update(c, "INSERT INTO consent_records (org_id, user_id, purpose, granted, policy_version) VALUES (?, ?, 'BIOMETRIC_PROCESSING', true, '1')", org, user);
        update(c, "INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, heart_rate_bpm, quality_score) "
                + "VALUES (?, ?, ?, 'MEASURED', now(), 70, 0.9)", org, user, device);
        update(c, "INSERT INTO wellness_checkins (org_id, user_id, day, sleep_hours, sleep_quality, mood) VALUES (?, ?, current_date, 7.5, 4, 3)", org, user);
        // daily summaries are written by the retention job only
        Database.asContext(c, Map.of("org", org.toString(), "user", user.toString(), "job", "RETENTION"));
        update(c, "INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count, heart_rate_avg) "
                + "VALUES (?, ?, current_date, 'MEASURED', 1, 70)", org, user);
        Database.asContext(c, Map.of());
    }

    private static void update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            assertThat(ps.executeUpdate()).as(sql).isEqualTo(1);
        }
    }
}

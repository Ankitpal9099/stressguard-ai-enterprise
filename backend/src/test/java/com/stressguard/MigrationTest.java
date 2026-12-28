package com.stressguard;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Database;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;

/**
 * "Migrations apply to an empty database and upgrade cleanly." Each test builds its own brand-new database, so the result
 * does not depend on what other tests did.
 */
class MigrationTest {

    /** The sixteen tables of the specification (section 12). */
    static final List<String> SPECIFIED_TABLES = List.of("users", "organizations", "branches", "departments", "roles", "permissions",
            "devices", "biometric_records", "stress_predictions", "user_baselines", "wellness_recommendations", "notifications",
            "reports", "audit_logs", "consent_records", "model_versions");

    /** Tables added by Phase 5 (V4). */
    private static final List<String> V4_TABLES = List.of("devices", "consent_records", "biometric_records", "biometric_daily_summaries",
            "stress_predictions", "user_baselines", "wellness_recommendations", "notifications", "reports", "model_versions");

    private static String freshDatabase(String prefix) throws SQLException {
        String name = prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        try (Connection c = Database.owner(); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + name);
        }
        return Database.POSTGRES.getJdbcUrl().replaceFirst("/stressguard(?=\\?|$)", "/" + name);
    }

    private static Flyway flyway(String url, String target) {
        var config = Flyway.configure()
                .dataSource(url, Database.OWNER, Database.OWNER_PASSWORD)
                .placeholders(Map.of("app_role", Database.APP))
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, Database.OWNER, Database.OWNER_PASSWORD);
    }

    private static List<String> query(String url, String sql, Object... params) throws SQLException {
        try (Connection c = connect(url); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                List<String> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
                return out;
            }
        }
    }

    private static void execute(String url, String sql, Object... params) throws SQLException {
        try (Connection c = connect(url); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }

    private static long count(String url, String sql, Object... params) throws SQLException {
        return Long.parseLong(query(url, sql, params).get(0));
    }

    // ------------------------------------------------------------------------------------ empty database

    @Test
    void anEmptyDatabaseMigratesToTheLatestVersionInOneGo() throws Exception {
        String url = freshDatabase("mig_empty");
        var result = flyway(url, null).migrate();

        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).as("V1 to V9").isEqualTo(9);
        assertThat(result.targetSchemaVersion).isEqualTo("9");
        assertThat(flyway(url, null).info().pending()).isEmpty();
        flyway(url, null).validate();   // what is applied matches the files: nothing was edited afterwards
    }

    @Test
    void theSixteenTablesOfTheSpecificationAllExist() throws Exception {
        String url = freshDatabase("mig_tables");
        flyway(url, null).migrate();
        List<String> tables = query(url, "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE'");
        assertThat(tables).containsAll(SPECIFIED_TABLES);
    }

    @Test
    void everyTableHasAPrimaryKey() throws Exception {
        String url = freshDatabase("mig_pk");
        flyway(url, null).migrate();
        assertThat(query(url, """
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind = 'r' AND c.relname <> 'flyway_schema_history'
                  AND NOT EXISTS (SELECT 1 FROM pg_constraint k WHERE k.conrelid = c.oid AND k.contype = 'p')""")).isEmpty();
    }

    @Test
    void everyForeignKeyOfAPhase5TableHasAnIndexThatStartsWithItsFirstColumn() throws Exception {
        String url = freshDatabase("mig_idx");
        flyway(url, null).migrate();
        String tables = String.join("','", V4_TABLES);
        // Foreign keys to organisations are left out: an organisation is never deleted, so the lookup is never needed.
        assertThat(query(url, """
                SELECT c.conrelid::regclass || '.' || c.conname FROM pg_constraint c
                WHERE c.contype = 'f' AND c.connamespace = 'public'::regnamespace
                  AND c.conrelid::regclass::text IN ('%s')
                  AND c.confrelid::regclass::text <> 'organizations'
                  AND NOT EXISTS (SELECT 1 FROM pg_index i WHERE i.indrelid = c.conrelid AND i.indkey[0] = c.conkey[1])
                """.formatted(tables))).as("foreign keys without a supporting index").isEmpty();
    }

    @Test
    void linksBetweenTenantTablesAreCompositeSoTheyCannotLeaveTheOrganisationOrThePerson() throws Exception {
        String url = freshDatabase("mig_fk");
        flyway(url, null).migrate();
        assertThat(query(url, """
                SELECT c.conrelid::regclass || '.' || c.conname FROM pg_constraint c
                WHERE c.contype = 'f' AND c.connamespace = 'public'::regnamespace
                  AND c.confrelid::regclass::text IN ('users', 'branches', 'departments', 'devices', 'stress_predictions')
                  AND cardinality(c.conkey) < 2""")).as("single-column links to people or structure").isEmpty();
    }

    @Test
    void everyTableWithAnOrgIdHasItNotNullAndForcedRowLevelSecurity() throws Exception {
        String url = freshDatabase("mig_rls");
        flyway(url, null).migrate();
        assertThat(query(url, """
                SELECT a.attrelid::regclass::text FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid
                WHERE a.attname = 'org_id' AND NOT a.attisdropped AND c.relkind = 'r' AND c.relnamespace = 'public'::regnamespace
                  AND a.attrelid::regclass::text <> 'audit_logs' AND NOT a.attnotnull""")).as("org_id that may be empty").isEmpty();
        assertThat(query(url, """
                SELECT c.relname FROM pg_class c WHERE c.relnamespace = 'public'::regnamespace AND c.relkind = 'r'
                  AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attname = 'org_id' AND NOT a.attisdropped)
                  AND NOT (c.relrowsecurity AND c.relforcerowsecurity)""")).isEmpty();
    }

    @Test
    void theApplicationRoleOwnsNothingAndHasNoDeleteWhereTheApplicationNeverDeletes() throws Exception {
        String url = freshDatabase("mig_grants");
        flyway(url, null).migrate();
        // DELETE is granted on these tables and no others (branches and departments: structure; the two biometric tables: retention job;
        // stress_predictions: the person deletes their own results, V7; wellness_checkins: the person deletes their own day, V9)
        assertThat(query(url, """
                SELECT table_name FROM information_schema.role_table_grants
                WHERE grantee = ? AND privilege_type = 'DELETE' AND table_schema = 'public' ORDER BY 1""", Database.APP))
                .containsExactly("biometric_daily_summaries", "biometric_records", "branches", "departments", "stress_predictions", "wellness_checkins");
        assertThat(query(url, "SELECT count(*) FROM pg_tables WHERE schemaname = 'public' AND tableowner = ?", Database.APP)).containsExactly("0");
    }

    // ------------------------------------------------------------------------------------ upgrade

    @Test
    void upgradingFromVersion3KeepsEveryExistingRowAndAddsTheNewTablesEmpty() throws Exception {
        String url = freshDatabase("mig_upgrade");
        var first = flyway(url, "3").migrate();
        assertThat(first.targetSchemaVersion).isEqualTo("3");
        assertThat(query(url, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'devices'")).containsExactly("0");

        // data as the Phase 3 application left it
        UUID org = UUID.randomUUID();
        UUID branch = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        execute(url, "INSERT INTO organizations (id, name, slug, type) VALUES (?, 'Upgrade Co', ?, 'COMPANY')", org, "up-" + org.toString().substring(0, 12));
        execute(url, "INSERT INTO branches (id, org_id, name) VALUES (?, ?, 'North')", branch, org);
        execute(url, "INSERT INTO users (id, org_id, email, display_name, role_code, status, branch_id) VALUES (?, ?, ?, 'Old User', 'EMPLOYEE', 'INVITED', ?)",
                user, org, "old-" + user + "@example.test", branch);
        execute(url, "INSERT INTO audit_logs (org_id, actor_user_id, action, outcome) VALUES (?, ?, 'OLD_EVENT', 'SUCCESS')", org, user);
        execute(url, "INSERT INTO refresh_tokens (org_id, user_id, family_id, token_hash, expires_at, family_expires_at) "
                + "VALUES (?, ?, gen_random_uuid(), ?, now() + interval '1 day', now() + interval '1 day')", org, user, "c".repeat(64));
        long permissionsBefore = count(url, "SELECT count(*) FROM role_permissions");
        List<String> rolePermissionsBefore = query(url, "SELECT role_code || ':' || permission_code FROM role_permissions ORDER BY 1");

        var upgrade = flyway(url, null).migrate();

        assertThat(upgrade.success).isTrue();
        assertThat(upgrade.migrationsExecuted).as("V4, V5, V6, V7, V8 and V9").isEqualTo(6);
        assertThat(upgrade.initialSchemaVersion).isEqualTo("3");
        assertThat(upgrade.targetSchemaVersion).isEqualTo("9");

        // nothing that existed was lost or changed
        assertThat(query(url, "SELECT display_name || '/' || role_code || '/' || status FROM users WHERE id = ?", user)).containsExactly("Old User/EMPLOYEE/INVITED");
        assertThat(query(url, "SELECT name FROM branches WHERE id = ?", branch)).containsExactly("North");
        assertThat(count(url, "SELECT count(*) FROM audit_logs WHERE action = 'OLD_EVENT'")).isEqualTo(1);
        assertThat(count(url, "SELECT count(*) FROM refresh_tokens WHERE user_id = ?", user)).isEqualTo(1);
        assertThat(query(url, "SELECT role_code || ':' || permission_code FROM role_permissions ORDER BY 1")).containsAll(rolePermissionsBefore);
        assertThat(count(url, "SELECT count(*) FROM role_permissions")).as("only the new permissions were added: 4 (V6), 3 (V7), 2 (V8) and 3 (V9), each for five roles").isEqualTo(permissionsBefore + 5 * 4 + 5 * 3 + 5 * 2 + 5 * 3);

        // the new tables exist, are empty, and an old person can use them at once
        for (String table : V4_TABLES) {
            // model_versions is the one exception: V7 registers the model card of the AI engine (data, not a person's row)
            assertThat(count(url, "SELECT count(*) FROM " + table)).as(table).isEqualTo("model_versions".equals(table) ? 1 : 0);
        }
        assertThat(query(url, "SELECT name || ' ' || version || ' ' || status || ' ' || clinically_validated FROM model_versions"))
                .containsExactly("personal-baseline-deviation 1.0.0 ACTIVE false");
        execute(url, "INSERT INTO devices (org_id, user_id, name, device_type) VALUES (?, ?, 'Band', 'BLE_HEART_RATE_BAND')", org, user);
        execute(url, "INSERT INTO consent_records (org_id, user_id, purpose, granted, policy_version) VALUES (?, ?, 'BIOMETRIC_PROCESSING', true, '1')", org, user);
        assertThat(count(url, "SELECT count(*) FROM devices WHERE user_id = ?", user)).isEqualTo(1);
        // V9: the check-in table exists, is empty, and an old person can write to it at once
        assertThat(count(url, "SELECT count(*) FROM wellness_checkins")).isZero();
        execute(url, "INSERT INTO wellness_checkins (org_id, user_id, day, sleep_hours, mood) VALUES (?, ?, current_date, 7.5, 4)", org, user);
        assertThat(query(url, "SELECT source || '/' || sleep_hours || '/' || mood FROM wellness_checkins WHERE user_id = ?", user)).containsExactly("USER_ENTERED/7.50/4");
        assertThat(query(url, "SELECT role_code FROM role_permissions WHERE permission_code = 'CHECKIN_WRITE_OWN' ORDER BY 1"))
                .containsExactly("BRANCH_MANAGER", "EMPLOYEE", "HR_MANAGER", "INDIVIDUAL", "ORG_ADMIN");

        // the new permissions reach exactly the roles that are people in a tenant, and never the Super Admin
        assertThat(query(url, "SELECT role_code FROM role_permissions WHERE permission_code = 'BIOMETRIC_READ_OWN' ORDER BY 1"))
                .containsExactly("BRANCH_MANAGER", "EMPLOYEE", "HR_MANAGER", "INDIVIDUAL", "ORG_ADMIN");
        assertThat(count(url, "SELECT count(*) FROM role_permissions WHERE role_code = 'SUPER_ADMIN' AND permission_code LIKE '%OWN'")).isZero();
        assertThat(count(url, "SELECT count(*) FROM permissions WHERE code LIKE '%BIOMETRIC%' OR code LIKE '%DEVICE%' OR code LIKE '%CONSENT%'")).isEqualTo(4);
    }

    @Test
    void migratingTwiceChangesNothingTheSecondTime() throws Exception {
        String url = freshDatabase("mig_twice");
        flyway(url, null).migrate();
        var again = flyway(url, null).migrate();
        assertThat(again.migrationsExecuted).isZero();
        assertThat(again.success).isTrue();
        assertThat(flyway(url, null).info().applied()).extracting(MigrationInfo::getVersion).extracting(Object::toString)
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");
    }

    @Test
    void theApplicationRoleCannotEvenSeeAnotherPersonsDeviceAfterAnUpgrade() throws Exception {
        // the policies must also be in place when the database was reached by upgrading, not only when built from scratch
        String url = freshDatabase("mig_upgrade_rls");
        flyway(url, "3").migrate();
        UUID org = UUID.randomUUID();
        UUID ann = UUID.randomUUID();
        execute(url, "INSERT INTO organizations (id, name, slug, type) VALUES (?, 'U Co', ?, 'COMPANY')", org, "u-" + org.toString().substring(0, 12));
        execute(url, "INSERT INTO users (id, org_id, email, display_name, role_code, status) VALUES (?, ?, ?, 'Ann', 'EMPLOYEE', 'INVITED')", ann, org, "ann-" + ann + "@example.test");
        flyway(url, null).migrate();
        execute(url, "INSERT INTO devices (org_id, user_id, name, device_type) VALUES (?, ?, 'Band', 'SMARTWATCH')", org, ann);

        try (Connection app = DriverManager.getConnection(url, Database.APP, Database.APP_PASSWORD)) {
            Database.asContext(app, Map.of("org", org.toString()));
            assertThat(Database.count(app, "SELECT count(*) FROM devices")).as("organisation without the person").isZero();
            Database.asContext(app, Map.of("org", org.toString(), "user", ann.toString()));
            assertThat(Database.count(app, "SELECT count(*) FROM devices")).as("the person").isEqualTo(1);
        }
    }
}

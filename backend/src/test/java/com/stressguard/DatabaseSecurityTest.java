package com.stressguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stressguard.support.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Talks to the real PostgreSQL directly, as the restricted application role, WITHOUT the application in between.
 * This proves that tenant isolation does not depend on the Java code being right: even a bug (or a hand-written
 * query) cannot read, move or change another organisation's rows.
 */
class DatabaseSecurityTest {

    private static final String PRIVILEGE = "42501";      // insufficient_privilege / row-level security violation
    private static final String FK_VIOLATION = "23503";

    @BeforeAll
    static void migrate() {
        Database.migrate();
    }

    // ------------------------------------------------------------------------------- seeding (as owner)

    private static UUID org(String name) {
        UUID id = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO organizations (id, name, slug, type) VALUES (?, ?, ?, 'COMPANY')",
                id, name, "t-" + id.toString().substring(0, 12));
        return id;
    }

    private static UUID branch(UUID org, String name) {
        UUID id = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO branches (id, org_id, name) VALUES (?, ?, ?)", id, org, name + "-" + id);
        return id;
    }

    private static UUID user(UUID org, String email) {
        UUID id = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO users (id, org_id, email, display_name, role_code, status) VALUES (?, ?, ?, 'T', 'EMPLOYEE', 'INVITED')",
                id, org, email);
        return id;
    }

    private static Connection asOrg(UUID org) throws SQLException {
        Connection c = Database.app();
        Database.asContext(c, Map.of("org", org.toString()));
        return c;
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            return ps.executeUpdate();
        }
    }

    private static void assertSqlState(Throwable t, String expected) {
        assertThat(t).isInstanceOf(SQLException.class);
        assertThat(((SQLException) t).getSQLState()).as(t.getMessage()).isEqualTo(expected);
    }

    // --------------------------------------------------------------------------- the role is restricted

    @Test
    void applicationRoleIsNotSuperuserNotBypassRlsAndOwnsNothing() throws Exception {
        try (Connection c = Database.app()) {
            assertThat(Database.count(c, "SELECT count(*) FROM pg_roles WHERE rolname = current_user AND NOT rolsuper AND NOT rolbypassrls "
                    + "AND NOT rolcreatedb AND NOT rolcreaterole")).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM pg_tables WHERE schemaname = 'public' AND tableowner = current_user")).isZero();
        }
    }

    @Test
    void everyTenantTableHasRowLevelSecurityEnabledAndForced() {
        // every table that has an org_id column, plus organizations itself (the tenant table)
        List<String> unprotected = Database.ownerQuery("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind = 'r'
                  AND (c.relname = 'organizations' OR EXISTS (SELECT 1 FROM pg_attribute a
                        WHERE a.attrelid = c.oid AND a.attname = 'org_id' AND NOT a.attisdropped))
                  AND NOT (c.relrowsecurity AND c.relforcerowsecurity)
                """);
        assertThat(unprotected).as("tables with org_id but without enabled+forced RLS").isEmpty();

        List<String> protectedTables = Database.ownerQuery("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind = 'r' AND c.relrowsecurity AND c.relforcerowsecurity ORDER BY 1
                """);
        assertThat(protectedTables).containsExactly("audit_logs", "biometric_daily_summaries", "biometric_records", "branches",
                "consent_records", "departments", "devices", "notifications", "one_time_tokens", "organizations",
                "refresh_tokens", "reports", "stress_predictions", "user_baselines", "users", "wellness_checkins", "wellness_recommendations");
    }

    @Test
    void everyPublicTableIsEitherProtectedOrKnownReferenceData() {
        // a new table added by a future migration without RLS must make this test fail on purpose
        List<String> others = Database.ownerQuery("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind = 'r' AND NOT c.relrowsecurity ORDER BY 1
                """);
        // model_versions: the model cards. No personal data, no org_id, read-only for the application role.
        assertThat(others).containsExactlyInAnyOrder("flyway_schema_history", "model_versions", "permissions", "role_permissions", "roles");
    }

    // ------------------------------------------------------------------------------------ fail closed

    @Test
    void noContextSeesNothingAndCannotWrite() throws Exception {
        UUID a = org("Fail Closed A");
        branch(a, "b");
        user(a, "closed-" + UUID.randomUUID() + "@example.test");
        try (Connection c = Database.app()) {
            for (String table : List.of("organizations", "branches", "departments", "users", "refresh_tokens", "one_time_tokens", "audit_logs",
                    "devices", "consent_records", "biometric_records", "biometric_daily_summaries", "stress_predictions", "user_baselines",
                    "wellness_recommendations", "notifications", "reports")) {
                assertThat(Database.count(c, "SELECT count(*) FROM " + table)).as(table + " without context").isZero();
            }
            assertThatThrownBy(() -> update(c, "INSERT INTO branches (org_id, name) VALUES (?, 'x')", a))
                    .satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
    }

    @Test
    void emptyStringSettingsAlsoFailClosed() throws Exception {
        UUID a = org("Empty Setting");
        branch(a, "b");
        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("org", "", "platform", "", "login_email", "", "lookup_hash", ""));
            assertThat(Database.count(c, "SELECT count(*) FROM branches")).isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM organizations")).isZero();
        }
    }

    // ------------------------------------------------------------------------------------ own org only

    @Test
    void orgContextSeesOnlyItsOwnRows() throws Exception {
        UUID a = org("Isolation A");
        UUID b = org("Isolation B");
        UUID branchA = branch(a, "a-branch");
        UUID branchB = branch(b, "b-branch");
        UUID userA = user(a, "ia-" + UUID.randomUUID() + "@example.test");
        UUID userB = user(b, "ib-" + UUID.randomUUID() + "@example.test");

        try (Connection c = asOrg(a)) {
            assertThat(Database.count(c, "SELECT count(*) FROM organizations")).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM organizations WHERE id = ?", a)).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM branches WHERE id = ?", branchA)).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM branches WHERE id = ?", branchB)).isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM branches WHERE org_id = ?", b)).isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM users WHERE id = ?", userA)).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM users WHERE id = ?", userB)).isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM users WHERE org_id <> ?", a)).isZero();
        }
    }

    @Test
    void anotherOrganisationsRowsCannotBeChangedOrDeleted() throws Exception {
        UUID a = org("Write A");
        UUID b = org("Write B");
        UUID branchB = branch(b, "victim");
        UUID userB = user(b, "victim-" + UUID.randomUUID() + "@example.test");

        try (Connection c = asOrg(a)) {
            assertThat(update(c, "UPDATE branches SET name = 'hacked' WHERE id = ?", branchB)).isZero();
            assertThat(update(c, "DELETE FROM branches WHERE id = ?", branchB)).isZero();
            assertThat(update(c, "UPDATE users SET display_name = 'hacked' WHERE id = ?", userB)).isZero();
            assertThat(update(c, "UPDATE organizations SET name = 'hacked' WHERE id = ?", b)).isZero();
        }
        assertThat(Database.ownerQuery("SELECT name FROM branches WHERE id = ?", branchB).get(0)).startsWith("victim");
        assertThat(Database.ownerQuery("SELECT display_name FROM users WHERE id = ?", userB).get(0)).isEqualTo("T");
    }

    @Test
    void rowCannotBeCreatedInAnotherOrganisation() throws Exception {
        UUID a = org("Insert A");
        UUID b = org("Insert B");
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "INSERT INTO branches (org_id, name) VALUES (?, 'planted')", b))
                    .satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThatThrownBy(() -> update(c, "INSERT INTO users (org_id, email, display_name, role_code, status) VALUES (?, ?, 'x', 'EMPLOYEE', 'INVITED')",
                    b, "planted-" + UUID.randomUUID() + "@example.test")).satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThatThrownBy(() -> update(c, "INSERT INTO organizations (id, name, slug, type) VALUES (gen_random_uuid(), 'x', ?, 'COMPANY')",
                    "s-" + UUID.randomUUID())).satisfies(t -> assertSqlState(t, PRIVILEGE)); // an org may only create itself
        }
        assertThat(Database.ownerCount("SELECT count(*) FROM branches WHERE org_id = ?", b)).isZero();
    }

    @Test
    void anOrganisationMayCreateItselfAndNothingElse() throws Exception {
        UUID id = UUID.randomUUID();
        try (Connection c = asOrg(id)) {
            assertThat(update(c, "INSERT INTO organizations (id, name, slug, type) VALUES (?, 'Self', ?, 'COMPANY')", id, "self-" + id.toString().substring(0, 8))).isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------------------ immutable columns

    @Test
    void orgIdOfARowCanNeverBeChanged() throws Exception {
        UUID a = org("Move A");
        UUID b = org("Move B");
        UUID branchA = branch(a, "stays");
        UUID userA = user(a, "stays-" + UUID.randomUUID() + "@example.test");
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "UPDATE branches SET org_id = ? WHERE id = ?", b, branchA)).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "UPDATE users SET org_id = ? WHERE id = ?", b, userA)).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "UPDATE users SET email = 'other@example.test' WHERE id = ?", userA)).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "UPDATE organizations SET type = 'PLATFORM' WHERE id = ?", a)).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
    }

    @Test
    void applicationRoleCannotDeleteWhereTheApplicationNeverDeletes() throws Exception {
        UUID a = org("No Delete");
        UUID u = user(a, "nodelete-" + UUID.randomUUID() + "@example.test");
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "DELETE FROM users WHERE id = ?", u)).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "DELETE FROM organizations WHERE id = ?", a)).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "TRUNCATE users")).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
    }

    // ------------------------------------------------------------------------------------- composite FK

    @Test
    void foreignKeysCannotPointIntoAnotherOrganisation() {
        UUID a = org("FK A");
        UUID b = org("FK B");
        UUID branchB = branch(b, "foreign-branch");
        assertThatThrownBy(() -> Database.ownerUpdate("INSERT INTO users (org_id, email, display_name, role_code, status, branch_id) "
                + "VALUES (?, ?, 'x', 'EMPLOYEE', 'INVITED', ?)", a, "fk-" + UUID.randomUUID() + "@example.test", branchB))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(t -> assertSqlState(rootCause(t), FK_VIOLATION));
        assertThatThrownBy(() -> Database.ownerUpdate("INSERT INTO departments (org_id, branch_id, name) VALUES (?, ?, 'x')", a, branchB))
                .satisfies(t -> assertSqlState(rootCause(t), FK_VIOLATION));
    }

    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    // ----------------------------------------------------------------------------------- platform scope

    @Test
    void platformContextReadsOrganisationsAndAuditButNeverPeopleOrStructure() throws Exception {
        UUID a = org("Platform Scope A");
        UUID b = org("Platform Scope B");
        branch(a, "x");
        user(b, "ps-" + UUID.randomUUID() + "@example.test");
        Database.ownerUpdate("INSERT INTO audit_logs (org_id, action, outcome) VALUES (?, 'TEST_EVENT', 'SUCCESS')", a);

        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("platform", "on"));
            assertThat(Database.count(c, "SELECT count(*) FROM organizations WHERE id IN (?, ?)", a, b)).isEqualTo(2);
            assertThat(Database.count(c, "SELECT count(*) FROM audit_logs WHERE org_id = ?", a)).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM users")).as("platform sees no people").isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM branches")).as("platform sees no branches").isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM refresh_tokens")).isZero();
            assertThat(update(c, "UPDATE organizations SET status = 'SUSPENDED' WHERE id = ?", b)).isEqualTo(1);
            assertThat(update(c, "UPDATE users SET display_name = 'x'")).isZero();
        }
    }

    @Test
    void platformFlagFromOrdinaryContextIsNotSet() throws Exception {
        UUID a = org("No Platform");
        UUID b = org("No Platform B");
        try (Connection c = asOrg(a)) {
            assertThat(Database.count(c, "SELECT count(*) FROM organizations WHERE id = ?", b)).isZero();
            assertThat(update(c, "UPDATE organizations SET status = 'SUSPENDED' WHERE id = ?", b)).isZero();
        }
    }

    // --------------------------------------------------------------------------------- lookup windows

    @Test
    void loginLookupRevealsExactlyOneEmail() throws Exception {
        UUID a = org("Lookup A");
        UUID b = org("Lookup B");
        String wanted = "wanted-" + UUID.randomUUID() + "@example.test";
        user(a, wanted);
        user(b, "other-" + UUID.randomUUID() + "@example.test");
        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("login_email", wanted));
            assertThat(Database.count(c, "SELECT count(*) FROM users")).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM users WHERE email = ?", wanted)).isEqualTo(1);
            assertThat(update(c, "UPDATE users SET display_name = 'x' WHERE email = ?", wanted)).as("a lookup is read-only").isZero();
        }
    }

    @Test
    void tokenLookupRevealsExactlyOneTokenAndOnlyByItsHash() throws Exception {
        UUID a = org("Token A");
        UUID u = user(a, "tok-" + UUID.randomUUID() + "@example.test");
        String hash = "a".repeat(64);
        String other = "b".repeat(64);
        Database.ownerUpdate("INSERT INTO refresh_tokens (org_id, user_id, family_id, token_hash, expires_at, family_expires_at) "
                + "VALUES (?, ?, gen_random_uuid(), ?, now() + interval '1 day', now() + interval '1 day')", a, u, hash);
        Database.ownerUpdate("INSERT INTO refresh_tokens (org_id, user_id, family_id, token_hash, expires_at, family_expires_at) "
                + "VALUES (?, ?, gen_random_uuid(), ?, now() + interval '1 day', now() + interval '1 day')", a, u, other);
        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("lookup_hash", hash));
            assertThat(Database.count(c, "SELECT count(*) FROM refresh_tokens")).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", other)).isZero();
        }
    }

    // ------------------------------------------------------------------------------------- audit log

    @Test
    void auditLogIsAppendOnlyEvenForTheOwner() throws Exception {
        UUID a = org("Audit A");
        UUID b = org("Audit B");
        try (Connection c = asOrg(a)) {
            assertThat(update(c, "INSERT INTO audit_logs (org_id, action, outcome) VALUES (?, 'APPEND_OK', 'SUCCESS')", a)).isEqualTo(1);
            assertThat(update(c, "INSERT INTO audit_logs (org_id, action, outcome) VALUES (NULL, 'ANON_EVENT', 'FAILURE')")).isEqualTo(1);
            assertThatThrownBy(() -> update(c, "INSERT INTO audit_logs (org_id, action, outcome) VALUES (?, 'FORGED', 'SUCCESS')", b))
                    .satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "UPDATE audit_logs SET action = 'EDITED'")).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = asOrg(a)) {
            assertThatThrownBy(() -> update(c, "DELETE FROM audit_logs")).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        // even the database owner (superuser here) is stopped by the trigger
        assertThatThrownBy(() -> Database.ownerUpdate("UPDATE audit_logs SET action = 'EDITED'")).satisfies(t -> {
            Throwable root = rootCause(t);
            assertSqlState(root, PRIVILEGE);
            assertThat(root.getMessage()).contains("append-only");
        });
        assertThatThrownBy(() -> Database.ownerUpdate("DELETE FROM audit_logs")).satisfies(t -> assertThat(rootCause(t).getMessage()).contains("append-only"));
        assertThatThrownBy(() -> Database.ownerUpdate("TRUNCATE audit_logs")).satisfies(t -> assertThat(rootCause(t).getMessage()).contains("append-only"));
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'APPEND_OK' AND org_id = ?", a)).isEqualTo(1);
    }

    @Test
    void auditRowsOfOtherOrganisationsAreInvisible() throws Exception {
        UUID a = org("Audit Vis A");
        UUID b = org("Audit Vis B");
        Database.ownerUpdate("INSERT INTO audit_logs (org_id, action, outcome) VALUES (?, 'VIS_A', 'SUCCESS')", a);
        Database.ownerUpdate("INSERT INTO audit_logs (org_id, action, outcome) VALUES (?, 'VIS_B', 'SUCCESS')", b);
        try (Connection c = asOrg(a)) {
            assertThat(Database.count(c, "SELECT count(*) FROM audit_logs WHERE action = 'VIS_A'")).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM audit_logs WHERE action = 'VIS_B'")).isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM audit_logs WHERE org_id IS NULL")).as("anonymous events are not readable by tenants").isZero();
        }
    }
}

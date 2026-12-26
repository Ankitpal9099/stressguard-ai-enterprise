package com.stressguard.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One real PostgreSQL for the whole test run (started once, shared by every test class). Two kinds of
 * connection: the OWNER (superuser of the throw-away container, used to seed data and to look behind the
 * application's back) and the restricted APP role, exactly what the running application uses.
 */
public final class Database {

    public static final String OWNER = "owner_test";
    public static final String OWNER_PASSWORD = "owner_test_only_pw";
    public static final String APP = "stressguard_app";
    public static final String APP_PASSWORD = "app_test_only_pw";

    public static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("stressguard")
            .withUsername(OWNER)
            .withPassword(OWNER_PASSWORD)
            .withInitScript("db/test-init.sql");

    static {
        POSTGRES.start();
    }

    private Database() {
    }

    /** Applies the real migrations exactly as the application does (a no-op when they were applied already). */
    public static synchronized void migrate() {
        org.flywaydb.core.Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), OWNER, OWNER_PASSWORD)
                .placeholders(Map.of("app_role", APP))
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    public static Connection owner() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), OWNER, OWNER_PASSWORD);
    }

    /** A plain connection as the application role, with no tenant context at all. */
    public static Connection app() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), APP, APP_PASSWORD);
    }

    /** Runs SQL as the owner and returns the first column of every row. */
    public static List<String> ownerQuery(String sql, Object... params) {
        try (Connection c = owner(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                List<String> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
                return out;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static long ownerCount(String sql, Object... params) {
        return Long.parseLong(ownerQuery(sql, params).get(0));
    }

    public static int ownerUpdate(String sql, Object... params) {
        try (Connection c = owner(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Tells the database who is asking, the way the application's connection wrapper does. */
    public static void asContext(Connection c, Map<String, String> settings) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.org', ?, false), set_config('app.platform', ?, false),"
                + " set_config('app.login_email', ?, false), set_config('app.lookup_hash', ?, false),"
                + " set_config('app.user', ?, false), set_config('app.job', ?, false)")) {
            ps.setString(1, settings.getOrDefault("org", ""));
            ps.setString(2, settings.getOrDefault("platform", ""));
            ps.setString(3, settings.getOrDefault("login_email", ""));
            ps.setString(4, settings.getOrDefault("lookup_hash", ""));
            ps.setString(5, settings.getOrDefault("user", ""));
            ps.setString(6, settings.getOrDefault("job", ""));
            ps.execute();
        }
    }

    public static long count(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static void bind(PreparedStatement ps, Object[] params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            ps.setObject(i + 1, params[i]);
        }
    }
}

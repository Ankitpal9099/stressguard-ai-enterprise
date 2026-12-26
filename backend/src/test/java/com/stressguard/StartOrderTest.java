package com.stressguard;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Database;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The application must check its settings BEFORE it touches the database. Each test starts the real application
 * against its own brand-new, empty database and then looks at what is in that database.
 *
 * <p>Before the fix, a missing or too short signing secret stopped the start only after Flyway had already created
 * every table. A "control" test starts the application with good settings, so the other tests cannot pass just
 * because nothing ever migrates in this setup.
 */
class StartOrderTest {

    private static final String GOOD_SECRET = "start-order-test-secret-0123456789-abcdef";

    private static String createDatabase(String name) throws SQLException {
        try (Connection c = Database.owner(); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + name);
        }
        return Database.POSTGRES.getJdbcUrl().replaceFirst("/stressguard(?=\\?|$)", "/" + name);
    }

    private static long tablesIn(String url) throws SQLException {
        try (Connection c = DriverManager.getConnection(url, Database.OWNER, Database.OWNER_PASSWORD)) {
            return Database.count(c, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'");
        }
    }

    /** Starts the application; returns the failure, or null when it started (it is closed again at once). */
    private static Throwable start(String url, String... extra) {
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + Database.APP,
                "--spring.datasource.password=" + Database.APP_PASSWORD,
                "--spring.flyway.url=" + url,
                "--spring.flyway.user=" + Database.OWNER,
                "--spring.flyway.password=" + Database.OWNER_PASSWORD));
        args.addAll(List.of(extra));
        try (ConfigurableApplicationContext ignored = new SpringApplication(StressGuardApplication.class).run(args.toArray(String[]::new))) {
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    private static String messages(Throwable t) {
        StringBuilder all = new StringBuilder();
        for (Throwable x = t; x != null; x = x.getCause()) {
            all.append(x.getMessage()).append(" | ");
        }
        return all.toString();
    }

    @Test
    void aMissingSecretStopsTheStartAndLeavesTheDatabaseUntouched() throws Exception {
        String url = createDatabase("start_order_missing");
        Throwable failure = start(url);
        assertThat(failure).as("the application must refuse to start").isNotNull();
        assertThat(messages(failure)).contains("STRESSGUARD_JWT_SECRET");
        assertThat(tablesIn(url)).as("tables created before the settings were checked").isZero();
    }

    @Test
    void aTooShortSecretStopsTheStartAndLeavesTheDatabaseUntouched() throws Exception {
        String url = createDatabase("start_order_short");
        Throwable failure = start(url, "--stressguard.security.jwt-secret=too-short");
        assertThat(failure).as("the application must refuse to start").isNotNull();
        assertThat(messages(failure)).contains("at least 32 characters");
        assertThat(tablesIn(url)).as("tables created before the settings were checked").isZero();
    }

    @Test
    void controlGoodSettingsMigrateAndStart() throws Exception {
        String url = createDatabase("start_order_good");
        Throwable failure = start(url, "--stressguard.security.jwt-secret=" + GOOD_SECRET);
        assertThat(failure).as("a start with good settings must work: " + (failure == null ? "" : messages(failure))).isNull();
        assertThat(tablesIn(url)).isGreaterThan(10);
    }
}

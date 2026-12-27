package com.stressguard.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.config.StressGuardProperties;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

/** The defaults must be the safe ones: a forgotten setting never switches a protection off. */
class ConfigDefaultsTest {

    private static StressGuardProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values)).bind("stressguard", StressGuardProperties.class).get();
    }

    @Test
    void safeDefaultsApplyWhenOnlyTheSecretIsGiven() {
        StressGuardProperties p = bind(Map.of("stressguard.security.jwt-secret", "0123456789-0123456789-0123456789-xx"));

        assertThat(p.invitations().exposeToken()).as("activation tokens are never shown by default").isFalse();
        assertThat(p.security().accessTtl()).isEqualTo(Duration.ofMinutes(15));
        assertThat(p.security().refreshTtl()).isEqualTo(Duration.ofDays(7));
        assertThat(p.security().sessionMaxAge()).isEqualTo(Duration.ofDays(30));
        assertThat(p.security().maxFailedLogins()).isEqualTo(5);
        assertThat(p.security().lockDuration()).isEqualTo(Duration.ofMinutes(15));
        assertThat(p.security().authRequestsPerMinute()).isEqualTo(20);
        assertThat(p.security().apiRequestsPerMinute()).isEqualTo(300);
        assertThat(p.security().sensitiveRequestsPer10Minutes()).isEqualTo(6);
        assertThat(p.security().trustedProxyHops()).as("by default no header is trusted").isZero();
        assertThat(p.security().issuer()).isEqualTo("stressguard");
        assertThat(p.cors().allowedOrigins()).as("no browser origin is allowed by default").isEmpty();
        assertThat(p.bootstrap().adminEmail()).as("no default admin account").isNullOrEmpty();
        assertThat(p.bootstrap().adminPassword()).isNullOrEmpty();
        assertThat(p.privacy().policyVersion()).isEqualTo("1");
        assertThat(p.retention().enabled()).as("the retention job is on unless somebody switches it off").isTrue();
        assertThat(p.retention().rawDays()).isEqualTo(90);
        assertThat(p.retention().dailySummaryDays()).isEqualTo(730);
        assertThat(p.retention().cron()).isEqualTo("0 30 3 * * *");
    }

    @Test
    void retentionCannotBeSetToAbsurdlyShortPeriods() throws Exception {
        // the binder itself does not validate (Spring does when the application starts), so check the constraint exists
        var rawDays = StressGuardProperties.Retention.class.getDeclaredMethod("rawDays").getAnnotation(jakarta.validation.constraints.Min.class);
        assertThat(rawDays).as("rawDays has a lower limit").isNotNull();
        assertThat(rawDays.value()).isGreaterThanOrEqualTo(7);
        var daily = StressGuardProperties.Retention.class.getDeclaredMethod("dailySummaryDays").getAnnotation(jakarta.validation.constraints.Min.class);
        assertThat(daily).as("dailySummaryDays has a lower limit").isNotNull();
        assertThat(daily.value()).isGreaterThanOrEqualTo(30);
    }

    @Test
    void theEnvironmentVariablesNamedInTheDocumentationReallyChangeTheSettings() throws Exception {
        // the REAL application.yml, with environment variables put in front of it: a misspelt name in the
        // documentation or in the file would silently leave the default in place, and this test would notice
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new MapPropertySource("environment", Map.of(
                "STRESSGUARD_JWT_SECRET", "s".repeat(40),
                "STRESSGUARD_PRIVACY_POLICY_VERSION", "7",
                "STRESSGUARD_RETENTION_ENABLED", "false",
                "STRESSGUARD_RETENTION_CRON", "0 0 1 * * *",
                "STRESSGUARD_RETENTION_RAW_DAYS", "30",
                "STRESSGUARD_RETENTION_DAILY_SUMMARY_DAYS", "400")));
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);

        StressGuardProperties p = new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources))
                .bind("stressguard", StressGuardProperties.class).get();

        assertThat(p.privacy().policyVersion()).isEqualTo("7");
        assertThat(p.retention().enabled()).isFalse();
        assertThat(p.retention().cron()).isEqualTo("0 0 1 * * *");
        assertThat(p.retention().rawDays()).isEqualTo(30);
        assertThat(p.retention().dailySummaryDays()).isEqualTo(400);

        // and without any of them the real file gives the same safe defaults as the code
        MutablePropertySources onlyFile = new MutablePropertySources();
        onlyFile.addFirst(new MapPropertySource("environment", Map.of("STRESSGUARD_JWT_SECRET", "s".repeat(40))));
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(onlyFile::addLast);
        StressGuardProperties d = new Binder(ConfigurationPropertySources.from(onlyFile), new PropertySourcesPlaceholdersResolver(onlyFile))
                .bind("stressguard", StressGuardProperties.class).get();
        assertThat(d.privacy().policyVersion()).isEqualTo("1");
        assertThat(d.retention().enabled()).isTrue();
        assertThat(d.retention().cron()).isEqualTo("0 30 3 * * *");
        assertThat(d.retention().rawDays()).isEqualTo(90);
        assertThat(d.retention().dailySummaryDays()).isEqualTo(730);
    }

    @Test
    void theSecretHasNoDefaultValue() {
        StressGuardProperties.Security security = bind(Map.of("stressguard.security.jwt-secret", "x".repeat(40))).security();
        assertThat(security.jwtSecret()).hasSize(40);
        // nothing is bound when no secret is supplied at all
        assertThat(new Binder(new MapConfigurationPropertySource(Map.of("stressguard.cors.allowed-origins", "https://a.example")))
                .bind("stressguard.security.jwt-secret", String.class).isBound()).isFalse();
    }
}

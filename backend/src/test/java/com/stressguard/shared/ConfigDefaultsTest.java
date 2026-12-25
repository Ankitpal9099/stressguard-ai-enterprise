package com.stressguard.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.config.StressGuardProperties;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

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
        assertThat(p.security().issuer()).isEqualTo("stressguard");
        assertThat(p.cors().allowedOrigins()).as("no browser origin is allowed by default").isEmpty();
        assertThat(p.bootstrap().adminEmail()).as("no default admin account").isNullOrEmpty();
        assertThat(p.bootstrap().adminPassword()).isNullOrEmpty();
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

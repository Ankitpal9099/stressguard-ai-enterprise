package com.stressguard.shared.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Every setting of the application that is ours. There is deliberately NO default for the signing secret:
 * the application refuses to start without one (no secret is ever committed to the repository).
 */
@Validated
@ConfigurationProperties(prefix = "stressguard")
public record StressGuardProperties(
        @Valid @DefaultValue Security security,
        @Valid @DefaultValue Cors cors,
        @Valid @DefaultValue Invitations invitations,
        @Valid @DefaultValue Bootstrap bootstrap) {

    public record Security(
            /** Key that signs access tokens (HS256). At least 32 characters. Comes from the environment. */
            @NotBlank @Size(min = 32, message = "must be at least 32 characters") String jwtSecret,
            @DefaultValue("stressguard") @NotBlank String issuer,
            @DefaultValue("PT15M") Duration accessTtl,
            @DefaultValue("P7D") Duration refreshTtl,
            /** A login session ends after this time at the latest, however often it is refreshed. */
            @DefaultValue("P30D") Duration sessionMaxAge,
            @DefaultValue("5") @Min(3) int maxFailedLogins,
            @DefaultValue("PT15M") Duration lockDuration,
            /** Per client address and per minute, for the sign-in endpoints. */
            @DefaultValue("20") @Min(1) int authRequestsPerMinute) {}

    public record Cors(@DefaultValue List<String> allowedOrigins) {}

    public record Invitations(
            /**
             * There is no e-mail module yet (Phase 8). When true, the activation token of a new person is
             * returned to the one who invited them. Leave it false in production.
             */
            @DefaultValue("false") boolean exposeToken,
            @DefaultValue("P7D") Duration ttl) {}

    /** Optional: creates the first Super Admin when none exists. Both values come from the environment. */
    public record Bootstrap(String adminEmail, String adminPassword, @DefaultValue("Platform Admin") String adminName) {}
}

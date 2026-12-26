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
        @Valid @DefaultValue Bootstrap bootstrap,
        @Valid @DefaultValue Privacy privacy,
        @Valid @DefaultValue Retention retention) {

    /** What the person agrees to when they give consent. */
    public record Privacy(
            /**
             * Version of the privacy notice a consent refers to. A consent request that names another version is
             * refused, so nobody agrees to a text that is no longer the current one. Change it together with the
             * notice text (the text itself belongs to the web app, Phase 2).
             */
            @DefaultValue("1") @NotBlank @Size(max = 32) String policyVersion) {}

    /**
     * How long personal wellness data is kept. The defaults are a starting point, not legal advice: set them to
     * the policy of the operator.
     */
    public record Retention(
            @DefaultValue("true") boolean enabled,
            /** Spring cron expression (seconds first), in the server's time zone. Default: every day at 03:30. */
            @DefaultValue("0 30 3 * * *") @NotBlank String cron,
            /** Raw one-minute summaries older than this are turned into daily summaries and deleted. */
            @DefaultValue("90") @Min(7) int rawDays,
            /** Daily summaries older than this are deleted. */
            @DefaultValue("730") @Min(30) int dailySummaryDays) {}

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

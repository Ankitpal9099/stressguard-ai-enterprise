package com.stressguard.shared.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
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
        @Valid @DefaultValue Retention retention,
        @Valid @DefaultValue AiEngine aiEngine) {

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

    /**
     * The separate AI engine that analyses a person's own summaries. It is off until BOTH the address and the key are
     * given (the analysis then answers 503 ANALYSIS_NOT_CONFIGURED). The key comes from the environment and is never
     * printed: toString() hides it.
     */
    public record AiEngine(
            /** Base address, for example https://stressguard-ai-engine.vercel.app. Plain http is accepted for localhost only. */
            String url,
            /** Sent in the header X-Api-Key. At least 32 characters. */
            String apiKey,
            @DefaultValue("PT3S") Duration connectTimeout,
            /** The whole call, including the engine's own start-up after a long pause. */
            @DefaultValue("PT30S") Duration readTimeout,
            /** At most this many summaries (the newest) are sent per analysis. The engine accepts up to 20000. */
            @DefaultValue("12000") @Min(100) @Max(20000) int maxRecords,
            /** Per person and per minute. Each analysis is a call to another service. */
            @DefaultValue("6") @Min(1) int requestsPerMinute) {

        public boolean configured() {
            return url != null && !url.isBlank() && apiKey != null && !apiKey.isBlank();
        }

        @Override
        public String toString() {
            return "AiEngine[url=" + url + ", apiKey=" + (apiKey == null || apiKey.isBlank() ? "(none)" : "(hidden)") + "]";
        }
    }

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
            @DefaultValue("20") @Min(1) int authRequestsPerMinute,
            /**
             * Per signed-in person and per minute, for every other endpoint. The key is the person, not the address,
             * so it also works behind a proxy where every client has the same address.
             */
            @DefaultValue("300") @Min(10) int apiRequestsPerMinute,
            /** Per signed-in person and per 10 minutes, for downloading all own data and for erasing the account. */
            @DefaultValue("6") @Min(1) int sensitiveRequestsPer10Minutes,
            /**
             * How many proxies sit in front of the application and each add the address they received the
             * connection from to X-Forwarded-For. 0 (the default) means: trust no header, the address is the one
             * the server sees. A wrong value lets a caller choose their own address, so set it only after checking
             * with the host how many proxies there are.
             */
            @DefaultValue("0") @Min(0) @Max(5) int trustedProxyHops) {}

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

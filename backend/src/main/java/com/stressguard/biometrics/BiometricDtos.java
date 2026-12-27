package com.stressguard.biometrics;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class BiometricDtos {

    public static final int MAX_BATCH = 1000;

    private BiometricDtos() {
    }

    /**
     * One summary of one window. recordedAt is the START of the window (use whole minutes in UTC), windowSeconds its
     * length (default 60). The person and the organisation are NEVER taken from the request: they come from the
     * sign-in; a userId or orgId in the request is ignored.
     */
    public record BiometricSample(
            @NotNull Instant recordedAt,
            @NotNull BiometricSource source,
            UUID deviceId,
            @Min(1) @Max(3600) Integer windowSeconds,
            @Min(20) @Max(250) Integer heartRateBpm,
            @DecimalMin("0") @DecimalMax("500") @Digits(integer = 3, fraction = 1) BigDecimal hrvRmssdMs,
            @DecimalMin("2") @DecimalMax("80") @Digits(integer = 2, fraction = 1) BigDecimal respirationRateBpm,
            @DecimalMin("20") @DecimalMax("45") @Digits(integer = 2, fraction = 1) BigDecimal skinTemperatureC,
            @DecimalMin("0") @DecimalMax("200") @Digits(integer = 3, fraction = 2) BigDecimal edaMicrosiemens,
            @Min(0) @Max(20000) Integer steps,
            @DecimalMin("0") @DecimalMax("1") @Digits(integer = 1, fraction = 2) BigDecimal qualityScore) {

        boolean hasValue() {
            return heartRateBpm != null || hrvRmssdMs != null || respirationRateBpm != null
                    || skinTemperatureC != null || edaMicrosiemens != null || steps != null;
        }
    }

    /** All or nothing: one invalid record rejects the whole request and nothing is stored. */
    public record BiometricBatchRequest(
            @NotNull @Size(min = 1, max = MAX_BATCH) List<@NotNull @Valid BiometricSample> records) {
    }

    /** accepted + duplicates = received. A duplicate (same device and window already stored) is skipped, never overwritten. */
    public record BatchResult(int received, int accepted, int duplicates) {
    }

    public record BiometricResponse(
            UUID id,
            Instant recordedAt,
            int windowSeconds,
            BiometricSource source,
            UUID deviceId,
            Integer heartRateBpm,
            BigDecimal hrvRmssdMs,
            BigDecimal respirationRateBpm,
            BigDecimal skinTemperatureC,
            BigDecimal edaMicrosiemens,
            Integer steps,
            BigDecimal qualityScore,
            Instant receivedAt) {
    }

    /**
     * A person's own summaries as the analysis needs them: oldest first. truncated is true when there were more than
     * were asked for, in which case the OLDEST ones were left out (the analysis then sees a shorter history).
     */
    public record OwnRecords(List<BiometricResponse> records, boolean truncated) {
    }

    /** What remains of a day after the raw summaries expired. One row per day (UTC) and source. */
    public record DailySummaryResponse(
            LocalDate day,
            BiometricSource source,
            int sampleCount,
            BigDecimal heartRateAvg,
            Integer heartRateMin,
            Integer heartRateMax,
            BigDecimal hrvRmssdAvgMs,
            BigDecimal respirationRateAvg,
            BigDecimal skinTemperatureAvgC,
            BigDecimal edaAvgMicrosiemens,
            Long stepsTotal,
            BigDecimal qualityAvg) {
    }
}

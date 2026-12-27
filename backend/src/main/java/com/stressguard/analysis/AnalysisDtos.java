package com.stressguard.analysis;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class AnalysisDtos {

    private AnalysisDtos() {
    }

    /** Which family of data is analysed. The two are never mixed: a demo number must not move a real person's baseline. */
    public enum DataBasis {
        /** Readings of real devices and values the person typed in (labelled as such in the answer). The default. */
        MEASURED,
        /** Readings of a SIMULATOR device. They only prove that the software works. */
        SIMULATED
    }

    /**
     * Both fields are optional. basis: MEASURED (default) or SIMULATED. asOf: the moment to analyse (default: now); records
     * after it are left out. The person and the organisation are NEVER taken from the request.
     */
    public record AnalysisRequest(DataBasis basis, Instant asOf) {
    }

    /** What was sent to the analysis service: no names and no ids, only the signals of the person's own summaries. */
    public record InputSummary(int recordsSent, boolean historyTruncated, int historyDays, int maxRecords) {
    }

    public record ModelRef(String name, String version, boolean clinicallyValidated) {
    }

    /**
     * The answer of one analysis. status OK: prediction holds the result and predictionId the stored copy.
     * status INSUFFICIENT_DATA: nothing is estimated and nothing is stored; reasons say why. The sub-objects are the
     * analysis service's own, checked answer (see the AI engine's API documentation). It is a wellness indicator
     * relative to the person's own baseline, not a medical measurement.
     */
    public record AnalysisResponse(
            String status,
            UUID predictionId,
            DataBasis basis,
            Instant asOf,
            InputSummary input,
            ModelRef model,
            @Schema(type = "object") JsonNode prediction,
            @Schema(type = "array") JsonNode reasons,
            @Schema(type = "array") JsonNode baselines,
            @Schema(type = "array") JsonNode anomalies,
            @Schema(type = "object") JsonNode trend,
            @Schema(type = "array") JsonNode recommendations,
            @Schema(type = "object") JsonNode dataQuality,
            String disclaimer) {
    }

    /** A stored result. The explanation says, per signal, how far it is from the person's own usual value and what it added. */
    public record PredictionResponse(
            UUID id,
            Instant windowStart,
            Instant windowEnd,
            BigDecimal stressIndex,
            String level,
            BigDecimal confidence,
            String dataBasis,
            int inputRecordCount,
            ModelRef model,
            @Schema(type = "object") JsonNode explanation,
            Instant createdAt) {
    }

    public record DeleteResult(int deleted) {
    }
}

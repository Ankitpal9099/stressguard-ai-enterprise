package com.stressguard.analysis;

import com.stressguard.shared.error.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * The AI engine's answer after the checks the backend makes before it relays or stores anything. The engine is our own
 * service, but its answer crosses a network and ends up in a person's record, so nothing is taken on trust: a malformed
 * answer, a result outside its range, a model that is not registered here, or a clinical claim that the registry does not
 * back are all refused (502), and nothing is stored.
 */
record EngineAnswer(JsonNode root, boolean ok, String modelName, String modelVersion, boolean clinicallyValidated,
                    Prediction prediction) {

    record Prediction(BigDecimal stressIndex, String level, BigDecimal confidence, String dataBasis, int inputRecordCount,
                      Instant windowStart, Instant windowEnd, JsonNode explanation) {
    }

    private static final Set<String> LEVELS = Set.of("LOW", "MODERATE", "HIGH");
    private static final Set<String> BASES = Set.of("MEASURED", "USER_ENTERED", "SIMULATED", "MIXED");

    /** @param simulatedRequested what the backend asked for: the answer must be of the same family */
    static EngineAnswer parse(JsonNode root, boolean simulatedRequested) {
        if (root == null || !root.isObject()) {
            throw bad("the answer is not a JSON object");
        }
        String status = text(root, "status");
        if (!"OK".equals(status) && !"INSUFFICIENT_DATA".equals(status)) {
            throw bad("unknown status");
        }
        JsonNode model = root.path("model");
        if (!model.isObject() || text(model, "name") == null || text(model, "version") == null || !model.path("clinicallyValidated").isBoolean()) {
            throw bad("the model description is missing or incomplete");
        }
        String name = text(model, "name");
        String version = text(model, "version");
        boolean validated = model.path("clinicallyValidated").asBoolean();
        for (String key : new String[]{"reasons", "baselines", "anomalies", "recommendations"}) {
            if (!root.path(key).isArray()) {
                throw bad("'" + key + "' is missing");
            }
        }
        if (!root.path("trend").isObject() || !root.path("dataQuality").isObject()) {
            throw bad("'trend' or 'dataQuality' is missing");
        }

        if ("INSUFFICIENT_DATA".equals(status)) {
            if (!root.path("prediction").isNull() && !root.path("prediction").isMissingNode()) {
                throw bad("an answer without enough data carries a prediction");
            }
            return new EngineAnswer(root, false, name, version, validated, null);
        }

        JsonNode p = root.path("prediction");
        if (!p.isObject()) {
            throw bad("status OK without a prediction");
        }
        BigDecimal index = number(p, "stressIndex");
        BigDecimal confidence = number(p, "confidence");
        if (index.signum() < 0 || index.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw bad("stressIndex is outside 0 to 100");
        }
        if (confidence.signum() < 0 || confidence.compareTo(BigDecimal.ONE) > 0) {
            throw bad("confidence is outside 0 to 1");
        }
        String level = text(p, "level");
        if (level == null || !LEVELS.contains(level)) {
            throw bad("unknown level");
        }
        String basis = text(p, "dataBasis");
        if (basis == null || !BASES.contains(basis)) {
            throw bad("unknown dataBasis");
        }
        if (simulatedRequested != "SIMULATED".equals(basis)) {
            throw bad("the data basis of the answer does not match the family that was sent");
        }
        JsonNode count = p.path("inputRecordCount");
        if (!count.isIntegralNumber() || count.intValue() < 1) {
            throw bad("inputRecordCount is missing or below 1");
        }
        Instant start = instant(p, "windowStart");
        Instant end = instant(p, "windowEnd");
        if (!end.isAfter(start)) {
            throw bad("the window ends before it starts");
        }
        if (!p.path("explanation").isObject()) {
            throw bad("the explanation is missing");
        }
        return new EngineAnswer(root, true, name, version, validated, new Prediction(
                index.setScale(2, RoundingMode.HALF_UP), level, confidence.setScale(2, RoundingMode.HALF_UP), basis,
                count.intValue(), start, end, p.path("explanation")));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isString() && !v.asString().isBlank() ? v.asString() : null;
    }

    private static BigDecimal number(JsonNode node, String field) {
        JsonNode v = node.path(field);
        if (!v.isNumber()) {
            throw bad("'" + field + "' is missing or not a number");
        }
        return v.decimalValue();
    }

    private static Instant instant(JsonNode node, String field) {
        String v = text(node, field);
        try {
            if (v == null) {
                throw bad("'" + field + "' is missing");
            }
            return OffsetDateTime.parse(v).toInstant();
        } catch (DateTimeParseException e) {
            throw bad("'" + field + "' is not a time");
        }
    }

    /** The reason is for the log and the developer, never a value: it only names the field or the rule. */
    static ApiException bad(String reason) {
        return new ApiException(HttpStatus.BAD_GATEWAY, "ANALYSIS_BAD_RESPONSE",
                "The analysis service gave an answer that cannot be used (" + reason + "). Nothing was stored.");
    }
}

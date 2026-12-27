package com.stressguard.analysis;

import com.stressguard.biometrics.BiometricDtos.BiometricResponse;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.web.RequestIdFilter;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The one door from this application to the AI engine (POST /v1/analyze of the ai-engine service).
 *
 * <p>What it guarantees, each with a test:
 * <ul>
 *   <li>only the signals leave: no person id, no organisation id, no device id, no record id, no name;</li>
 *   <li>plain http is refused unless the engine is on this machine, so summaries never cross a network unencrypted;</li>
 *   <li>the key is sent in a header, never in the address, and never logged or printed;</li>
 *   <li>redirects are not followed (the key would travel with them) and the answer is size-limited;</li>
 *   <li>every failure becomes a clear error, never a made-up result. Nothing is retried: an analysis is not
 *       time-critical, and a retry would double the load on a service that is already struggling;</li>
 *   <li>no request or answer body is logged: they hold health data.</li>
 * </ul>
 */
@Component
class AiEngineClient {

    private static final Logger log = LoggerFactory.getLogger(AiEngineClient.class);
    private static final int MAX_ANSWER_BYTES = 2 * 1024 * 1024;
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    /** The engine keeps a caller's request id only when it looks like this; otherwise it makes its own. */
    private static final Pattern ENGINE_REQUEST_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    private final JsonMapper json;
    private final StressGuardProperties.AiEngine settings;
    private final URI analyzeUri;
    private final HttpClient http;

    AiEngineClient(StressGuardProperties properties, JsonMapper json) {
        this.json = json;
        this.settings = properties.aiEngine();
        boolean urlGiven = settings.url() != null && !settings.url().isBlank();
        boolean keyGiven = settings.apiKey() != null && !settings.apiKey().isBlank();
        if (urlGiven != keyGiven) {
            throw new IllegalStateException("STRESSGUARD_AI_ENGINE_URL and STRESSGUARD_AI_ENGINE_API_KEY must be given together or not at all");
        }
        if (!urlGiven) {
            this.analyzeUri = null;
            this.http = null;
            return;
        }
        if (settings.apiKey().length() < 32) {
            throw new IllegalStateException("STRESSGUARD_AI_ENGINE_API_KEY must be at least 32 characters");
        }
        this.analyzeUri = analyzeUri(settings.url());
        this.http = HttpClient.newBuilder()
                .connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    boolean configured() {
        return analyzeUri != null;
    }

    /** Builds the address of the analysis call from the configured base address, refusing anything unsafe. */
    static URI analyzeUri(String base) {
        URI uri;
        try {
            uri = URI.create(base.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("STRESSGUARD_AI_ENGINE_URL is not a valid address");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty() || !(scheme.equals("https") || scheme.equals("http"))) {
            throw new IllegalStateException("STRESSGUARD_AI_ENGINE_URL must be an https address");
        }
        if (scheme.equals("http") && !LOCAL_HOSTS.contains(host)) {
            throw new IllegalStateException("STRESSGUARD_AI_ENGINE_URL must use https (plain http is accepted for localhost only)");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalStateException("STRESSGUARD_AI_ENGINE_URL must not contain a user, a query or a fragment");
        }
        String path = uri.getPath() == null ? "" : uri.getPath();
        return URI.create(uri.toString().substring(0, uri.toString().length() - path.length())
                + (path.endsWith("/") ? path : path + "/") + "v1/analyze");
    }

    /**
     * Sends the records and returns the engine's answer as JSON.
     *
     * @throws ApiException 503 ANALYSIS_UNAVAILABLE when the engine cannot be reached or answers too slowly or with a 5xx error;
     *                      502 ANALYSIS_BAD_RESPONSE when it refuses the request or its answer cannot be read
     */
    JsonNode analyze(List<BiometricResponse> records, Instant asOf) {
        String body = json.writeValueAsString(requestBody(records, asOf));
        HttpRequest.Builder request = HttpRequest.newBuilder(analyzeUri)
                .timeout(settings.readTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("X-Api-Key", settings.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        String requestId = RequestIdFilter.current();
        if (ENGINE_REQUEST_ID.matcher(requestId).matches()) {
            request.header(RequestIdFilter.HEADER, requestId);
        }

        HttpResponse<InputStream> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable("interrupted");
        } catch (IOException e) {
            // the exception text can contain the address: only its kind is logged
            log.warn("AI engine not reachable: {}", e.getClass().getSimpleName());
            throw unavailable("not reachable or too slow");
        }

        int status = response.statusCode();
        byte[] answer = readLimited(response);
        if (status == 200) {
            try {
                return json.readTree(answer);
            } catch (JacksonException e) {
                log.warn("AI engine answer is not valid JSON");
                throw EngineAnswer.bad("not valid JSON");
            }
        }
        String code = errorCode(answer);
        log.warn("AI engine refused the call: http={} code={}", status, code);
        if (status >= 500 && status != 501) {
            throw unavailable("the service reported an error");
        }
        throw EngineAnswer.bad("the service refused the request");
    }

    /** The JSON sent to the engine. Only signals and times: nothing that names or identifies a person or a device. */
    ObjectNode requestBody(List<BiometricResponse> records, Instant asOf) {
        ObjectNode root = json.createObjectNode();
        ArrayNode array = root.putArray("records");
        for (BiometricResponse r : records) {
            ObjectNode n = array.addObject();
            n.put("recordedAt", r.recordedAt().toString());
            n.put("source", r.source().name());
            n.put("windowSeconds", r.windowSeconds());
            putIfPresent(n, "heartRateBpm", r.heartRateBpm());
            if (r.hrvRmssdMs() != null) {
                n.put("hrvRmssdMs", r.hrvRmssdMs());
            }
            if (r.respirationRateBpm() != null) {
                n.put("respirationRateBpm", r.respirationRateBpm());
            }
            if (r.skinTemperatureC() != null) {
                n.put("skinTemperatureC", r.skinTemperatureC());
            }
            if (r.edaMicrosiemens() != null) {
                n.put("edaMicrosiemens", r.edaMicrosiemens());
            }
            putIfPresent(n, "steps", r.steps());
            if (r.qualityScore() != null) {
                n.put("qualityScore", r.qualityScore());
            }
        }
        root.put("asOf", asOf.toString());
        return root;
    }

    private static void putIfPresent(ObjectNode node, String field, Integer value) {
        if (value != null) {
            node.put(field, value.intValue());
        }
    }

    private static byte[] readLimited(HttpResponse<InputStream> response) {
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_ANSWER_BYTES + 1);
            if (bytes.length > MAX_ANSWER_BYTES) {
                throw EngineAnswer.bad("the answer is too large");
            }
            return bytes;
        } catch (IOException e) {
            throw unavailable("the answer was cut off");
        }
    }

    /** The engine's own error code (a fixed word such as UNAUTHORIZED), for the log. Never anything else from the body. */
    private String errorCode(byte[] body) {
        try {
            String code = json.readTree(body).path("code").asString("");
            return code.matches("[A-Z_]{1,40}") ? code : "-";
        } catch (RuntimeException e) {
            return "-";
        }
    }

    private static ApiException unavailable(String why) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ANALYSIS_UNAVAILABLE",
                "The analysis service is not available right now (" + why + "). Nothing was stored. Try again later.");
    }
}

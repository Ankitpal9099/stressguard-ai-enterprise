package com.stressguard.analysis;

import com.stressguard.analysis.AnalysisDtos.AnalysisRequest;
import com.stressguard.analysis.AnalysisDtos.AnalysisResponse;
import com.stressguard.analysis.AnalysisDtos.DataBasis;
import com.stressguard.analysis.AnalysisDtos.InputSummary;
import com.stressguard.analysis.AnalysisDtos.ModelRef;
import com.stressguard.audit.AuditService;
import com.stressguard.biometrics.BiometricDtos.OwnRecords;
import com.stressguard.biometrics.BiometricService;
import com.stressguard.consent.ConsentPurpose;
import com.stressguard.consent.ConsentService;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.error.InvalidRequestException;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.web.FixedWindowRateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * Runs the analysis of the signed-in person's own summaries and keeps the result.
 *
 * <p>Order, and why it matters: permission (controller) -> per-person rate limit -> the engine is configured ->
 * both consents -> read the person's own summaries -> call the engine -> check its answer -> store.
 * The call to the engine is made with <b>no database transaction open</b>, so a slow engine never holds a database
 * connection. Reading and storing are two short transactions. If anything fails after the engine was called, nothing is
 * stored and the person gets an error, never a made-up result.
 *
 * <p>The audit log gets counts and codes only: no index, no level, no confidence. The audit log can be read by an
 * organisation's administrator, and nobody but the person may see their results.
 */
@Service
public class AnalysisService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);

    /** The engine builds the personal baseline from at most this much history before the moment analysed. */
    static final int HISTORY_DAYS = 28;
    static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(5);

    private final BiometricService biometrics;
    private final ConsentService consent;
    private final AiEngineClient engine;
    private final PredictionStore store;
    private final AuditService audit;
    private final StressGuardProperties.AiEngine settings;
    private final int rawDays;
    private final Clock clock;
    private final JsonMapper json;
    private final FixedWindowRateLimiter limiter;
    private final TransactionTemplate reading;
    private final TransactionTemplate writing;

    public AnalysisService(BiometricService biometrics, ConsentService consent, AiEngineClient engine, PredictionStore store,
                           AuditService audit, StressGuardProperties properties, Clock clock, JsonMapper json,
                           PlatformTransactionManager transactions) {
        this.biometrics = biometrics;
        this.consent = consent;
        this.engine = engine;
        this.store = store;
        this.audit = audit;
        this.settings = properties.aiEngine();
        this.rawDays = properties.retention().rawDays();
        this.clock = clock;
        this.json = json;
        this.limiter = new FixedWindowRateLimiter(settings.requestsPerMinute(), 60_000, System::currentTimeMillis);
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
        this.writing = new TransactionTemplate(transactions);
    }

    public AnalysisResponse run(AnalysisRequest request) {
        AuthenticatedUser me = CurrentUser.require();
        FixedWindowRateLimiter.Decision decision = limiter.hit(me.userId().toString());
        if (!decision.allowed()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ANALYSIS_RATE_LIMITED",
                    "Too many analyses. Try again in " + decision.retryAfterSeconds() + " seconds.");
        }
        if (!engine.configured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ANALYSIS_NOT_CONFIGURED",
                    "The analysis service is not set up on this server.");
        }
        DataBasis basis = request == null || request.basis() == null ? DataBasis.MEASURED : request.basis();
        Instant now = clock.instant();
        Instant asOf = request == null || request.asOf() == null ? now : request.asOf();
        checkAsOf(asOf, now);

        // 1. consent and the person's own summaries (short, read-only)
        OwnRecords input = reading.execute(status -> {
            consent.requireGranted(ConsentPurpose.BIOMETRIC_PROCESSING);
            consent.requireGranted(ConsentPurpose.STRESS_ANALYSIS);
            return biometrics.ownRecordsForAnalysis(asOf.minus(Duration.ofDays(HISTORY_DAYS)), asOf,
                    basis == DataBasis.SIMULATED, settings.maxRecords());
        });
        InputSummary summary = new InputSummary(input.records().size(), input.truncated(), HISTORY_DAYS, settings.maxRecords());

        if (input.records().isEmpty()) {
            audit.event("STRESS_ANALYSIS_RUN").detail("basis", basis.name()).detail("status", "INSUFFICIENT_DATA")
                    .detail("recordsSent", 0).save();
            return new AnalysisResponse("INSUFFICIENT_DATA", null, basis, asOf, summary, null, null,
                    reason("NO_RECORDS", "There are no " + basis + " summaries of yours in the " + HISTORY_DAYS
                            + " days before this moment, so nothing can be estimated."),
                    null, null, null, null, null, null);
        }

        // 2. the call to the engine, with no transaction open
        EngineAnswer answer;
        try {
            answer = EngineAnswer.parse(engine.analyze(input.records(), asOf), basis == DataBasis.SIMULATED);
        } catch (ApiException e) {
            audit.event("STRESS_ANALYSIS_FAILED").failure().detail("basis", basis.name()).detail("code", e.code())
                    .detail("recordsSent", summary.recordsSent()).saveIndependent();
            throw e;
        }

        // 3. check the model, store, audit (short)
        try {
            return writing.execute(status -> finish(me, basis, asOf, summary, answer, now));
        } catch (ApiException e) {
            audit.event("STRESS_ANALYSIS_FAILED").failure().detail("basis", basis.name()).detail("code", e.code())
                    .detail("recordsSent", summary.recordsSent()).saveIndependent();
            throw e;
        }
    }

    private AnalysisResponse finish(AuthenticatedUser me, DataBasis basis, Instant asOf, InputSummary summary, EngineAnswer answer,
                                    Instant now) {
        PredictionStore.RegisteredModel registered = store.model(answer.modelName(), answer.modelVersion()).orElse(null);
        if (registered == null || !"ACTIVE".equals(registered.status())) {
            log.warn("The AI engine runs a model that is not registered as active here: {} {}", answer.modelName(), answer.modelVersion());
            throw EngineAnswer.bad("its model is not registered here");
        }
        if (answer.clinicallyValidated() != registered.clinicallyValidated()) {
            throw EngineAnswer.bad("its clinical-validation claim differs from the model registry");
        }
        ModelRef model = new ModelRef(answer.modelName(), answer.modelVersion(), registered.clinicallyValidated());
        JsonNode root = answer.root();

        UUID predictionId = null;
        if (answer.ok()) {
            predictionId = store.insert(me.orgId(), me.userId(), registered.id(), answer.prediction(), now);
        }
        audit.event("STRESS_ANALYSIS_RUN").entity("STRESS_PREDICTION", predictionId)
                .detail("basis", basis.name()).detail("status", answer.ok() ? "OK" : "INSUFFICIENT_DATA")
                .detail("recordsSent", summary.recordsSent()).detail("historyTruncated", summary.historyTruncated())
                .detail("model", answer.modelName() + " " + answer.modelVersion()).save();

        return new AnalysisResponse(answer.ok() ? "OK" : "INSUFFICIENT_DATA", predictionId, basis, asOf, summary, model,
                answer.ok() ? root.path("prediction") : null, root.path("reasons"), root.path("baselines"),
                root.path("anomalies"), root.path("trend"), root.path("recommendations"), root.path("dataQuality"),
                root.path("disclaimer").isString() ? root.path("disclaimer").asString() : null);
    }

    private void checkAsOf(Instant asOf, Instant now) {
        if (asOf.isAfter(now.plus(FUTURE_TOLERANCE))) {
            throw invalid("asOf", "is in the future");
        }
        if (asOf.isBefore(now.minus(Duration.ofDays(rawDays)))) {
            throw invalid("asOf", "is older than the retention period (" + rawDays + " days): the raw summaries no longer exist");
        }
    }

    private ArrayNode reason(String code, String message) {
        ArrayNode array = json.createArrayNode();
        array.addObject().put("code", code).put("message", message);
        return array;
    }

    private static InvalidRequestException invalid(String field, String message) {
        return new InvalidRequestException(List.of(Map.of("field", field, "message", message)));
    }
}

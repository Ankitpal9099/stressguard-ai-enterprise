package com.stressguard.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.Role;
import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.FakeEngine;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The connection between the backend and the AI engine, end to end: the real application, the real database and a stand-in
 * for the engine that answers with RECORDINGS of the real engine (see FakeEngine). What is checked: what leaves, what comes
 * back, what is stored, what is refused, and that every failure is an honest error and never an invented result.
 */
class AnalysisApiTest extends AnalysisTestBase {

    // ------------------------------------------------------------------------------------ the good path

    @Test
    void aGoodAnalysisIsStoredAndTheAnswerIsTheEnginesCheckedAnswer() {
        Account p = personWithMeasured(5);
        JsonNode expected = json.readTree(FakeEngine.fixture("analyze-ok-measured.json"));

        Api.Res r = analyse(p, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        JsonNode a = r.json();
        assertThat(a.path("status").asString()).isEqualTo("OK");
        assertThat(a.path("predictionId").asString()).isNotBlank();
        assertThat(a.path("basis").asString()).isEqualTo("MEASURED");
        assertThat(a.path("model").path("name").asString()).isEqualTo(MODEL);
        assertThat(a.path("model").path("version").asString()).isEqualTo("1.0.0");
        assertThat(a.path("model").path("clinicallyValidated").asBoolean()).as("no clinical claim").isFalse();
        assertThat(a.path("prediction").path("stressIndex").decimalValue()).isEqualByComparingTo(expected.path("prediction").path("stressIndex").decimalValue());
        assertThat(a.path("prediction").path("level").asString()).isEqualTo(expected.path("prediction").path("level").asString());
        assertThat(a.path("prediction").path("dataBasis").asString()).isEqualTo("MEASURED");
        assertThat(a.path("prediction").path("explanation").path("metrics").size()).as("the explanation comes with the number").isGreaterThan(0);
        assertThat(a.path("disclaimer").asString()).containsIgnoringCase("not a medical device");
        assertThat(a.path("input").path("recordsSent").asInt()).isEqualTo(5);
        assertThat(a.path("input").path("historyTruncated").asBoolean()).isFalse();
        for (String key : new String[] {"reasons", "baselines", "anomalies", "recommendations"}) {
            assertThat(a.path(key).isArray()).as(key).isTrue();
        }

        // stored once, for this person, under the registered model card
        assertThat(storedResults(p)).isEqualTo(1);
        assertThat(Database.ownerQuery("SELECT data_basis || '/' || level || '/' || stress_index || '/' || confidence FROM stress_predictions WHERE user_id = ?", p.userId()))
                .containsExactly("MEASURED/" + expected.path("prediction").path("level").asString() + "/"
                        + expected.path("prediction").path("stressIndex").decimalValue().setScale(2, java.math.RoundingMode.HALF_UP) + "/"
                        + expected.path("prediction").path("confidence").decimalValue().setScale(2, java.math.RoundingMode.HALF_UP));
        assertThat(Database.ownerCount("""
                SELECT count(*) FROM stress_predictions s JOIN model_versions m ON m.id = s.model_version_id
                WHERE s.user_id = ? AND s.org_id = ? AND m.name = ? AND m.version = '1.0.0' AND m.status = 'ACTIVE'""", p.userId(), p.orgId(), MODEL)).isEqualTo(1);
        assertThat(Database.ownerQuery("SELECT id::text FROM stress_predictions WHERE user_id = ?", p.userId())).containsExactly(a.path("predictionId").asString());

        // and the person can read it back, with its model card and data basis
        Api.Res list = api.get(BASE + "/predictions", p.access());
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.json().path("totalItems").asInt()).isEqualTo(1);
        JsonNode item = list.json().path("items").get(0);
        assertThat(item.path("id").asString()).isEqualTo(a.path("predictionId").asString());
        assertThat(item.path("dataBasis").asString()).isEqualTo("MEASURED");
        assertThat(item.path("model").path("name").asString()).isEqualTo(MODEL);
        assertThat(item.path("model").path("clinicallyValidated").asBoolean()).isFalse();
        assertThat(item.path("explanation")).as("the stored explanation is the engine's").isEqualTo(expected.path("prediction").path("explanation"));
    }

    @Test
    void onlyTheSignalsAreSentToTheEngineAndTheKeyTravelsInAHeader() {
        Account p = personWithMeasured(5);
        UUID band = UUID.fromString(api.get(BASE + "/devices", p.access()).json().path("items").get(0).path("id").asString());

        Api.Res r = analyse(p, null);
        assertThat(r.status()).isEqualTo(201);

        FakeEngine.Call call = FakeEngine.lastCall();
        assertThat(FakeEngine.calls()).hasSize(1);
        assertThat(call.method()).isEqualTo("POST");
        assertThat(call.path()).isEqualTo("/v1/analyze");
        assertThat(call.headers().get("x-api-key")).isEqualTo(FakeEngine.KEY);
        assertThat(call.headers().get("content-type")).contains("application/json");
        assertThat(call.headers().get("x-request-id")).as("one id follows the request through both services").isEqualTo(r.header("X-Request-Id"));

        JsonNode body = json.readTree(call.body());
        Set<String> top = new TreeSet<>();
        body.propertyNames().forEach(top::add);
        assertThat(top).containsExactlyInAnyOrder("records", "asOf");
        Set<String> allowed = Set.of("recordedAt", "source", "windowSeconds", "heartRateBpm", "hrvRmssdMs", "respirationRateBpm",
                "skinTemperatureC", "edaMicrosiemens", "steps", "qualityScore");
        assertThat(body.path("records").size()).isEqualTo(5);
        for (JsonNode record : body.path("records")) {
            record.propertyNames().forEach(name -> assertThat(allowed).as("field " + name + " must not leave").contains(name));
        }
        // nothing that names a person, a company, a device or a stored row
        assertThat(call.body()).doesNotContain(p.userId().toString()).doesNotContain(p.orgId().toString()).doesNotContain(band.toString())
                .doesNotContain(p.email()).doesNotContain("deviceId").doesNotContain("receivedAt").doesNotContain("userId").doesNotContain("orgId");
        // oldest first, as the engine reads them
        List<Instant> times = new ArrayList<>();
        body.path("records").forEach(rec -> times.add(at(rec.path("recordedAt").asString())));
        assertThat(times).isSorted();
        // the key is never in the answer to the person either
        assertThat(r.raw()).doesNotContain(FakeEngine.KEY);
    }

    // ------------------------------------------------------------------------------------ consent

    @Test
    void bothConsentsAreNeededAndTheEngineIsNotCalledWithoutThem() {
        Account p = registerIndividual("No Consent");
        Api.Res none = analyse(p, null);
        assertThat(none.status()).isEqualTo(403);
        assertThat(none.code()).isEqualTo("CONSENT_REQUIRED");

        giveConsent(p); // storing is allowed, analysing is not
        Api.Res onlyStoring = analyse(p, null);
        assertThat(onlyStoring.status()).isEqualTo(403);
        assertThat(onlyStoring.code()).isEqualTo("CONSENT_REQUIRED");
        assertThat(onlyStoring.text("detail")).contains("STRESS_ANALYSIS");

        giveAnalysisConsent(p);
        withdrawConsent(p); // analysing is allowed, but the base consent is gone
        Api.Res baseGone = analyse(p, null);
        assertThat(baseGone.status()).isEqualTo(403);
        assertThat(baseGone.text("detail")).contains("BIOMETRIC_PROCESSING");

        assertThat(FakeEngine.calls()).as("nothing was sent anywhere").isEmpty();
        assertThat(storedResults(p)).isZero();
    }

    @Test
    void withdrawingTheConsentStopsNewAnalysesAndDeletingRemovesTheResults() {
        Account p = personWithMeasured(5);
        assertThat(analyse(p, null).status()).isEqualTo(201);
        long summaries = api.get(BASE + "/biometrics", p.access()).json().path("totalItems").asLong();

        withdrawAnalysisConsent(p);
        assertThat(analyse(p, null).status()).as("no new analysis").isEqualTo(403);
        assertThat(api.get(BASE + "/predictions", p.access()).json().path("totalItems").asInt()).as("what was stored stays until the person deletes it").isEqualTo(1);

        Api.Res deleted = api.delete(BASE + "/predictions", p.access());
        assertThat(deleted.status()).isEqualTo(200);
        assertThat(deleted.json().path("deleted").asInt()).isEqualTo(1);
        assertThat(api.get(BASE + "/predictions", p.access()).json().path("totalItems").asInt()).isZero();
        assertThat(storedResults(p)).isZero();
        assertThat(api.get(BASE + "/biometrics", p.access()).json().path("totalItems").asLong()).as("the summaries are not touched").isEqualTo(summaries);
        assertThat(auditEvents(p, "STRESS_PREDICTIONS_DELETED")).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------ not enough data

    @Test
    void notEnoughDataIsAnsweredHonestlyAndNothingIsStored() {
        Account p = personWithMeasured(5);
        FakeEngine.replyFixture("analyze-insufficient.json");

        Api.Res r = analyse(p, null);

        assertThat(r.status()).as("200, not 201: nothing was created").isEqualTo(200);
        assertThat(r.json().path("status").asString()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(r.json().has("predictionId")).isFalse();
        assertThat(r.json().has("prediction")).as("no number is invented").isFalse();
        assertThat(r.json().path("reasons").get(0).path("code").asString()).isEqualTo("BASELINE_NOT_READY");
        assertThat(r.json().path("model").path("name").asString()).isEqualTo(MODEL);
        assertThat(storedResults(p)).isZero();
        assertThat(auditEvents(p, "STRESS_ANALYSIS_RUN")).isEqualTo(1);
    }

    @Test
    void noSummariesAtAllMeansNoCallToTheEngine() {
        Account p = consentingPerson();

        Api.Res r = analyse(p, api.map("basis", "MEASURED"));

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("status").asString()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(r.json().path("reasons").get(0).path("code").asString()).isEqualTo("NO_RECORDS");
        assertThat(r.json().has("model")).as("no model ran").isFalse();
        assertThat(r.json().path("input").path("recordsSent").asInt()).isZero();
        assertThat(FakeEngine.calls()).isEmpty();
        assertThat(storedResults(p)).isZero();
    }

    // ------------------------------------------------------------------------------------ the two data families

    @Test
    void realAndSimulatedDataAreNeverMixed() {
        Account p = consentingPerson();
        UUID band = registerDevice(p, "Band", "BLE_HEART_RATE_BAND");
        UUID simulator = registerDevice(p, "Demo", "SIMULATOR");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            rows.add(measured(band, minutesAgo(i), 70));
        }
        rows.add(typedIn(minutesAgo(4), 72));
        rows.add(typedIn(minutesAgo(5), 74));
        rows.add(api.map("recordedAt", minutesAgo(6).toString(), "source", "UNAVAILABLE", "deviceId", band));
        for (int i = 10; i < 14; i++) {
            rows.add(simulated(simulator, minutesAgo(i), 80));
        }
        rows.add(api.map("recordedAt", minutesAgo(14).toString(), "source", "UNAVAILABLE", "deviceId", simulator));
        sendAll(p, rows);

        // default: real readings, what the person typed in, and the gaps of the real band
        assertThat(analyse(p, null).status()).isEqualTo(201);
        JsonNode real = lastEngineBody();
        assertThat(sources(real)).containsExactlyInAnyOrder("MEASURED", "MEASURED", "MEASURED", "USER_ENTERED", "USER_ENTERED", "UNAVAILABLE");

        // simulated: the demo readings and the gaps of the simulator, never a real value
        Api.Res demo = analyse(p, api.map("basis", "SIMULATED"));
        assertThat(demo.status()).as(demo.raw()).isEqualTo(201);
        assertThat(demo.json().path("basis").asString()).isEqualTo("SIMULATED");
        assertThat(demo.json().path("prediction").path("dataBasis").asString()).isEqualTo("SIMULATED");
        assertThat(sources(lastEngineBody())).containsExactlyInAnyOrder("SIMULATED", "SIMULATED", "SIMULATED", "SIMULATED", "UNAVAILABLE");
        assertThat(Database.ownerQuery("SELECT data_basis FROM stress_predictions WHERE user_id = ? ORDER BY created_at", p.userId()))
                .containsExactly("MEASURED", "SIMULATED");
    }

    @Test
    void aPersonWithOnlyDemoReadingsGetsNothingWhenAskingAboutRealOnes() {
        Account p = consentingPerson();
        UUID simulator = registerDevice(p, "Demo", "SIMULATOR");
        sendAll(p, List.of(simulated(simulator, minutesAgo(3), 80), simulated(simulator, minutesAgo(4), 81)));

        Api.Res r = analyse(p, null);

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("reasons").get(0).path("code").asString()).isEqualTo("NO_RECORDS");
        assertThat(FakeEngine.calls()).as("demo readings never reach a real person's analysis").isEmpty();
    }

    private static List<String> sources(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("records").forEach(rec -> out.add(rec.path("source").asString()));
        return out;
    }

    // ------------------------------------------------------------------------------------ the moment analysed

    @Test
    void aMomentInThePastIgnoresLaterSummaries() {
        Account p = consentingPerson();
        UUID band = registerDevice(p, "Band", "BLE_HEART_RATE_BAND");
        sendAll(p, List.of(measured(band, minutesAgo(30), 70), measured(band, minutesAgo(5), 90)));
        Instant asOf = minutesAgo(10);

        Api.Res r = analyse(p, api.map("asOf", asOf.toString()));

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        JsonNode body = lastEngineBody();
        assertThat(body.path("records").size()).as("the summary of five minutes ago is after the moment analysed").isEqualTo(1);
        assertThat(at(body.path("records").get(0).path("recordedAt").asString())).isEqualTo(minutesAgo(30));
        assertThat(at(body.path("asOf").asString())).isEqualTo(asOf);
        assertThat(at(r.json().path("asOf").asString())).isEqualTo(asOf);
    }

    @Test
    void impossibleRequestsAreRefusedBeforeAnythingIsSent() {
        Account p = personWithMeasured(3);
        Api.Res future = analyse(p, api.map("asOf", Instant.now().plus(1, ChronoUnit.HOURS).toString()));
        assertThat(future.status()).isEqualTo(400);
        assertThat(future.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(future.json().path("errors").toString()).contains("asOf");

        Api.Res ancient = analyse(p, api.map("asOf", Instant.now().minus(400, ChronoUnit.DAYS).toString()));
        assertThat(ancient.status()).isEqualTo(400);
        assertThat(ancient.json().path("errors").toString()).contains("asOf");

        assertThat(analyse(p, "{\"basis\": \"EVERYTHING\"}").status()).as("an unknown data family").isEqualTo(400);
        assertThat(analyse(p, "{not json").status()).isEqualTo(400);
        assertThat(analyse(p, api.map("asOf", "yesterday")).status()).isEqualTo(400);

        assertThat(FakeEngine.calls()).isEmpty();
        assertThat(storedResults(p)).isZero();
    }

    @Test
    void aPersonOrOrganisationNamedInTheRequestIsIgnored() {
        Account p = personWithMeasured(3);
        Account other = registerIndividual("Somebody Else");

        Api.Res r = analyse(p, api.map("basis", "MEASURED", "userId", other.userId(), "orgId", other.orgId(), "user_id", other.userId()));

        assertThat(r.status()).isEqualTo(201);
        assertThat(storedResults(p)).isEqualTo(1);
        assertThat(storedResults(other)).isZero();
        assertThat(FakeEngine.lastCall().body()).doesNotContain(other.userId().toString());
    }

    // ------------------------------------------------------------------------------------ the engine's answer is checked

    @Test
    void anAnswerThatCannotBeTrustedIsRefusedAndNothingIsStored() {
        Account p = personWithMeasured(3);
        Map<String, Consumer<ObjectNode>> broken = new java.util.LinkedHashMap<>();
        broken.put("a model nobody registered", root -> ((ObjectNode) root.path("model")).put("name", "mystery-model"));
        broken.put("a version nobody registered", root -> ((ObjectNode) root.path("model")).put("version", "9.9.9"));
        broken.put("a clinical claim the registry does not back", root -> ((ObjectNode) root.path("model")).put("clinicallyValidated", true));
        broken.put("an index above 100", root -> ((ObjectNode) root.path("prediction")).put("stressIndex", 150));
        broken.put("a negative index", root -> ((ObjectNode) root.path("prediction")).put("stressIndex", -1));
        broken.put("a confidence above 1", root -> ((ObjectNode) root.path("prediction")).put("confidence", 1.5));
        broken.put("an unknown level", root -> ((ObjectNode) root.path("prediction")).put("level", "SEVERE"));
        broken.put("an unknown data basis", root -> ((ObjectNode) root.path("prediction")).put("dataBasis", "GUESSED"));
        broken.put("simulated readings in an answer about real ones", root -> ((ObjectNode) root.path("prediction")).put("dataBasis", "SIMULATED"));
        broken.put("a window that ends before it starts", root -> ((ObjectNode) root.path("prediction")).put("windowEnd", "2020-01-01T00:00:00Z"));
        broken.put("no record count", root -> ((ObjectNode) root.path("prediction")).put("inputRecordCount", 0));
        broken.put("no explanation", root -> ((ObjectNode) root.path("prediction")).put("explanation", "because"));
        broken.put("no prediction", root -> root.putNull("prediction"));
        broken.put("an unknown status", root -> root.put("status", "MAYBE"));
        broken.put("no reasons list", root -> root.remove("reasons"));
        broken.put("no model description", root -> root.remove("model"));
        broken.put("a prediction where there should be none", root -> {
            JsonNode prediction = root.path("prediction");
            root.put("status", "INSUFFICIENT_DATA");
            root.set("prediction", prediction);
        });

        int expectedFailures = 0;
        for (var entry : broken.entrySet()) {
            ObjectNode answer = (ObjectNode) json.readTree(FakeEngine.fixture("analyze-ok-measured.json"));
            entry.getValue().accept(answer);
            FakeEngine.reply(200, answer.toString());

            Api.Res r = analyse(p, null);
            expectedFailures++;
            assertThat(r.status()).as(entry.getKey() + ": " + r.raw()).isEqualTo(502);
            assertThat(r.code()).as(entry.getKey()).isEqualTo("ANALYSIS_BAD_RESPONSE");
            assertThat(r.raw()).as("nothing from the engine's answer is repeated").doesNotContain("mystery-model");
            assertThat(storedResults(p)).as(entry.getKey()).isZero();
        }
        assertThat(auditEvents(p, "STRESS_ANALYSIS_FAILED")).as("every refusal is in the audit log").isEqualTo(expectedFailures);
        assertThat(auditEvents(p, "STRESS_ANALYSIS_RUN")).isZero();
    }

    @Test
    void engineProblemsGiveClearErrorsNeverAMadeUpResult() {
        Account p = personWithMeasured(3);
        String marker = "SECRET-ENGINE-DETAIL-123";

        FakeEngine.reply(500, "{\"detail\":\"" + marker + "\"}");
        Api.Res down = analyse(p, null);
        assertThat(down.status()).isEqualTo(503);
        assertThat(down.code()).isEqualTo("ANALYSIS_UNAVAILABLE");

        FakeEngine.reply(401, "{\"code\":\"UNAUTHORIZED\",\"detail\":\"" + marker + "\"}");
        Api.Res refused = analyse(p, null);
        assertThat(refused.status()).isEqualTo(502);
        assertThat(refused.code()).isEqualTo("ANALYSIS_BAD_RESPONSE");

        FakeEngine.reply(422, "{\"detail\":\"" + marker + "\"}");
        assertThat(analyse(p, null).status()).isEqualTo(502);

        FakeEngine.reply(200, "this is not json " + marker);
        Api.Res garbage = analyse(p, null);
        assertThat(garbage.status()).isEqualTo(502);

        FakeEngine.reply(200, "[]");
        assertThat(analyse(p, null).status()).isEqualTo(502);

        for (Api.Res r : List.of(down, refused, garbage)) {
            assertThat(r.raw()).as("the engine's text is never passed on").doesNotContain(marker);
            assertThat(r.text("requestId")).isNotBlank();
        }
        assertThat(storedResults(p)).isZero();
        assertThat(auditEvents(p, "STRESS_ANALYSIS_FAILED")).isEqualTo(5);
    }

    @Test
    void noDatabaseConnectionIsHeldWhileTheEngineIsCalled() {
        Account p = personWithMeasured(3);
        java.util.concurrent.atomic.AtomicInteger busy = new java.util.concurrent.atomic.AtomicInteger(-1);
        FakeEngine.whileServing(() -> busy.set(activeConnections()));

        assertThat(analyse(p, null).status()).isEqualTo(201);

        assertThat(busy.get()).as("the engine was called").isNotEqualTo(-1);
        assertThat(busy.get()).as("a slow engine must never hold a database connection").isZero();
    }

    @org.springframework.beans.factory.annotation.Autowired
    private javax.sql.DataSource dataSource;

    private int activeConnections() {
        try {
            return dataSource.unwrap(com.zaxxer.hikari.HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------------------------ audit

    @Test
    void theAuditLogHoldsCountsNeverTheResultAndAnAdministratorCannotReadIt() {
        Account worker = addPerson(adminA(), Role.EMPLOYEE, null, null);
        giveConsent(worker);
        giveAnalysisConsent(worker);
        UUID band = registerDevice(worker, "Band", "BLE_HEART_RATE_BAND");
        sendAll(worker, List.of(measured(band, minutesAgo(2), 71), measured(band, minutesAgo(3), 72)));
        JsonNode expected = json.readTree(FakeEngine.fixture("analyze-ok-measured.json"));

        assertThat(analyse(worker, null).status()).isEqualTo(201);

        List<String> details = Database.ownerQuery("SELECT details::text FROM audit_logs WHERE actor_user_id = ? AND action = 'STRESS_ANALYSIS_RUN'", worker.userId());
        assertThat(details).hasSize(1);
        assertThat(details.get(0)).contains("recordsSent").contains("MEASURED").contains("OK");
        String index = expected.path("prediction").path("stressIndex").asString();
        assertThat(details.get(0)).doesNotContain(index).doesNotContain("stressIndex").doesNotContain("confidence")
                .doesNotContain("level").doesNotContain("HIGH").doesNotContain("LOW").doesNotContain("explanation");

        // what an administrator of the same company can read in the audit log
        Api.Res log = api.get(BASE + "/audit-logs?size=100", adminA().access());
        assertThat(log.status()).isEqualTo(200);
        assertThat(log.raw()).contains("STRESS_ANALYSIS_RUN").doesNotContain(index).doesNotContain("stressIndex").doesNotContain("explanation");
    }

    private Account adminA() {
        return adminA;
    }
}

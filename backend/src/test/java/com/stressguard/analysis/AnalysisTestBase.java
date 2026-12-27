package com.stressguard.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.FakeEngine;
import com.stressguard.wellness.WellnessTestBase;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/** Helpers for the analysis tests. Every test starts with a normal fake engine and with people of its own. */
abstract class AnalysisTestBase extends WellnessTestBase {

    protected static final String MODEL = "personal-baseline-deviation";

    @BeforeEach
    void freshEngine() {
        FakeEngine.reset();
    }

    protected void giveAnalysisConsent(Account who) {
        Api.Res r = api.put(BASE + "/consents/STRESS_ANALYSIS", api.map("granted", true, "policyVersion", POLICY), who.access());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
    }

    protected void withdrawAnalysisConsent(Account who) {
        Api.Res r = api.put(BASE + "/consents/STRESS_ANALYSIS", api.map("granted", false, "policyVersion", POLICY), who.access());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
    }

    /** A new person who has given both consents. */
    protected Account consentingPerson() {
        Account p = registerIndividual("Analysis " + UUID.randomUUID().toString().substring(0, 6));
        giveConsent(p);
        giveAnalysisConsent(p);
        return p;
    }

    /** A consenting person with a band and {@code count} measured summaries, one per minute, the newest one minute ago. */
    protected Account personWithMeasured(int count) {
        Account p = consentingPerson();
        UUID band = registerDevice(p, "Band", "BLE_HEART_RATE_BAND");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            rows.add(measured(band, minutesAgo(i), 60 + (i % 7)));
        }
        sendAll(p, rows);
        return p;
    }

    protected void sendAll(Account who, List<Map<String, Object>> rows) {
        for (int from = 0; from < rows.size(); from += 1000) {
            Api.Res r = api.post(BASE + "/biometrics", api.map("records", new ArrayList<>(rows.subList(from, Math.min(rows.size(), from + 1000)))), who.access());
            assertThat(r.status()).as(r.raw()).isEqualTo(201);
        }
    }

    protected Api.Res analyse(Account who, Object body) {
        return api.post(BASE + "/analyses", body, who.access());
    }

    protected long storedResults(Account who) {
        return Database.ownerCount("SELECT count(*) FROM stress_predictions WHERE user_id = ?", who.userId());
    }

    protected long auditEvents(Account who, String action) {
        return Database.ownerCount("SELECT count(*) FROM audit_logs WHERE actor_user_id = ? AND action = ?", who.userId(), action);
    }

    /** The JSON that the backend sent to the engine in its last call. */
    protected JsonNode lastEngineBody() {
        FakeEngine.Call call = FakeEngine.lastCall();
        assertThat(call).as("the engine was called").isNotNull();
        return json.readTree(call.body());
    }

    protected static Instant at(Object value) {
        return Instant.parse(String.valueOf(value));
    }
}

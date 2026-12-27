package com.stressguard.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.FakeEngine;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** Own application context with small limits: 5 analyses a minute per person, a 1 second time-out and at most 100 summaries per analysis. */
class AnalysisLimitsTest extends AnalysisTestBase {

    @DynamicPropertySource
    static void smallLimits(DynamicPropertyRegistry registry) {
        registry.add("stressguard.ai-engine.requests-per-minute", () -> "5");
        registry.add("stressguard.ai-engine.read-timeout", () -> "PT1S");
        registry.add("stressguard.ai-engine.max-records", () -> "100");
    }

    @Test
    void theSixthAnalysisInAMinuteIsRefusedForThatPersonOnly() {
        Account busy = consentingPerson();   // no summaries: each answer is quick and the engine is not even called
        Account calm = consentingPerson();
        for (int i = 1; i <= 5; i++) {
            assertThat(analyse(busy, null).status()).as("analysis " + i).isEqualTo(200);
        }
        Api.Res sixth = analyse(busy, null);
        assertThat(sixth.status()).isEqualTo(429);
        assertThat(sixth.code()).isEqualTo("ANALYSIS_RATE_LIMITED");
        assertThat(sixth.text("detail")).contains("seconds");
        assertThat(sixth.text("requestId")).isNotBlank();

        assertThat(analyse(calm, null).status()).as("somebody else is not slowed down").isEqualTo(200);
    }

    @Test
    void aSlowEngineEndsInAClearErrorWithinTheTimeLimit() {
        Account p = personWithMeasured(3);
        FakeEngine.delayEveryAnswerBy(3_000);

        long start = System.nanoTime();
        Api.Res r = analyse(p, null);
        long millis = (System.nanoTime() - start) / 1_000_000;

        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("ANALYSIS_UNAVAILABLE");
        assertThat(millis).as("the call was given up after about a second, not after the engine's three").isLessThan(2_500);
        assertThat(storedResults(p)).isZero();
    }

    @Test
    void moreSummariesThanTheLimitSendsTheNewestOnesAndSaysSo() {
        Account p = consentingPerson();
        UUID band = registerDevice(p, "Band", "BLE_HEART_RATE_BAND");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 150; i++) {
            rows.add(measured(band, minutesAgo(i), 60 + (i % 9)));
        }
        sendAll(p, rows);

        Api.Res r = analyse(p, null);

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.json().path("input").path("recordsSent").asInt()).isEqualTo(100);
        assertThat(r.json().path("input").path("historyTruncated").asBoolean()).as("the person is told the history was cut").isTrue();
        assertThat(r.json().path("input").path("maxRecords").asInt()).isEqualTo(100);
        JsonNode sent = lastEngineBody().path("records");
        assertThat(sent.size()).isEqualTo(100);
        assertThat(at(sent.get(0).path("recordedAt").asString())).as("the oldest of the 100 newest").isEqualTo(minutesAgo(100));
        assertThat(at(sent.get(99).path("recordedAt").asString())).as("the newest").isEqualTo(minutesAgo(1));
    }
}

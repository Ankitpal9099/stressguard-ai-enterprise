package com.stressguard.wellness;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.TwoCompanyTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Helpers shared by the tests of consent, devices and biometric summaries. */
public abstract class WellnessTestBase extends TwoCompanyTest {

    protected static final String BASE = "/api/v1";
    protected static final String POLICY = "1";

    /** The API leaves empty fields out of its JSON (default-property-inclusion: non_null), so "no value" means missing or null. */
    protected static boolean empty(tools.jackson.databind.JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    protected void giveConsent(Account who) {
        Api.Res r = api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", true, "policyVersion", POLICY), who.access());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.json().path("granted").asBoolean()).isTrue();
    }

    protected void withdrawConsent(Account who) {
        Api.Res r = api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", false, "policyVersion", POLICY), who.access());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
    }

    protected UUID registerDevice(Account who, String name, String type) {
        Api.Res r = api.post(BASE + "/devices", api.map("name", name + " " + UUID.randomUUID().toString().substring(0, 6), "deviceType", type), who.access());
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return UUID.fromString(r.text("id"));
    }

    /** Whole minutes in UTC, a little in the past, so that the records are always inside the accepted period. */
    protected static Instant minutesAgo(int minutes) {
        return Instant.now().truncatedTo(ChronoUnit.MINUTES).minus(minutes, ChronoUnit.MINUTES);
    }

    protected Map<String, Object> measured(UUID device, Instant at, int heartRate) {
        return api.map("recordedAt", at.toString(), "source", "MEASURED", "deviceId", device, "heartRateBpm", heartRate, "qualityScore", 0.9);
    }

    protected Map<String, Object> simulated(UUID device, Instant at, int heartRate) {
        return api.map("recordedAt", at.toString(), "source", "SIMULATED", "deviceId", device, "heartRateBpm", heartRate, "qualityScore", 0.8);
    }

    protected Map<String, Object> typedIn(Instant at, int heartRate) {
        return api.map("recordedAt", at.toString(), "source", "USER_ENTERED", "heartRateBpm", heartRate);
    }

    @SafeVarargs
    protected final Api.Res send(Account who, Map<String, Object>... records) {
        return api.post(BASE + "/biometrics", api.map("records", new ArrayList<>(List.of(records))), who.access());
    }
}

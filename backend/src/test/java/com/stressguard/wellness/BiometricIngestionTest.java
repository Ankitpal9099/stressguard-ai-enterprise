package com.stressguard.wellness;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.Role;
import com.stressguard.support.Api;
import com.stressguard.support.Database;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BiometricIngestionTest extends WellnessTestBase {

    /** A signed-in person who gave consent and owns a band and a simulator. */
    private record Setup(Account person, UUID band, UUID simulator) {
    }

    private Setup ready() {
        Account person = registerIndividual("Ingest");
        giveConsent(person);
        return new Setup(person, registerDevice(person, "Band", "BLE_HEART_RATE_BAND"), registerDevice(person, "Simulator", "SIMULATOR"));
    }

    private long stored(Account person) {
        return Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ?", person.userId());
    }

    // ------------------------------------------------------------------------------------ consent

    @Test
    void nothingIsAcceptedWithoutConsent() {
        Account person = registerIndividual("No Consent");
        UUID band = registerDevice(person, "Band", "BLE_HEART_RATE_BAND");

        Api.Res r = send(person, measured(band, minutesAgo(3), 70));
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("CONSENT_REQUIRED");
        assertThat(stored(person)).isZero();

        giveConsent(person);
        assertThat(send(person, measured(band, minutesAgo(3), 70)).status()).isEqualTo(201);

        withdrawConsent(person);
        Api.Res after = send(person, measured(band, minutesAgo(4), 71));
        assertThat(after.status()).as("withdrawing stops new data at once").isEqualTo(403);
        assertThat(after.code()).isEqualTo("CONSENT_REQUIRED");
        assertThat(stored(person)).as("what was stored earlier is not touched by a withdrawal").isEqualTo(1);
    }

    @Test
    void consentForSharingAggregatesDoesNotOpenTheDoorToIngestion() {
        Account person = registerIndividual("Wrong Purpose");
        UUID band = registerDevice(person, "Band", "BLE_HEART_RATE_BAND");
        api.put(BASE + "/consents/AGGREGATE_SHARING", api.map("granted", true, "policyVersion", POLICY), person.access());
        assertThat(send(person, measured(band, minutesAgo(3), 70)).code()).isEqualTo("CONSENT_REQUIRED");
    }

    // ------------------------------------------------------------------------------------ the happy path

    @Test
    void measuredSimulatedAndTypedInDataAreStoredAndLabelledForWhatTheyAre() {
        Setup s = ready();
        Api.Res r = send(s.person(),
                measured(s.band(), minutesAgo(10), 72),
                simulated(s.simulator(), minutesAgo(10), 80),
                typedIn(minutesAgo(10), 90),
                api.map("recordedAt", minutesAgo(9).toString(), "source", "UNAVAILABLE", "deviceId", s.band()));

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.json().path("received").asInt()).isEqualTo(4);
        assertThat(r.json().path("accepted").asInt()).isEqualTo(4);
        assertThat(r.json().path("duplicates").asInt()).isZero();

        Api.Res list = api.get(BASE + "/biometrics", s.person().access());
        assertThat(list.json().path("totalItems").asInt()).isEqualTo(4);
        Map<String, Integer> bySource = new LinkedHashMap<>();
        for (var item : list.json().path("items")) {
            bySource.merge(item.path("source").asString(), 1, Integer::sum);
            if ("UNAVAILABLE".equals(item.path("source").asString())) {
                assertThat(empty(item.path("heartRateBpm"))).as("a gap has no value").isTrue();
            }
            assertThat(item.path("receivedAt").asString()).isNotBlank();
            assertThat(item.path("windowSeconds").asInt()).as("default window").isEqualTo(60);
        }
        assertThat(bySource).containsOnlyKeys("MEASURED", "SIMULATED", "USER_ENTERED", "UNAVAILABLE");

        // the band was heard from, the simulator too
        assertThat(empty(api.get(BASE + "/devices/" + s.band(), s.person().access()).json().path("lastSeenAt"))).isFalse();
        assertThat(empty(api.get(BASE + "/devices/" + s.simulator(), s.person().access()).json().path("lastSeenAt"))).isFalse();
    }

    @Test
    void allValuesAreStoredExactlyAsSentWithoutRoundingOrInvention() {
        Setup s = ready();
        Instant at = minutesAgo(20);
        Map<String, Object> full = api.map("recordedAt", at.toString(), "source", "MEASURED", "deviceId", s.band(), "windowSeconds", 300,
                "heartRateBpm", 64, "hrvRmssdMs", 42.5, "respirationRateBpm", 14.2, "skinTemperatureC", 33.7,
                "edaMicrosiemens", 3.25, "steps", 120, "qualityScore", 0.85);
        assertThat(send(s.person(), full).status()).isEqualTo(201);

        var item = api.get(BASE + "/biometrics", s.person().access()).json().path("items").get(0);
        assertThat(Instant.parse(item.path("recordedAt").asString())).isEqualTo(at);
        assertThat(item.path("windowSeconds").asInt()).isEqualTo(300);
        assertThat(item.path("heartRateBpm").asInt()).isEqualTo(64);
        assertThat(item.path("hrvRmssdMs").decimalValue()).isEqualByComparingTo("42.5");
        assertThat(item.path("respirationRateBpm").decimalValue()).isEqualByComparingTo("14.2");
        assertThat(item.path("skinTemperatureC").decimalValue()).isEqualByComparingTo("33.7");
        assertThat(item.path("edaMicrosiemens").decimalValue()).isEqualByComparingTo("3.25");
        assertThat(item.path("steps").asInt()).isEqualTo(120);
        assertThat(item.path("qualityScore").decimalValue()).isEqualByComparingTo("0.85");
    }

    @Test
    void thePersonAndTheOrganisationAlwaysComeFromTheSignInNeverFromTheRequest() {
        Setup s = ready();
        Map<String, Object> sample = measured(s.band(), minutesAgo(5), 70);
        sample.put("userId", employeeB.userId());
        sample.put("orgId", employeeB.orgId());
        Map<String, Object> body = api.map("records", new ArrayList<>(List.of(sample)), "userId", employeeB.userId(), "orgId", employeeB.orgId());

        assertThat(api.post(BASE + "/biometrics", body, s.person().access()).status()).isEqualTo(201);
        assertThat(stored(s.person())).isEqualTo(1);
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ?", employeeB.userId())).isZero();
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ? AND org_id = ?", s.person().userId(), s.person().orgId())).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------ duplicates

    @Test
    void sendingTheSameWindowAgainIsHarmlessAndTheFirstValueWins() {
        Setup s = ready();
        Instant at = minutesAgo(8);
        Api.Res first = send(s.person(), measured(s.band(), at, 70));
        assertThat(first.status()).isEqualTo(201);

        Api.Res retry = send(s.person(), measured(s.band(), at, 99));   // the same window, a different value
        assertThat(retry.status()).as("nothing new was stored: 200, not 201").isEqualTo(200);
        assertThat(retry.json().path("accepted").asInt()).isZero();
        assertThat(retry.json().path("duplicates").asInt()).isEqualTo(1);
        assertThat(api.get(BASE + "/biometrics", s.person().access()).json().path("items").get(0).path("heartRateBpm").asInt()).isEqualTo(70);

        Api.Res mixed = send(s.person(), measured(s.band(), at, 99), measured(s.band(), minutesAgo(7), 71));
        assertThat(mixed.status()).isEqualTo(201);
        assertThat(mixed.json().path("accepted").asInt()).isEqualTo(1);
        assertThat(mixed.json().path("duplicates").asInt()).isEqualTo(1);
        assertThat(stored(s.person())).isEqualTo(2);
    }

    @Test
    void typedInValuesForTheSameMinuteAreDuplicatesToo() {
        Setup s = ready();
        Instant at = minutesAgo(12);
        assertThat(send(s.person(), typedIn(at, 80)).status()).isEqualTo(201);
        Api.Res again = send(s.person(), typedIn(at, 85));
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.json().path("duplicates").asInt()).isEqualTo(1);
        assertThat(stored(s.person())).isEqualTo(1);
    }

    @Test
    void theSameWindowTwiceInOneRequestIsAnErrorBecauseTheSenderIsConfused() {
        Setup s = ready();
        Instant at = minutesAgo(8);
        Api.Res r = send(s.person(), measured(s.band(), at, 70), measured(s.band(), at, 71));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.raw()).contains("records[1]").contains("twice");
        assertThat(stored(s.person())).isZero();
    }

    // ------------------------------------------------------------------------------------ all or nothing

    @Test
    void oneBadRecordRejectsTheWholeRequestAndNothingIsStored() {
        Setup s = ready();
        Api.Res r = send(s.person(),
                measured(s.band(), minutesAgo(10), 70),
                measured(s.band(), minutesAgo(9), 71),
                measured(s.band(), minutesAgo(8), 400),     // impossible heart rate
                measured(s.band(), minutesAgo(7), 72));

        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(r.raw()).as("the error says WHICH record and WHICH field").contains("records[2].heartRateBpm");
        assertThat(stored(s.person())).as("not even the good records before it").isZero();
    }

    @Test
    void everyProblemIsReportedAtOnceSoTheSenderCanFixThemAllInOneGo() {
        Setup s = ready();
        Api.Res r = send(s.person(),
                measured(s.band(), minutesAgo(10), 70),                                                        // fine
                measured(UUID.randomUUID(), minutesAgo(9), 70),                                                // not their device
                simulated(s.band(), minutesAgo(8), 70),                                                        // simulated needs a simulator
                api.map("recordedAt", minutesAgo(7).toString(), "source", "USER_ENTERED", "deviceId", s.band(), "heartRateBpm", 70));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.json().path("errors").size()).isGreaterThanOrEqualTo(3);
        assertThat(r.raw()).contains("records[1].deviceId").contains("records[2].source").contains("records[3].deviceId");
        assertThat(r.raw()).doesNotContain("records[0]");
        assertThat(stored(s.person())).isZero();
    }

    // ------------------------------------------------------------------------------------ the validation matrix

    @Test
    void impossibleValuesAreRefusedAtTheEdgesAndAcceptedJustInsideThem() {
        Setup s = ready();
        Object[][] bad = {
                {"heartRateBpm", 19}, {"heartRateBpm", 251}, {"heartRateBpm", -5},
                {"hrvRmssdMs", -0.1}, {"hrvRmssdMs", 500.1}, {"hrvRmssdMs", 12.34},
                {"respirationRateBpm", 1.9}, {"respirationRateBpm", 80.1},
                {"skinTemperatureC", 19.9}, {"skinTemperatureC", 45.1},
                {"edaMicrosiemens", -1}, {"edaMicrosiemens", 200.01},
                {"steps", -1}, {"steps", 20001},
                {"qualityScore", -0.01}, {"qualityScore", 1.01},
                {"windowSeconds", 0}, {"windowSeconds", 3601}};
        for (Object[] pair : bad) {
            Map<String, Object> sample = measured(s.band(), minutesAgo(30), 70);
            sample.put((String) pair[0], pair[1]);
            Api.Res r = send(s.person(), sample);
            assertThat(r.status()).as(pair[0] + " = " + pair[1] + ": " + r.raw()).isEqualTo(400);
            assertThat(r.raw()).as(pair[0] + " = " + pair[1]).contains("records[0]." + pair[0]);
        }
        assertThat(stored(s.person())).isZero();

        // the very edges are fine
        List<Map<String, Object>> edges = new ArrayList<>();
        Object[][] good = {{"heartRateBpm", 20}, {"heartRateBpm", 250}, {"hrvRmssdMs", 0}, {"hrvRmssdMs", 500}, {"respirationRateBpm", 2},
                {"respirationRateBpm", 80}, {"skinTemperatureC", 20}, {"skinTemperatureC", 45}, {"edaMicrosiemens", 0}, {"edaMicrosiemens", 200},
                {"steps", 0}, {"steps", 20000}};
        for (int i = 0; i < good.length; i++) {
            Map<String, Object> sample = api.map("recordedAt", minutesAgo(100 + i).toString(), "source", "MEASURED", "deviceId", s.band(), "qualityScore", 1);
            sample.put((String) good[i][0], good[i][1]);
            edges.add(sample);
        }
        Api.Res ok = api.post(BASE + "/biometrics", api.map("records", edges), s.person().access());
        assertThat(ok.status()).as(ok.raw()).isEqualTo(201);
        assertThat(ok.json().path("accepted").asInt()).isEqualTo(good.length);
    }

    @Test
    void theRulesOfEachSourceAreEnforcedByTheApplicationBeforeTheDatabaseEverSeesTheData() {
        Setup s = ready();
        Instant at = minutesAgo(15);
        Map<String, Object> noDevice = api.map("recordedAt", at.toString(), "source", "MEASURED", "heartRateBpm", 70, "qualityScore", 0.9);
        Map<String, Object> noQuality = api.map("recordedAt", at.toString(), "source", "MEASURED", "deviceId", s.band(), "heartRateBpm", 70);
        Map<String, Object> noValue = api.map("recordedAt", at.toString(), "source", "MEASURED", "deviceId", s.band(), "qualityScore", 0.9);
        Map<String, Object> typedWithDevice = api.map("recordedAt", at.toString(), "source", "USER_ENTERED", "deviceId", s.band(), "heartRateBpm", 70);
        Map<String, Object> typedWithoutValue = api.map("recordedAt", at.toString(), "source", "USER_ENTERED");
        Map<String, Object> gapWithValue = api.map("recordedAt", at.toString(), "source", "UNAVAILABLE", "heartRateBpm", 70);
        Map<String, Object> gapWithQuality = api.map("recordedAt", at.toString(), "source", "UNAVAILABLE", "qualityScore", 0.5);
        Map<String, Object> measuredBySimulator = measured(s.simulator(), at, 70);
        Map<String, Object> simulatedByBand = simulated(s.band(), at, 70);
        Map<String, Object> noSource = api.map("recordedAt", at.toString(), "heartRateBpm", 70);
        Map<String, Object> noTime = api.map("source", "USER_ENTERED", "heartRateBpm", 70);
        Map<String, Object> unknownSource = api.map("recordedAt", at.toString(), "source", "GUESSED", "heartRateBpm", 70);

        Object[][] cases = {{"measured without device", noDevice}, {"measured without quality", noQuality}, {"measured without a value", noValue},
                {"typed-in with a device", typedWithDevice}, {"typed-in without a value", typedWithoutValue}, {"gap with a value", gapWithValue},
                {"gap with quality", gapWithQuality}, {"simulator passing as measured", measuredBySimulator}, {"band passing as simulated", simulatedByBand},
                {"no source", noSource}, {"no time", noTime}, {"unknown source", unknownSource}};
        for (Object[] c : cases) {
            @SuppressWarnings("unchecked")
            Api.Res r = send(s.person(), (Map<String, Object>) c[1]);
            assertThat(r.status()).as(c[0] + ": " + r.raw()).isEqualTo(400);
            assertThat(r.json().has("code")).as(String.valueOf(c[0])).isTrue();
        }
        assertThat(stored(s.person())).isZero();
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'BIOMETRIC_BATCH_RECEIVED' AND actor_user_id = ?", s.person().userId()))
                .as("a refused request is not a received batch").isZero();
    }

    @Test
    void theTimeOfARecordMustBeSensible() {
        Setup s = ready();
        Instant now = Instant.now();
        Api.Res future = send(s.person(), measured(s.band(), now.plus(20, ChronoUnit.MINUTES), 70));
        assertThat(future.status()).isEqualTo(400);
        assertThat(future.raw()).contains("records[0].recordedAt").contains("future");

        assertThat(send(s.person(), measured(s.band(), now.plus(2, ChronoUnit.MINUTES), 70)).status()).as("a clock that runs a little ahead is tolerated").isEqualTo(201);

        Api.Res ancient = send(s.person(), measured(s.band(), now.minus(400, ChronoUnit.DAYS), 70));
        assertThat(ancient.status()).isEqualTo(400);
        assertThat(ancient.raw()).contains("records[0].recordedAt").contains("retention");

        Api.Res noZone = api.post(BASE + "/biometrics", api.map("records", List.of(api.map("recordedAt", "yesterday", "source", "USER_ENTERED", "heartRateBpm", 70))), s.person().access());
        assertThat(noZone.status()).isEqualTo(400);
        assertThat(stored(s.person())).isEqualTo(1);
    }

    @Test
    void theSizeOfARequestIsLimited() {
        Setup s = ready();
        for (Object body : new Object[] {api.map(), api.map("records", List.of()), api.map("records", null)}) {
            Api.Res r = api.post(BASE + "/biometrics", body, s.person().access());
            assertThat(r.status()).as(String.valueOf(body)).isEqualTo(400);
            assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        }
        List<Map<String, Object>> tooMany = new ArrayList<>();
        Instant start = minutesAgo(1100);
        for (int i = 0; i < 1001; i++) {
            tooMany.add(typedIn(start.plus(i, ChronoUnit.MINUTES), 70));
        }
        Api.Res over = api.post(BASE + "/biometrics", api.map("records", tooMany), s.person().access());
        assertThat(over.status()).isEqualTo(400);
        assertThat(stored(s.person())).isZero();

        tooMany.remove(1000);
        Api.Res exactly = api.post(BASE + "/biometrics", api.map("records", tooMany), s.person().access());
        assertThat(exactly.status()).as("1000 is the limit and is allowed").isEqualTo(201);
        assertThat(exactly.json().path("accepted").asInt()).isEqualTo(1000);
        assertThat(stored(s.person())).isEqualTo(1000);

        Api.Res notJson = api.send(org.springframework.http.HttpMethod.POST, BASE + "/biometrics", "{records:", s.person().access());
        assertThat(notJson.status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------------------------ devices

    @Test
    void onlyTheOwnersActiveDeviceCanBeUsed() {
        Setup s = ready();
        Account other = registerIndividual("Other Owner");
        UUID othersBand = registerDevice(other, "Their band", "BLE_HEART_RATE_BAND");
        UUID employeesBand = registerDevice(employeeA, "Employee band", "BLE_HEART_RATE_BAND");
        UUID betaBand = registerDevice(employeeB, "Beta band", "BLE_HEART_RATE_BAND");

        for (UUID foreign : new UUID[] {othersBand, employeesBand, betaBand, UUID.randomUUID()}) {
            Api.Res r = send(s.person(), measured(foreign, minutesAgo(6), 70));
            assertThat(r.status()).isEqualTo(400);
            assertThat(r.raw()).contains("records[0].deviceId").contains("not one of your devices");
        }
        assertThat(stored(s.person())).isZero();
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE device_id = ?", othersBand)).isZero();

        api.post(BASE + "/devices/" + s.band() + "/revoke", null, s.person().access());
        Api.Res revoked = send(s.person(), measured(s.band(), minutesAgo(6), 70));
        assertThat(revoked.status()).isEqualTo(400);
        assertThat(revoked.raw()).contains("revoked");
        assertThat(stored(s.person())).isZero();
        assertThat(send(s.person(), typedIn(minutesAgo(6), 70)).status()).as("typing a value in needs no device").isEqualTo(201);
    }

    // ------------------------------------------------------------------------------------ audit

    @Test
    void theAuditLogCountsWhatArrivedButNeverContainsTheValues() {
        Setup s = ready();
        assertThat(send(s.person(), measured(s.band(), minutesAgo(5), 213), typedIn(minutesAgo(5), 213)).status()).isEqualTo(201);

        List<String> events = Database.ownerQuery("SELECT details::text FROM audit_logs WHERE action = 'BIOMETRIC_BATCH_RECEIVED' AND actor_user_id = ?", s.person().userId());
        assertThat(events).hasSize(1);
        assertThat(events.get(0)).contains("accepted").contains("received");
        assertThat(events.get(0)).as("no heart rate in the log").doesNotContain("213").doesNotContain("heartRate");
        assertThat(events.get(0)).doesNotContain(s.band().toString());
    }

    // ------------------------------------------------------------------------------------ reading

    @Test
    void theListIsNewestFirstPagedAndFiltered() {
        Setup s = ready();
        List<Map<String, Object>> records = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            records.add(measured(s.band(), minutesAgo(i * 10), 60 + i));
        }
        records.add(simulated(s.simulator(), minutesAgo(5), 99));
        assertThat(api.post(BASE + "/biometrics", api.map("records", records), s.person().access()).status()).isEqualTo(201);

        Api.Res all = api.get(BASE + "/biometrics?size=100", s.person().access());
        assertThat(all.json().path("totalItems").asInt()).isEqualTo(6);
        List<Instant> times = new ArrayList<>();
        all.json().path("items").forEach(i -> times.add(Instant.parse(i.path("recordedAt").asString())));
        assertThat(times).as("newest first").isSortedAccordingTo(java.util.Comparator.reverseOrder());

        Api.Res page2 = api.get(BASE + "/biometrics?size=4&page=1", s.person().access());
        assertThat(page2.json().path("items").size()).isEqualTo(2);
        assertThat(page2.json().path("totalPages").asInt()).isEqualTo(2);
        assertThat(api.get(BASE + "/biometrics?size=0", s.person().access()).json().path("size").asInt()).as("a size below 1 becomes 1").isEqualTo(1);
        assertThat(api.get(BASE + "/biometrics?size=5000", s.person().access()).json().path("size").asInt()).isLessThanOrEqualTo(100);
        assertThat(api.get(BASE + "/biometrics?page=-3", s.person().access()).json().path("page").asInt()).isZero();

        assertThat(api.get(BASE + "/biometrics?source=SIMULATED", s.person().access()).json().path("totalItems").asInt()).isEqualTo(1);
        assertThat(api.get(BASE + "/biometrics?source=MEASURED", s.person().access()).json().path("totalItems").asInt()).isEqualTo(5);
        assertThat(api.get(BASE + "/biometrics?source=USER_ENTERED", s.person().access()).json().path("totalItems").asInt()).isZero();
        assertThat(api.get(BASE + "/biometrics?deviceId=" + s.simulator(), s.person().access()).json().path("totalItems").asInt()).isEqualTo(1);
        assertThat(api.get(BASE + "/biometrics?deviceId=" + UUID.randomUUID(), s.person().access()).json().path("totalItems").asInt()).isZero();

        String from = minutesAgo(25).toString();
        assertThat(api.get(BASE + "/biometrics?source=MEASURED&from=" + from, s.person().access()).json().path("totalItems").asInt()).as("the two newest measured").isEqualTo(2);
        assertThat(api.get(BASE + "/biometrics?source=MEASURED&to=" + from, s.person().access()).json().path("totalItems").asInt()).as("'to' is exclusive: the three oldest").isEqualTo(3);

        Api.Res backwards = api.get(BASE + "/biometrics?from=" + minutesAgo(5) + "&to=" + minutesAgo(50), s.person().access());
        assertThat(backwards.status()).isEqualTo(400);
        assertThat(backwards.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(api.get(BASE + "/biometrics?source=NONSENSE", s.person().access()).status()).isEqualTo(400);
        assertThat(api.get(BASE + "/biometrics?from=not-a-time", s.person().access()).status()).isEqualTo(400);
    }

    @Test
    void theDailySummaryListStartsEmptyAndRejectsBackwardsRanges() {
        Setup s = ready();
        send(s.person(), measured(s.band(), minutesAgo(5), 70));
        Api.Res r = api.get(BASE + "/biometrics/daily", s.person().access());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("totalItems").asInt()).as("recent data is still raw: nothing was rolled up yet").isZero();
        assertThat(api.get(BASE + "/biometrics/daily?from=2026-02-01&to=2026-01-01", s.person().access()).status()).isEqualTo(400);
        assertThat(api.get(BASE + "/biometrics/daily?from=01-02-2026", s.person().access()).status()).isEqualTo(400);
    }

    @Test
    void aDayThatWasAlreadyRolledUpIsClosedForNewRecords() {
        Setup s = ready();
        Instant yesterday = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        java.time.LocalDate day = yesterday.atZone(java.time.ZoneOffset.UTC).toLocalDate();
        // as if the retention job had summarised that day (written behind the application's back)
        Database.ownerUpdate("INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count) VALUES (?, ?, ?, 'MEASURED', 3)",
                s.person().orgId(), s.person().userId(), day);

        Api.Res r = send(s.person(), measured(s.band(), yesterday, 70));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.raw()).contains("records[0].recordedAt").contains("rolled up");
        assertThat(send(s.person(), typedIn(yesterday, 70)).status()).as("another source on that day is not closed").isEqualTo(201);
        assertThat(send(s.person(), measured(s.band(), minutesAgo(5), 70)).status()).as("today is open").isEqualTo(201);
    }

    // ------------------------------------------------------------------------------------ who can read what

    @Test
    void nobodyReadsAnotherPersonsSummariesNotEvenTheAdministratorsOfTheSameCompany() {
        Account employee = addPerson(adminA, Role.EMPLOYEE, null, null);
        giveConsent(employee);
        UUID band = registerDevice(employee, "Band", "BLE_HEART_RATE_BAND");
        assertThat(send(employee, measured(band, minutesAgo(5), 137), typedIn(minutesAgo(6), 138)).status()).isEqualTo(201);

        for (Account snooper : new Account[] {adminA, hrA, branchManagerA, employeeA, adminB, employeeB, solo}) {
            for (String path : new String[] {"/biometrics", "/biometrics?size=100", "/biometrics?deviceId=" + band, "/biometrics?source=MEASURED",
                    "/biometrics?userId=" + employee.userId(), "/biometrics?orgId=" + employee.orgId(), "/biometrics/daily?size=100"}) {
                Api.Res r = api.get(BASE + path, snooper.access());
                assertThat(r.status()).as(snooper.role() + " " + path).isEqualTo(200);
                assertThat(r.json().path("totalItems").asInt()).as(snooper.role() + " " + path).isZero();
                assertThat(r.raw()).doesNotContain(band.toString());
            }
        }
        assertThat(api.get(BASE + "/biometrics", employee.access()).json().path("totalItems").asInt()).isEqualTo(2);
    }

    @Test
    void theSuperAdminHasNoBiometricDataAndCannotSendAny() {
        assertThat(api.get(BASE + "/biometrics", superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.get(BASE + "/biometrics/daily", superAdmin.access()).status()).isEqualTo(403);
        assertThat(send(superAdmin, typedIn(minutesAgo(5), 70)).status()).isEqualTo(403);
    }
}

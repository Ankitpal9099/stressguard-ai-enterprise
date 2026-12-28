package com.stressguard.checkin;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.wellness.WellnessTestBase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The daily sleep and mood check-in: what is typed in is stored as typed in (USER_ENTERED), only with the person's own
 * consent, only for the person, and the database refuses what the API never sends.
 */
class CheckinApiTest extends WellnessTestBase {

    private static final String CHECKINS = BASE + "/checkins";

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private void consent(Account who, boolean granted) {
        Api.Res r = api.put(BASE + "/consents/WELLNESS_CHECKIN", api.map("granted", granted, "policyVersion", POLICY), who.access());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.json().path("granted").asBoolean()).isEqualTo(granted);
    }

    /** A new person who turned the check-in consent on. */
    private Account person() {
        Account p = registerIndividual("Checkin " + UUID.randomUUID().toString().substring(0, 6));
        consent(p, true);
        return p;
    }

    private Api.Res save(Account who, LocalDate day, Object body) {
        return api.put(CHECKINS + "/" + day, body, who.access());
    }

    private long rows(Account who) {
        return Database.ownerCount("SELECT count(*) FROM wellness_checkins WHERE user_id = ?", who.userId());
    }

    private Map<String, Object> full(double hours, int quality, int mood) {
        return api.map("sleepHours", hours, "sleepQuality", quality, "mood", mood);
    }

    // ------------------------------------------------------------------------------------ consent

    @Test
    void savingNeedsTheCheckinConsentAndNoOtherConsentIsEnough() {
        Account p = registerIndividual("No Consent");

        Api.Res none = save(p, today(), full(7.5, 4, 3));
        assertThat(none.status()).as(none.raw()).isEqualTo(403);
        assertThat(none.code()).isEqualTo("CONSENT_REQUIRED");
        assertThat(none.text("detail")).contains("WELLNESS_CHECKIN");

        giveConsent(p);                                    // BIOMETRIC_PROCESSING
        api.put(BASE + "/consents/STRESS_ANALYSIS", api.map("granted", true, "policyVersion", POLICY), p.access());
        assertThat(save(p, today(), full(7.5, 4, 3)).code()).as("the other two consents do not cover it").isEqualTo("CONSENT_REQUIRED");
        assertThat(rows(p)).isZero();

        consent(p, true);
        assertThat(save(p, today(), full(7.5, 4, 3)).status()).isEqualTo(201);
        assertThat(rows(p)).isEqualTo(1);
    }

    @Test
    void theConsentIsOffForANewPersonAndItsOwnSwitch() {
        Account p = registerIndividual("Fresh");
        Api.Res r = api.get(BASE + "/consents", p.access());
        JsonNode item = null;
        for (JsonNode i : r.json().path("items")) {
            if ("WELLNESS_CHECKIN".equals(i.path("purpose").asString())) {
                item = i;
            }
        }
        assertThat(item).as("the overview lists the new purpose").isNotNull();
        assertThat(item.path("granted").asBoolean()).isFalse();
        consent(p, true);
        for (JsonNode i : api.get(BASE + "/consents", p.access()).json().path("items")) {
            assertThat(i.path("granted").asBoolean()).as(i.path("purpose").asString())
                    .isEqualTo("WELLNESS_CHECKIN".equals(i.path("purpose").asString()));
        }
    }

    @Test
    void readingAndDeletingNeedNoConsentSoWithdrawingNeverTrapsData() {
        Account p = person();
        assertThat(save(p, today(), full(6, 3, 2)).status()).isEqualTo(201);

        consent(p, false);
        assertThat(save(p, today(), full(8, 5, 5)).code()).as("saving stops").isEqualTo("CONSENT_REQUIRED");
        Api.Res list = api.get(CHECKINS, p.access());
        assertThat(list.json().path("items").size()).as("what was kept can still be read").isEqualTo(1);
        assertThat(list.json().path("items").get(0).path("mood").asInt()).as("and was not changed").isEqualTo(2);
        assertThat(api.delete(CHECKINS + "/" + today(), p.access()).status()).as("and can be deleted").isEqualTo(204);
        assertThat(rows(p)).isZero();
    }

    // ------------------------------------------------------------------------------------ saving

    @Test
    void aNewDayIsCreatedAndTheSameDayIsReplacedNotMerged() {
        Account p = person();

        Api.Res first = save(p, today(), full(7.5, 4, 3));
        assertThat(first.status()).as(first.raw()).isEqualTo(201);
        assertThat(first.text("day")).isEqualTo(today().toString());
        assertThat(first.json().path("sleepHours").decimalValue()).isEqualByComparingTo("7.5");
        assertThat(first.json().path("sleepQuality").asInt()).isEqualTo(4);
        assertThat(first.json().path("mood").asInt()).isEqualTo(3);
        assertThat(first.text("source")).as("typed in, never measured").isEqualTo("USER_ENTERED");

        Api.Res again = save(p, today(), api.map("mood", 5));
        assertThat(again.status()).as(again.raw()).isEqualTo(200);
        assertThat(again.json().path("mood").asInt()).isEqualTo(5);
        assertThat(empty(again.json().path("sleepHours"))).as("a value that is left out is removed").isTrue();
        assertThat(empty(again.json().path("sleepQuality"))).isTrue();
        assertThat(again.text("createdAt")).as("it is the same row").isEqualTo(first.text("createdAt"));

        assertThat(rows(p)).isEqualTo(1);
        assertThat(Database.ownerQuery("SELECT version FROM wellness_checkins WHERE user_id = ?", p.userId())).containsExactly("1");
        assertThat(Database.ownerQuery("SELECT source FROM wellness_checkins WHERE user_id = ?", p.userId())).containsExactly("USER_ENTERED");
    }

    @Test
    void theEdgesOfEveryScaleAreAccepted() {
        Account p = person();
        assertThat(save(p, today().minusDays(1), full(0, 1, 1)).status()).isEqualTo(201);
        assertThat(save(p, today().minusDays(2), full(24, 5, 5)).status()).isEqualTo(201);
        assertThat(save(p, today().minusDays(3), api.map("sleepHours", 7.25)).status()).as("one value alone is a check-in").isEqualTo(201);
        assertThat(save(p, today().minusDays(4), api.map("sleepQuality", 2)).status()).isEqualTo(201);
        assertThat(save(p, today().minusDays(5), api.map("mood", 4)).status()).isEqualTo(201);
        assertThat(rows(p)).isEqualTo(5);
    }

    @Test
    void everyValueIsCheckedAndNothingIsStoredWhenOneIsWrong() {
        Account p = person();
        // a number that is out of range, has too many digits, or a body with nothing in it: the checks of the application
        List<Object> wrongValue = List.of(
                api.map(),                                              // nothing at all
                api.map("sleepHours", 24.01), api.map("sleepHours", -0.5), api.map("sleepHours", 7.123),
                api.map("sleepQuality", 0), api.map("sleepQuality", 6), api.map("mood", 0), api.map("mood", 6),
                api.map("sleepHours", 7, "mood", 9));                   // one good value does not save a bad one
        for (Object body : wrongValue) {
            Api.Res r = save(p, today(), body);
            assertThat(r.status()).as(body + " -> " + r.raw()).isEqualTo(400);
            assertThat(r.code()).as(body.toString()).isEqualTo("VALIDATION_FAILED");
        }
        // a value of the wrong kind: text, true/false, or a fraction where a whole number is needed. It is refused while the body
        // is read (the framework's own code). Above all 2.5 must not be saved as 2: nothing is stored that the person did not type.
        List<Object> wrongKind = List.of(
                api.map("sleepHours", "abc"), api.map("sleepHours", true),
                api.map("sleepQuality", 2.5), api.map("sleepQuality", 3.0), api.map("sleepQuality", "3"), api.map("sleepQuality", true),
                api.map("mood", 4.5), api.map("mood", "happy"), api.map("mood", true), api.map("mood", java.util.List.of(3)));
        for (Object body : wrongKind) {
            Api.Res r = save(p, today(), body);
            assertThat(r.status()).as(body + " -> " + r.raw()).isEqualTo(400);
            assertThat(r.code()).as(body.toString()).isEqualTo("HTTP_400");
        }
        assertThat(rows(p)).isZero();

        Api.Res empty = save(p, today(), api.map());
        assertThat(empty.json().path("errors").toString()).as("says what is wrong").contains("at least one");
    }

    @Test
    void fieldsThatAreNotTheCallersOwnAreIgnored() {
        Account p = person();
        Account other = registerIndividual("Other");
        Api.Res r = save(p, today(), api.map("mood", 3, "userId", other.userId(), "orgId", other.orgId(), "source", "MEASURED",
                "day", "2020-01-01", "version", 99));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.text("source")).isEqualTo("USER_ENTERED");
        assertThat(r.text("day")).isEqualTo(today().toString());
        assertThat(rows(p)).isEqualTo(1);
        assertThat(rows(other)).isZero();
        assertThat(Database.ownerQuery("SELECT source || '/' || version FROM wellness_checkins WHERE user_id = ?", p.userId())).containsExactly("USER_ENTERED/0");
    }

    @Test
    void theDayMustBeANearRealDate() {
        Account p = person();
        assertThat(save(p, today().plusDays(1), api.map("mood", 3)).status()).as("a person's tomorrow may already be here").isEqualTo(201);
        Api.Res future = save(p, today().plusDays(2), api.map("mood", 3));
        assertThat(future.status()).isEqualTo(400);
        assertThat(future.json().path("errors").toString()).contains("\"day\"").contains("future");

        assertThat(save(p, today().minusDays(366), api.map("mood", 3)).status()).isEqualTo(201);
        Api.Res old = save(p, today().minusDays(367), api.map("mood", 3));
        assertThat(old.status()).isEqualTo(400);
        assertThat(old.json().path("errors").toString()).contains("\"day\"").contains("366");

        for (String notADate : new String[] {"2026-02-30", "2026-13-01", "yesterday", "20260101", "01-02-2026", "1"}) {
            Api.Res r = api.put(CHECKINS + "/" + notADate, api.map("mood", 3), p.access());
            assertThat(r.status()).as(notADate + " -> " + r.raw()).isEqualTo(400);
        }
        assertThat(rows(p)).isEqualTo(2);
    }

    // ------------------------------------------------------------------------------------ reading and deleting

    @Test
    void theListIsNewestFirstWithFiltersAndTheCommonPagingShape() {
        Account p = person();
        for (int back = 0; back < 5; back++) {
            assertThat(save(p, today().minusDays(back), full(6 + back, 1 + back % 5, 5 - back % 5)).status()).isEqualTo(201);
        }

        Api.Res page0 = api.get(CHECKINS + "?size=2&page=0", p.access());
        assertThat(page0.status()).isEqualTo(200);
        assertThat(page0.json().path("totalItems").asLong()).isEqualTo(5);
        assertThat(page0.json().path("totalPages").asInt()).isEqualTo(3);
        assertThat(page0.json().path("items").get(0).path("day").asString()).isEqualTo(today().toString());
        assertThat(page0.json().path("items").get(1).path("day").asString()).isEqualTo(today().minusDays(1).toString());
        Api.Res page2 = api.get(CHECKINS + "?size=2&page=2", p.access());
        assertThat(page2.json().path("items").size()).isEqualTo(1);
        assertThat(page2.json().path("items").get(0).path("day").asString()).isEqualTo(today().minusDays(4).toString());

        Api.Res range = api.get(CHECKINS + "?from=" + today().minusDays(3) + "&to=" + today().minusDays(1), p.access());
        assertThat(range.json().path("totalItems").asLong()).as("both ends are included").isEqualTo(3);
        for (JsonNode item : range.json().path("items")) {
            assertThat(item.path("source").asString()).isEqualTo("USER_ENTERED");
        }
        assertThat(api.get(CHECKINS + "?from=" + today() + "&to=" + today().minusDays(2), p.access()).status()).isEqualTo(400);
        assertThat(api.get(CHECKINS + "?size=1000", p.access()).json().path("size").asInt()).as("the page size is capped like every list").isEqualTo(100);
    }

    @Test
    void deletingRemovesOnlyThatDay() {
        Account p = person();
        save(p, today(), full(7, 4, 4));
        save(p, today().minusDays(1), full(6, 3, 2));

        assertThat(api.delete(CHECKINS + "/" + today(), p.access()).status()).isEqualTo(204);
        assertThat(rows(p)).isEqualTo(1);
        assertThat(api.get(CHECKINS, p.access()).json().path("items").get(0).path("day").asString()).isEqualTo(today().minusDays(1).toString());

        Api.Res gone = api.delete(CHECKINS + "/" + today(), p.access());
        assertThat(gone.status()).isEqualTo(404);
        assertThat(gone.code()).isEqualTo("NOT_FOUND");
        assertThat(api.delete(CHECKINS + "/not-a-date", p.access()).status()).isEqualTo(400);
        assertThat(rows(p)).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------ privacy

    @Test
    void checkinsAreNeverVisibleToAnotherPersonNotEvenAnAdministrator() {
        Account worker = employeeA;
        Account boss = adminA;
        // the people of this class are shared with other tests (the role matrix writes a note for every role): start clean
        for (Account a : List.of(worker, boss, hrA, adminB)) {
            Database.ownerUpdate("DELETE FROM wellness_checkins WHERE user_id = ?", a.userId());
        }
        consent(worker, true);
        consent(boss, true);
        assertThat(save(worker, today(), full(5, 2, 1)).status()).isEqualTo(201);

        assertThat(api.get(CHECKINS, boss.access()).json().path("totalItems").asLong()).as("the administrator sees none of the worker's").isZero();
        assertThat(api.get(CHECKINS, hrA.access()).json().path("totalItems").asLong()).isZero();
        assertThat(api.get(CHECKINS, adminB.access()).json().path("totalItems").asLong()).isZero();
        assertThat(api.delete(CHECKINS + "/" + today(), boss.access()).status()).as("nothing to delete of the boss's own").isEqualTo(404);

        // the same day, written by someone else, is a different row and leaves the worker's alone
        assertThat(save(boss, today(), full(8, 5, 5)).status()).isEqualTo(201);
        assertThat(api.get(CHECKINS, worker.access()).json().path("items").get(0).path("mood").asInt()).isEqualTo(1);
        assertThat(api.delete(CHECKINS + "/" + today(), boss.access()).status()).isEqualTo(204);
        assertThat(rows(worker)).as("still there").isEqualTo(1);
    }

    @Test
    void thePlatformOperatorHasNoCheckinsAndAnonymousCallersGetNothing() {
        assertThat(api.get(CHECKINS, superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.put(CHECKINS + "/" + today(), api.map("mood", 3), superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.delete(CHECKINS + "/" + today(), superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.get(CHECKINS, null).status()).isEqualTo(401);
        assertThat(api.put(CHECKINS + "/" + today(), api.map("mood", 3), null).status()).isEqualTo(401);
        assertThat(api.delete(CHECKINS + "/" + today(), null).status()).isEqualTo(401);
    }

    @Test
    void theAuditLogCountsEventsButHoldsNoValueAndNoDay() {
        Account p = person();
        save(p, today(), full(4.5, 2, 1));
        save(p, today(), full(4.5, 2, 1));
        api.delete(CHECKINS + "/" + today(), p.access());

        List<String> saved = Database.ownerQuery("SELECT details::text FROM audit_logs WHERE actor_user_id = ? AND action = 'CHECKIN_SAVED' ORDER BY id", p.userId());
        assertThat(saved).hasSize(2);
        assertThat(saved.get(0)).contains("\"created\": true");
        assertThat(saved.get(1)).contains("\"created\": false");
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE actor_user_id = ? AND action = 'CHECKIN_DELETED'", p.userId())).isEqualTo(1);
        String everything = String.join(" ", Database.ownerQuery("SELECT coalesce(details::text, '') || ' ' || coalesce(entity_id, '') FROM audit_logs WHERE actor_user_id = ? AND action LIKE 'CHECKIN%'", p.userId()));
        assertThat(everything).doesNotContain("4.5").doesNotContain(today().toString()).doesNotContain("mood").doesNotContain("sleep");
    }

    // ------------------------------------------------------------------------------------ the database is the last line

    @FunctionalInterface
    private interface Sql {
        void run(Connection c) throws SQLException;
    }

    private static String sqlState(Sql action, Account as) throws SQLException {
        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("org", as.orgId().toString(), "user", as.userId().toString()));
            try {
                action.run(c);
                return "NOT REFUSED";
            } catch (SQLException e) {
                return e.getSQLState();
            }
        }
    }

    private static void insert(Connection c, Account who, String columnsAndValues) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO wellness_checkins (org_id, user_id, day, " + columnsAndValues)) {
            ps.setObject(1, who.orgId());
            ps.setObject(2, who.userId());
            ps.executeUpdate();
        }
    }

    @Test
    void theDatabaseRefusesWhatTheApiNeverSends() throws SQLException {
        Account p = person();
        String ok = "(?, ?, current_date, 7, 3)";
        assertThat(sqlState(c -> insert(c, p, "sleep_hours, mood) VALUES " + ok), p)).as("a normal row is accepted").isEqualTo("NOT REFUSED");
        Database.ownerUpdate("DELETE FROM wellness_checkins WHERE user_id = ?", p.userId());

        // a typed-in note can never be stored as something else
        assertThat(sqlState(c -> insert(c, p, "mood, source) VALUES (?, ?, current_date, 3, 'MEASURED')"), p)).isEqualTo("23514");
        assertThat(sqlState(c -> insert(c, p, "mood, source) VALUES (?, ?, current_date, 3, 'SIMULATED')"), p)).isEqualTo("23514");
        // nothing, or something out of range, is not a note
        assertThat(sqlState(c -> insert(c, p, "mood) VALUES (?, ?, current_date, NULL)"), p)).as("empty").isEqualTo("23514");
        assertThat(sqlState(c -> insert(c, p, "sleep_hours) VALUES (?, ?, current_date, 24.01)"), p)).isEqualTo("23514");
        assertThat(sqlState(c -> insert(c, p, "sleep_hours) VALUES (?, ?, current_date, -1)"), p)).isEqualTo("23514");
        assertThat(sqlState(c -> insert(c, p, "mood) VALUES (?, ?, current_date, 6)"), p)).isEqualTo("23514");
        assertThat(sqlState(c -> insert(c, p, "mood) VALUES (?, ?, current_date, 0)"), p)).isEqualTo("23514");
        assertThat(sqlState(c -> insert(c, p, "sleep_quality) VALUES (?, ?, current_date, 6)"), p)).isEqualTo("23514");
        assertThat(rows(p)).isZero();

        // one row per person and day
        assertThat(sqlState(c -> insert(c, p, "mood) VALUES (?, ?, current_date, 3)"), p)).isEqualTo("NOT REFUSED");
        assertThat(sqlState(c -> insert(c, p, "mood) VALUES (?, ?, current_date, 4)"), p)).as("same person, same day").isEqualTo("23505");
    }

    @Test
    void rowLevelSecurityBindsEveryRowToItsPersonAndColumnsCannotBeRewritten() throws SQLException {
        Account p = person();
        Account stranger = person();
        save(p, today(), full(7, 4, 4));

        // a row cannot be created for somebody else, nor in somebody else's organisation
        assertThat(sqlState(c -> insert(c, p, "mood) VALUES (?, ?, current_date - 1, 3)"), stranger)).as("another person").isEqualTo("42501");
        // and the stranger sees and deletes nothing of p's
        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("org", stranger.orgId().toString(), "user", stranger.userId().toString()));
            assertThat(Database.count(c, "SELECT count(*) FROM wellness_checkins WHERE user_id = ?", p.userId())).isZero();
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM wellness_checkins WHERE user_id = ?")) {
                ps.setObject(1, p.userId());
                assertThat(ps.executeUpdate()).as("rows of others are invisible to a delete").isZero();
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE wellness_checkins SET mood = 1 WHERE user_id = ?")) {
                ps.setObject(1, p.userId());
                assertThat(ps.executeUpdate()).as("and to an update").isZero();
            }
        }
        // nothing at all without a person in the context
        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("org", p.orgId().toString()));
            assertThat(Database.count(c, "SELECT count(*) FROM wellness_checkins")).as("an organisation alone is not enough").isZero();
        }
        // the person, the organisation, the day and the source can never be changed; the three values can
        for (String column : new String[] {"user_id = user_id", "org_id = org_id", "day = day + 1", "source = 'USER_ENTERED'", "id = gen_random_uuid()", "created_at = now()"}) {
            assertThat(sqlState(c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE wellness_checkins SET " + column + " WHERE user_id = ?")) {
                    ps.setObject(1, p.userId());
                    ps.executeUpdate();
                }
            }, p)).as(column).isEqualTo("42501");
        }
        assertThat(sqlState(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE wellness_checkins SET mood = 2, version = version + 1, updated_at = now() WHERE user_id = ?")) {
                ps.setObject(1, p.userId());
                assertThat(ps.executeUpdate()).isEqualTo(1);
            }
        }, p)).as("the values may be changed").isEqualTo("NOT REFUSED");
        assertThat(rows(p)).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------ the description

    @Test
    void theOpenApiDescriptionStatesTheLimitsOfTheCheckin() {
        var schemas = api.get("/v3/api-docs", null).json().path("components").path("schemas");
        for (String name : new String[] {"CheckinRequest", "CheckinResponse"}) {
            assertThat(schemas.has(name)).as("schema " + name).isTrue();
        }
        var request = schemas.path("CheckinRequest").path("properties");
        assertThat(request.path("sleepHours").path("maximum").asInt()).isEqualTo(24);
        assertThat(request.path("sleepHours").path("minimum").asInt()).isZero();
        assertThat(request.path("mood").path("minimum").asInt()).isEqualTo(1);
        assertThat(request.path("mood").path("maximum").asInt()).isEqualTo(5);
        assertThat(request.path("sleepQuality").path("maximum").asInt()).isEqualTo(5);
        var required = schemas.path("CheckinRequest").path("required");
        assertThat(required.isMissingNode() || required.size() == 0).as("nothing is required by name: one of three is, and the rule is in the text").isTrue();
        String put = api.get("/v3/api-docs", null).json().path("paths").path("/api/v1/checkins/{day}").path("put").path("description").asString();
        assertThat(put).contains("USER_ENTERED").contains("not a measurement").contains("not used by the stress analysis").contains("WELLNESS_CHECKIN");
    }
}

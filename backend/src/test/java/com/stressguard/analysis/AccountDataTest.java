package com.stressguard.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The right to erase and to download own data (Phase 1). It lives in the analysis test package only because it reuses
 * that package's helpers: it makes a person with real stored rows in every table that holds personal data, including
 * an analysis result made by the (fake) engine.
 */
class AccountDataTest extends AnalysisTestBase {

    private static final String ERASURE = BASE + "/me/erasure";
    private static final String EXPORT = BASE + "/me/export";

    /** The tables that hold a person's data, with the column that names the person. */
    private static final Map<String, String> PERSON_TABLES = Map.of(
            "biometric_records", "user_id", "biometric_daily_summaries", "user_id", "stress_predictions", "user_id",
            "devices", "user_id", "consent_records", "user_id", "refresh_tokens", "user_id", "users", "id", "wellness_checkins", "user_id");

    private long rows(String table, String column, UUID person) {
        return Database.ownerCount("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", person);
    }

    private Api.Res erase(Account who, String password) {
        return api.post(ERASURE, api.map("password", password, "confirmation", "DELETE"), who.access());
    }

    /**
     * A person with a device, three consents, twelve readings, one daily summary, one analysis result and one sleep and
     * mood check-in. Daily summaries
     * are written by the retention job, so the test writes one as the database owner (the way that job would).
     */
    private Account fullPerson() {
        Account p = personWithMeasured(12);
        assertThat(analyse(p, null).status()).isEqualTo(201);
        assertThat(storedResults(p)).isEqualTo(1);
        Api.Res consent = api.put(BASE + "/consents/WELLNESS_CHECKIN", api.map("granted", true, "policyVersion", POLICY), p.access());
        assertThat(consent.status()).as(consent.raw()).isEqualTo(200);
        Api.Res checkin = api.put(BASE + "/checkins/" + java.time.LocalDate.now(java.time.ZoneOffset.UTC), api.map("sleepHours", 7.5, "sleepQuality", 4, "mood", 3), p.access());
        assertThat(checkin.status()).as(checkin.raw()).isEqualTo(201);
        assertThat(Database.ownerUpdate("INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count, heart_rate_avg) "
                + "VALUES (?, ?, current_date - 40, 'MEASURED', 5, 65)", p.orgId(), p.userId())).isEqualTo(1);
        return p;
    }

    // ------------------------------------------------------------------------------------ erasure

    @Test
    void erasingRemovesEverythingOfThePersonAndNothingOfAnyoneElse() {
        Account leaving = fullPerson();
        Account staying = fullPerson();
        long stayingBefore = PERSON_TABLES.entrySet().stream().mapToLong(e -> rows(e.getKey(), e.getValue(), staying.userId())).sum();
        for (var e : PERSON_TABLES.entrySet()) {
            assertThat(rows(e.getKey(), e.getValue(), leaving.userId())).as(e.getKey() + " before").isPositive();
        }

        Api.Res r = erase(leaving, PASSWORD);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.json().path("erased").asBoolean()).isTrue();
        assertThat(r.json().path("removed").path("biometricRecords").asLong()).isEqualTo(12);
        assertThat(r.json().path("removed").path("analysisResults").asLong()).isEqualTo(1);
        assertThat(r.json().path("removed").path("dailySummaries").asLong()).isEqualTo(1);
        assertThat(r.json().path("removed").path("checkins").asLong()).as("the sleep and mood notes go too").isEqualTo(1);
        assertThat(r.json().path("removed").path("organisationAnonymised").asBoolean()).isTrue();
        assertThat(r.json().path("stillKept").size()).as("the answer says what is NOT removed").isGreaterThanOrEqualTo(2);
        for (var e : PERSON_TABLES.entrySet()) {
            assertThat(rows(e.getKey(), e.getValue(), leaving.userId())).as(e.getKey() + " after").isZero();
        }
        assertThat(PERSON_TABLES.entrySet().stream().mapToLong(e -> rows(e.getKey(), e.getValue(), staying.userId())).sum())
                .as("the other person's rows are all still there").isEqualTo(stayingBefore);
        assertThat(api.post("/api/v1/auth/login", api.map("email", leaving.email(), "password", PASSWORD), null).status())
                .as("the erased person can no longer sign in").isEqualTo(401);
        assertThat(api.get("/api/v1/auth/me", leaving.access()).status())
                .as("the old access token is useless once the account is gone").isEqualTo(401);
    }

    @Test
    void theOrganisationOfAPersonWhoLeavesAloneIsAnonymised() {
        Account p = registerIndividual("Name That Must Vanish");
        String before = Database.ownerQuery("SELECT name FROM organizations WHERE id = ?", p.orgId()).get(0);
        assertThat(before).contains("Name That Must Vanish");

        assertThat(erase(p, PASSWORD).status()).isEqualTo(200);

        assertThat(Database.ownerQuery("SELECT name FROM organizations WHERE id = ?", p.orgId())).containsExactly("Erased account");
        assertThat(Database.ownerQuery("SELECT status FROM organizations WHERE id = ?", p.orgId())).containsExactly("SUSPENDED");
        assertThat(Database.ownerQuery("SELECT slug FROM organizations WHERE id = ?", p.orgId()).get(0)).startsWith("erased-");
    }

    @Test
    void theEmailIsFreeAgainAndTheSecondCallIsHarmless() {
        Account p = registerIndividual("Again");
        assertThat(erase(p, PASSWORD).status()).isEqualTo(200);

        // the token is dead, so the second call is refused before anything runs
        assertThat(erase(p, PASSWORD).status()).isEqualTo(401);

        Api.Res again = api.post("/api/v1/auth/register", api.map("accountType", "INDIVIDUAL", "displayName", "Again", "email", p.email(),
                "password", PASSWORD), null);
        assertThat(again.status()).as("the same e-mail can register anew: " + again.raw()).isEqualTo(201);
    }

    @Test
    void aWrongPasswordErasesNothingAndCountsTowardsTheLock() {
        Account p = fullPerson();

        Api.Res wrong = erase(p, "Definitely-Not-The-Password-1");
        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.code()).isEqualTo("WRONG_PASSWORD");
        assertThat(rows("users", "id", p.userId())).isEqualTo(1);
        assertThat(rows("biometric_records", "user_id", p.userId())).isEqualTo(12);

        for (int i = 0; i < 4; i++) {
            erase(p, "Definitely-Not-The-Password-1");
        }
        Api.Res locked = erase(p, PASSWORD);
        assertThat(locked.status()).as("after five wrong answers even the right password waits: " + locked.raw()).isEqualTo(429);
        assertThat(rows("users", "id", p.userId())).as("still there").isEqualTo(1);
    }

    @Test
    void theConfirmationWordIsRequired() {
        Account p = registerIndividual("Typo");
        for (String word : new String[] {"delete", "Delete", "YES", "", " DELETE"}) {
            Api.Res r = api.post(ERASURE, api.map("password", PASSWORD, "confirmation", word), p.access());
            assertThat(r.status()).as("confirmation '" + word + "' " + r.raw()).isEqualTo(400);
        }
        assertThat(api.post(ERASURE, api.map("password", PASSWORD), p.access()).status()).isEqualTo(400);
        assertThat(rows("users", "id", p.userId())).isEqualTo(1);
    }

    @Test
    void thePlatformOperatorCannotBeErased() {
        Account op = platformAdmin();
        Api.Res r = erase(op, PLATFORM_ADMIN_PASSWORD);
        assertThat(r.status()).as("the role has no permission for it: " + r.raw()).isEqualTo(403);
        assertThat(rows("users", "id", op.userId())).isEqualTo(1);
    }

    @Test
    void theOnlyAdminOfACompanyWithOtherPeopleMustHandOverFirst() {
        Account admin = registerCompany("Handover Co");
        Account worker = addPerson(admin, com.stressguard.shared.security.Role.EMPLOYEE, null, null);

        Api.Res r = erase(admin, PASSWORD);
        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("LAST_ADMIN");
        assertThat(rows("users", "id", admin.userId())).as("nothing was removed").isEqualTo(1);

        // an employee may leave: the company and the admin stay
        assertThat(erase(worker, PASSWORD).status()).isEqualTo(200);
        assertThat(rows("users", "id", worker.userId())).isZero();
        assertThat(rows("users", "id", admin.userId())).isEqualTo(1);
        assertThat(Database.ownerQuery("SELECT name FROM organizations WHERE id = ?", admin.orgId()).get(0))
                .as("the company is NOT anonymised while it still has people").startsWith("Handover Co");

        // now the admin is alone and may leave
        Api.Res last = erase(admin, PASSWORD);
        assertThat(last.status()).as(last.raw()).isEqualTo(200);
        assertThat(last.json().path("removed").path("organisationAnonymised").asBoolean()).isTrue();
    }

    @Test
    void erasingWritesAnAuditEntryWithCountsOnly() {
        Account p = fullPerson();
        assertThat(erase(p, PASSWORD).status()).isEqualTo(200);

        List<String> details = Database.ownerQuery("SELECT details::text FROM audit_logs WHERE action = 'ACCOUNT_ERASED' AND entity_id = ?", p.userId().toString());
        assertThat(details).hasSize(1);
        assertThat(details.get(0)).contains("biometricRecords").doesNotContain(p.email()).doesNotContain("heartRate");
        assertThat(rows("audit_logs", "actor_user_id", p.userId())).as("the log of earlier actions is kept").isPositive();
    }

    // ------------------------------------------------------------------------------------ the database is the last line

    @Test
    void theApplicationRoleStillCannotDeletePeopleDevicesOrConsentsDirectly() throws SQLException {
        Account p = fullPerson();
        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("org", p.orgId().toString(), "user", p.userId().toString()));
            for (String table : List.of("users", "devices", "consent_records")) {
                String column = table.equals("users") ? "id" : "user_id";
                try (var s = c.createStatement()) {
                    s.execute("DELETE FROM " + table + " WHERE " + column + " = '" + p.userId() + "'");
                    // a policy hides rows instead of failing: then nothing may have been deleted
                } catch (SQLException expected) {
                    assertThat(expected.getSQLState()).as(table).isIn("42501", "23503");
                }
            }
        }
        assertThat(rows("users", "id", p.userId())).isEqualTo(1);
        assertThat(rows("devices", "user_id", p.userId())).isPositive();
        assertThat(rows("consent_records", "user_id", p.userId())).isPositive();
    }

    @Test
    void theErasureFunctionRefusesToErasePeopleOtherThanTheCaller() throws SQLException {
        Account victim = fullPerson();
        Account attacker = fullPerson();
        try (Connection c = Database.app()) {
            // the caller is a signed-in person of ANOTHER organisation: the function must refuse
            Database.asContext(c, Map.of("org", attacker.orgId().toString(), "user", attacker.userId().toString()));
            assertThat(refusedWith(c, victim.userId())).isEqualTo("42501");
            // even with the victim's own organisation in the context, but the attacker as person
            Database.asContext(c, Map.of("org", victim.orgId().toString(), "user", attacker.userId().toString()));
            assertThat(refusedWith(c, victim.userId())).isEqualTo("42501");
            // no person in the context at all
            Database.asContext(c, Map.of("org", victim.orgId().toString()));
            assertThat(refusedWith(c, victim.userId())).isEqualTo("42501");
        }
        assertThat(rows("users", "id", victim.userId())).isEqualTo(1);
        assertThat(rows("biometric_records", "user_id", victim.userId())).isEqualTo(12);
    }

    private static String refusedWith(Connection c, UUID person) throws SQLException {
        try (var ps = c.prepareStatement("SELECT erase_person(?)")) {
            ps.setObject(1, person);
            ps.execute();
            return "NOT REFUSED";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    @Test
    void theConsentLogCanStillNotBeChangedByAnyoneEvenWhileErasing() throws SQLException {
        Account p = fullPerson();
        // the owner (a superuser in the test database) may not update or delete consents outside an erasure either
        for (String sql : List.of("UPDATE consent_records SET granted = NOT granted WHERE user_id = ?", "DELETE FROM consent_records WHERE user_id = ?")) {
            try (Connection c = Database.owner(); var ps = c.prepareStatement(sql)) {
                ps.setObject(1, p.userId());
                try {
                    ps.executeUpdate();
                    throw new AssertionError("allowed: " + sql);
                } catch (SQLException expected) {
                    assertThat(expected.getSQLState()).isEqualTo("42501");
                }
            }
        }
        assertThat(rows("consent_records", "user_id", p.userId())).isPositive();
    }

    // ------------------------------------------------------------------------------------ export

    @Test
    void theExportHoldsTheCallersOwnDataAndNoSecrets() {
        Account p = fullPerson();
        Account other = fullPerson();

        Api.Res r = api.get(EXPORT, p.access());

        assertThat(r.status()).as(r.raw().substring(0, Math.min(300, r.raw().length()))).isEqualTo(200);
        assertThat(r.header("Content-Disposition")).startsWith("attachment; filename=\"stressguard-my-data-");
        assertThat(r.header("Cache-Control")).contains("no-store");
        JsonNode doc = r.json();
        assertThat(doc.path("exportVersion").asInt()).isEqualTo(1);
        assertThat(doc.path("account").path("email").asString()).isEqualTo(p.email());
        assertThat(doc.path("biometricRecords").size()).isEqualTo(12);
        assertThat(doc.path("dailySummaries").size()).isEqualTo(1);
        assertThat(doc.path("analysisResults").size()).isEqualTo(1);
        assertThat(doc.path("devices").size()).isEqualTo(1);
        assertThat(doc.path("consents").size()).isEqualTo(3);
        assertThat(doc.path("checkins").size()).as("the sleep and mood notes are in the download").isEqualTo(1);
        assertThat(doc.path("checkins").get(0).path("source").asString()).isEqualTo("USER_ENTERED");
        assertThat(doc.path("checkins").get(0).path("mood").asInt()).isEqualTo(3);
        assertThat(doc.path("about").asString()).contains("checkins");
        assertThat(doc.path("accountEvents").size()).isPositive();
        assertThat(doc.path("organisation").path("id").asString()).isEqualTo(p.orgId().toString());
        assertThat(r.raw()).as("never somebody else's data").doesNotContain(other.email()).doesNotContain(other.userId().toString());
        assertThat(r.raw()).as("never the password hash").doesNotContain("password_hash").doesNotContain("$argon2").doesNotContain("$2a$");
        assertThat(doc.path("account").has("password_hash")).isFalse();
    }

    @Test
    void theExportOfANewPersonIsSmallButValid() {
        Account p = registerIndividual("Empty Export");
        Api.Res r = api.get(EXPORT, p.access());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("biometricRecords").size()).isZero();
        assertThat(r.json().path("devices").isArray()).isTrue();
        assertThat(r.json().path("account").path("email").asString()).isEqualTo(p.email());
    }

    @Test
    void theExportIsAuditedWithCountsOnly() {
        Account p = fullPerson();
        assertThat(api.get(EXPORT, p.access()).status()).isEqualTo(200);

        List<String> events = Database.ownerQuery("SELECT details::text FROM audit_logs WHERE action = 'DATA_EXPORTED' AND actor_user_id = ?", p.userId());
        assertThat(events).hasSize(1);
        assertThat(events.get(0)).contains("\"complete\"").contains("biometricRecords").doesNotContain(p.email());
    }

    @Test
    void exportAndErasureNeedASignInAndAreNotForEveryRole() {
        assertThat(api.get(EXPORT, null).status()).isEqualTo(401);
        assertThat(api.post(ERASURE, api.map("password", "x", "confirmation", "DELETE"), null).status()).isEqualTo(401);
        assertThat(api.get(EXPORT, superAdmin.access()).status()).as("the platform operator has no personal readings to export").isEqualTo(403);
    }
}

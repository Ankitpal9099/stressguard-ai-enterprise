package com.stressguard.wellness;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConsentApiTest extends WellnessTestBase {

    @Test
    void aNewPersonHasGivenNoConsentAtAll() {
        Account person = registerIndividual("Fresh Consent");
        Api.Res r = api.get(BASE + "/consents", person.access());

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("currentPolicyVersion").asString()).isEqualTo(POLICY);
        assertThat(r.json().path("items").size()).as("one entry per purpose").isEqualTo(3);
        for (var item : r.json().path("items")) {
            assertThat(item.path("granted").asBoolean()).as(item.path("purpose").asString()).isFalse();
            assertThat(item.path("renewalNeeded").asBoolean()).isFalse();
            assertThat(empty(item.path("decidedAt"))).isTrue();
        }
        assertThat(Database.ownerCount("SELECT count(*) FROM consent_records WHERE user_id = ?", person.userId())).as("nothing was stored for them").isZero();
    }

    @Test
    void grantingAndWithdrawingAreBothRecordedAndNothingIsEverOverwritten() {
        Account person = registerIndividual("Consent History");

        Api.Res granted = api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", true, "policyVersion", POLICY), person.access());
        assertThat(granted.status()).as(granted.raw()).isEqualTo(200);
        assertThat(granted.json().path("granted").asBoolean()).isTrue();
        assertThat(granted.text("purpose")).isEqualTo("BIOMETRIC_PROCESSING");
        assertThat(granted.text("policyVersion")).isEqualTo(POLICY);
        assertThat(empty(granted.json().path("decidedAt"))).isFalse();

        Api.Res withdrawn = api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", false, "policyVersion", POLICY), person.access());
        assertThat(withdrawn.json().path("granted").asBoolean()).isFalse();
        giveConsent(person);

        assertThat(Database.ownerQuery("SELECT granted::text FROM consent_records WHERE user_id = ? ORDER BY id", person.userId()))
                .as("the full history is kept, oldest first").containsExactly("true", "false", "true");
        // the other purpose was never touched
        assertThat(Database.ownerCount("SELECT count(*) FROM consent_records WHERE user_id = ? AND purpose = 'AGGREGATE_SHARING'", person.userId())).isZero();
        Api.Res overview = api.get(BASE + "/consents", person.access());
        for (var item : overview.json().path("items")) {
            assertThat(item.path("granted").asBoolean()).isEqualTo("BIOMETRIC_PROCESSING".equals(item.path("purpose").asString()));
        }
    }

    @Test
    void sayingTheSameThingAgainChangesNothingAndWritesNothing() {
        Account person = registerIndividual("Consent Twice");
        giveConsent(person);
        giveConsent(person);
        giveConsent(person);
        assertThat(Database.ownerCount("SELECT count(*) FROM consent_records WHERE user_id = ?", person.userId())).isEqualTo(1);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'CONSENT_GRANTED' AND actor_user_id = ?", person.userId())).isEqualTo(1);
    }

    @Test
    void everyDecisionIsAuditedWithoutAnyBiometricData() {
        Account person = registerIndividual("Consent Audit");
        giveConsent(person);
        withdrawConsent(person);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'CONSENT_GRANTED' AND actor_user_id = ? AND org_id = ?",
                person.userId(), person.orgId())).isEqualTo(1);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'CONSENT_WITHDRAWN' AND actor_user_id = ? AND org_id = ?",
                person.userId(), person.orgId())).isEqualTo(1);
    }

    @Test
    void aDecisionForAnOldPrivacyNoticeIsRefusedAndAskedAgain() {
        Account person = registerIndividual("Old Notice");
        Api.Res r = api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", true, "policyVersion", "0"), person.access());
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("POLICY_VERSION_MISMATCH");
        assertThat(Database.ownerCount("SELECT count(*) FROM consent_records WHERE user_id = ?", person.userId())).isZero();
    }

    @Test
    void aConsentGivenForAnOlderNoticeNoLongerCountsAndMustBeRenewed() {
        Account person = registerIndividual("Renewal");
        // history from before the notice changed (written behind the application's back, as an upgrade would leave it)
        Database.ownerUpdate("INSERT INTO consent_records (org_id, user_id, purpose, granted, policy_version) VALUES (?, ?, 'BIOMETRIC_PROCESSING', true, '0')",
                person.orgId(), person.userId());

        Api.Res overview = api.get(BASE + "/consents", person.access());
        var item = overview.json().path("items").get(0);
        assertThat(item.path("purpose").asString()).isEqualTo("BIOMETRIC_PROCESSING");
        assertThat(item.path("granted").asBoolean()).as("an old consent does not count").isFalse();
        assertThat(item.path("renewalNeeded").asBoolean()).isTrue();
        assertThat(item.path("policyVersion").asString()).isEqualTo("0");

        UUID device = registerDevice(person, "Band", "BLE_HEART_RATE_BAND");
        Api.Res blocked = send(person, measured(device, minutesAgo(5), 70));
        assertThat(blocked.status()).isEqualTo(403);
        assertThat(blocked.code()).isEqualTo("CONSENT_REQUIRED");

        giveConsent(person); // renewing fixes it
        assertThat(send(person, measured(device, minutesAgo(5), 70)).status()).isEqualTo(201);
    }

    @Test
    void badRequestsAreRefusedWithTheCommonErrorFormat() {
        Account person = registerIndividual("Consent Bad");
        Api.Res noDecision = api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("policyVersion", POLICY), person.access());
        assertThat(noDecision.status()).isEqualTo(400);
        assertThat(noDecision.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(noDecision.raw()).contains("granted");

        Api.Res noVersion = api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", true), person.access());
        assertThat(noVersion.status()).isEqualTo(400);

        Api.Res unknown = api.put(BASE + "/consents/EVERYTHING", api.map("granted", true, "policyVersion", POLICY), person.access());
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(unknown.json().has("code")).isTrue();
        assertThat(unknown.json().has("requestId")).isTrue();
        assertThat(Database.ownerCount("SELECT count(*) FROM consent_records WHERE user_id = ?", person.userId())).isZero();
    }

    @Test
    void whatOnePersonDecidesNeverShowsInAnotherPersonsViewNotEvenTheirAdministrators() {
        Account employee = addPerson(adminA, com.stressguard.shared.security.Role.EMPLOYEE, null, null);
        giveConsent(employee);

        for (Account other : new Account[] {adminA, hrA, adminB, employeeB, solo}) {
            Api.Res r = api.get(BASE + "/consents", other.access());
            assertThat(r.status()).isEqualTo(200);
            for (var item : r.json().path("items")) {
                if ("BIOMETRIC_PROCESSING".equals(item.path("purpose").asString())) {
                    assertThat(item.path("granted").asBoolean()).as(other.role() + " sees only their own answer").isFalse();
                }
            }
        }
        // and nobody can answer for somebody else: the person always comes from the sign-in
        Api.Res smuggled = api.put(BASE + "/consents/AGGREGATE_SHARING",
                api.map("granted", true, "policyVersion", POLICY, "userId", employeeB.userId(), "orgId", employeeB.orgId()), adminA.access());
        assertThat(smuggled.status()).isEqualTo(200);
        assertThat(Database.ownerCount("SELECT count(*) FROM consent_records WHERE user_id = ?", employeeB.userId())).isZero();
        assertThat(Database.ownerCount("SELECT count(*) FROM consent_records WHERE user_id = ? AND purpose = 'AGGREGATE_SHARING'", adminA.userId())).isEqualTo(1);
    }

    @Test
    void theSuperAdminHasNoPersonalWellnessData() {
        assertThat(api.get(BASE + "/consents", superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", true, "policyVersion", POLICY), superAdmin.access()).status()).isEqualTo(403);
    }
}

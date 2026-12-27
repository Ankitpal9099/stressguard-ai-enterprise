package com.stressguard.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.FakeEngine;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * A person's analysis results are as private as their heart rate: not an administrator of their own company, not HR, not a
 * manager, not the platform's Super Admin, and not another company. Two companies with people in every role (TwoCompanyTest).
 */
class AnalysisIsolationTest extends AnalysisTestBase {

    @Test
    void colleaguesAdministratorsAndOtherCompaniesNeverSeeOrDeleteAPersonsResults() {
        Account worker = addPerson(adminA, com.stressguard.shared.security.Role.EMPLOYEE, null, null);
        giveConsent(worker);
        giveAnalysisConsent(worker);
        UUID band = registerDevice(worker, "Band", "BLE_HEART_RATE_BAND");
        sendAll(worker, java.util.List.of(measured(band, minutesAgo(2), 71), measured(band, minutesAgo(3), 72)));
        Api.Res made = analyse(worker, null);
        assertThat(made.status()).isEqualTo(201);
        String id = made.text("predictionId");

        for (Account other : new Account[] {adminA, hrA, branchManagerA, adminB, employeeB, solo}) {
            Api.Res list = api.get(BASE + "/predictions?size=100", other.access());
            assertThat(list.status()).as(other.role() + " lists").isEqualTo(200);
            assertThat(list.raw()).as(other.role() + " must not see it").doesNotContain(id);
            assertThat(list.json().path("totalItems").asInt()).as("" + other.role()).isZero();
        }
        for (Account other : new Account[] {adminA, hrA, branchManagerA, adminB, employeeB, solo}) {
            Api.Res delete = api.delete(BASE + "/predictions", other.access());
            assertThat(delete.status()).as(other.role() + " deletes").isEqualTo(200);
            assertThat(delete.json().path("deleted").asInt()).as(other.role() + " deletes only their own: none").isZero();
        }
        assertThat(storedResults(worker)).as("still there").isEqualTo(1);

        // the Super Admin has no wellness permission at all
        assertThat(api.get(BASE + "/predictions", superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.delete(BASE + "/predictions", superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.post(BASE + "/analyses", null, superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.get(BASE + "/predictions", null).status()).isEqualTo(401);
    }

    @Test
    void thePersonIsNeverTakenFromTheRequest() {
        Account worker = addPerson(adminA, com.stressguard.shared.security.Role.EMPLOYEE, null, null);
        giveConsent(worker);
        giveAnalysisConsent(worker);
        UUID band = registerDevice(worker, "Band", "BLE_HEART_RATE_BAND");
        sendAll(worker, java.util.List.of(measured(band, minutesAgo(2), 71)));
        long before = Database.ownerCount("SELECT count(*) FROM stress_predictions WHERE user_id = ?", employeeB.userId());

        // naming somebody else in the body, in a parameter or in a header changes nothing
        Api.Res viaBody = analyse(worker, api.map("userId", employeeB.userId(), "orgId", employeeB.orgId()));
        Api.Res viaParams = api.send(org.springframework.http.HttpMethod.POST,
                BASE + "/analyses?userId=" + employeeB.userId() + "&orgId=" + employeeB.orgId(), null, worker.access(),
                "X-User-Id", employeeB.userId().toString(), "X-Org-Id", employeeB.orgId().toString());
        assertThat(viaBody.status()).isEqualTo(201);
        assertThat(viaParams.status()).isEqualTo(201);

        assertThat(Database.ownerCount("SELECT count(*) FROM stress_predictions WHERE user_id = ?", employeeB.userId())).isEqualTo(before);
        assertThat(Database.ownerCount("SELECT count(*) FROM stress_predictions WHERE user_id = ? AND org_id = ?", worker.userId(), worker.orgId())).isGreaterThanOrEqualTo(2);
        assertThat(FakeEngine.calls()).allSatisfy(call -> assertThat(call.body() + call.headers()).doesNotContain(employeeB.userId().toString()));

        // asking to list somebody else's results by parameter changes nothing either
        Api.Res listed = api.get(BASE + "/predictions?userId=" + worker.userId() + "&size=100", employeeB.access());
        assertThat(listed.json().path("totalItems").asInt()).isZero();
    }
}

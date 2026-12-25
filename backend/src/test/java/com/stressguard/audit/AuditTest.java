package com.stressguard.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.Role;
import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AuditTest extends IntegrationTest {

    private List<String> actions(Account admin) {
        Api.Res r = api.get("/api/v1/audit-logs?size=100", admin.access());
        assertThat(r.status()).isEqualTo(200);
        List<String> out = new ArrayList<>();
        r.json().path("items").forEach(i -> out.add(i.path("action").asString()));
        return out;
    }

    @Test
    void importantActionsAreRecordedWithWhoDidWhat() {
        Account admin = registerCompany("Audit Co");
        Api.Res b =api.post("/api/v1/branches", api.map("name", "Audited"), admin.access());
        Account person = addPerson(admin, Role.EMPLOYEE, null, null);
        api.put("/api/v1/users/" + person.userId() + "/role", api.map("role", "HR_MANAGER"), admin.access());
        api.post("/api/v1/users/" + person.userId() + "/suspend", null, admin.access());
        api.delete("/api/v1/branches/" + b.text("id"), admin.access());

        List<String> actions = actions(admin);
        assertThat(actions).contains("REGISTERED", "LOGIN_SUCCESS", "BRANCH_CREATED", "USER_INVITED", "USER_ACTIVATED",
                "USER_ROLE_CHANGED", "USER_SUSPENDED", "BRANCH_DELETED");

        Api.Res roleEvents = api.get("/api/v1/audit-logs?action=USER_ROLE_CHANGED", admin.access());
        assertThat(roleEvents.json().path("items").size()).isEqualTo(1);
        var event = roleEvents.json().path("items").get(0);
        assertThat(event.path("actorUserId").asString()).isEqualTo(admin.userId().toString());
        assertThat(event.path("entityId").asString()).isEqualTo(person.userId().toString());
        assertThat(event.path("outcome").asString()).isEqualTo("SUCCESS");
        assertThat(event.path("details").path("from").asString()).isEqualTo("EMPLOYEE");
        assertThat(event.path("details").path("to").asString()).isEqualTo("HR_MANAGER");
    }

    @Test
    void theAuditLogNeverContainsPasswordsOrTokens() {
        Account admin = registerCompany("Clean Audit Co");
        api.post("/api/v1/auth/login", api.map("email", admin.email(), "password", "Wrong-Password-1"), null);
        api.post("/api/v1/auth/change-password", api.map("currentPassword", PASSWORD, "newPassword", "Another-Long-Password-22"), admin.access());
        String all = String.join("\n", Database.ownerQuery("SELECT coalesce(details::text, '') || coalesce(entity_id, '') || coalesce(user_agent, '') FROM audit_logs WHERE org_id = ?", admin.orgId()));
        assertThat(all).doesNotContain(PASSWORD).doesNotContain("Wrong-Password-1").doesNotContain("Another-Long-Password-22")
                .doesNotContain(admin.access()).doesNotContain(admin.refresh()).doesNotContain("$argon2");
    }

    @Test
    void failedLoginsAreRecordedWithoutSayingWhetherTheEmailExists() {
        Account a = registerIndividual("Failed Login");
        api.post("/api/v1/auth/login", api.map("email", a.email(), "password", "Wrong-Password-1"), null);
        long forExisting = Database.ownerCount("SELECT count(*) FROM audit_logs WHERE actor_user_id = ? AND action = 'LOGIN_FAILED' AND outcome = 'FAILURE'", a.userId());
        assertThat(forExisting).isEqualTo(1);

        long before = Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'LOGIN_FAILED' AND org_id IS NULL");
        api.post("/api/v1/auth/login", api.map("email", uniqueEmail("ghost"), "password", "Wrong-Password-1"), null);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'LOGIN_FAILED' AND org_id IS NULL")).isEqualTo(before + 1);
        // the e-mail typed by the person is not written to the log of an unknown account
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE details::text LIKE '%ghost-%'")).isZero();
    }

    @Test
    void aFailureThatRollsBackTheRequestStillLeavesItsAuditTrace() {
        Account admin = registerCompany("Rollback Audit Co");
        // wrong current password: the request fails with 400 but the failed attempt must be on record
        api.post("/api/v1/auth/change-password", api.map("currentPassword", "Nope-Nope-Nope-1", "newPassword", "Another-Long-Password-22"), admin.access());
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE actor_user_id = ? AND action = 'LOGIN_FAILED' AND details->>'reason' = 'BAD_CURRENT_PASSWORD'",
                admin.userId())).isEqualTo(1);
    }

    @Test
    void aDeniedRequestIsAuditedWithTheCallersOrganisation() {
        Account admin = registerCompany("Denied Audit Co");
        Account employee = addPerson(admin, Role.EMPLOYEE, null, null);
        assertThat(api.get("/api/v1/users", employee.access()).status()).isEqualTo(403);

        long denied = Database.ownerCount("SELECT count(*) FROM audit_logs WHERE org_id = ? AND actor_user_id = ? AND action = 'ACCESS_DENIED' AND outcome = 'FAILURE'",
                admin.orgId(), employee.userId());
        assertThat(denied).isEqualTo(1);
        assertThat(actions(admin)).contains("ACCESS_DENIED");
    }

    @Test
    void auditLogsCanBeFilteredAndPaged() {
        Account admin = registerCompany("Paging Audit Co");
        for (int i = 0; i < 3; i++) {
            createBranch(admin, "Page");
        }
        Api.Res filtered = api.get("/api/v1/audit-logs?action=BRANCH_CREATED&size=2", admin.access());
        assertThat(filtered.json().path("items").size()).isEqualTo(2);
        assertThat(filtered.json().path("totalItems").asLong()).isEqualTo(3);
        assertThat(filtered.json().path("totalPages").asInt()).isEqualTo(2);

        Api.Res future = api.get("/api/v1/audit-logs?from=2999-01-01T00:00:00Z", admin.access());
        assertThat(future.json().path("items").size()).isZero();
        Api.Res newestFirst = api.get("/api/v1/audit-logs?size=100", admin.access());
        String first = newestFirst.json().path("items").get(0).path("createdAt").asString();
        String last = newestFirst.json().path("items").get(newestFirst.json().path("items").size() - 1).path("createdAt").asString();
        assertThat(first.compareTo(last)).as("newest first").isGreaterThanOrEqualTo(0);
    }

    @Test
    void thereIsNoApiToChangeOrDeleteAuditRecords() {
        Account admin = registerCompany("Immutable Audit Co");
        assertThat(api.delete("/api/v1/audit-logs", admin.access()).status()).isIn(404, 405);
        assertThat(api.put("/api/v1/audit-logs/1", api.map("action", "x"), admin.access()).status()).isIn(404, 405);
        assertThat(api.post("/api/v1/audit-logs", api.map("action", "FORGED"), admin.access()).status()).isIn(404, 405);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'FORGED'")).isZero();
    }
}

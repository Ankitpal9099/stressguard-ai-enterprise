package com.stressguard;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.TwoCompanyTest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * THE tenant-isolation test. Company Alpha's administrator attacks company Beta through EVERY endpoint of the API,
 * using Beta's real ids. A second test lists the endpoints from the running application and fails if one of them
 * is missing from this catalogue, so a new endpoint cannot ship without an isolation probe.
 */
class TenantIsolationTest extends TwoCompanyTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private static final String BASE = "/api/v1";

    /** Endpoints that carry no tenant data and are open (or only about the caller): no id of another tenant can be put in. */
    private static final Set<String> PUBLIC_OR_SELF = Set.of(
            "POST /api/v1/auth/register", "POST /api/v1/auth/login", "POST /api/v1/auth/refresh", "POST /api/v1/auth/logout",
            "POST /api/v1/auth/activate", "POST /api/v1/auth/change-password", "GET /api/v1/auth/me");

    private UUID deviceB;

    /** A device of Beta's employee, created once (and used with a consent and a record, so there is something to steal). */
    private UUID betaDevice() {
        if (deviceB == null) {
            String t = employeeB.access();
            assertThat(api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", true, "policyVersion", "1"), t).status()).isEqualTo(200);
            Api.Res device = api.post(BASE + "/devices", api.map("name", "Beta band", "deviceType", "BLE_HEART_RATE_BAND"), t);
            assertThat(device.status()).as(device.raw()).isEqualTo(201);
            deviceB = UUID.fromString(device.text("id"));
            String at = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES).minusSeconds(600).toString();
            Api.Res sent = api.post(BASE + "/biometrics", api.map("records", java.util.List.of(api.map("recordedAt", at, "source", "MEASURED",
                    "deviceId", deviceB, "heartRateBpm", 77, "qualityScore", 0.9))), t);
            assertThat(sent.status()).as(sent.raw()).isEqualTo(201);
        }
        return deviceB;
    }

    private Map<String, Supplier<Api.Res>> attacksOnBeta() {
        String a = adminA.access();
        Map<String, Supplier<Api.Res>> m = new LinkedHashMap<>();
        UUID userB = employeeB.userId();
        UUID devB = betaDevice();

        m.put("GET /api/v1/branches/{id}", () -> api.get(BASE + "/branches/" + branchB, a));
        m.put("PUT /api/v1/branches/{id}", () -> api.put(BASE + "/branches/" + branchB, api.map("name", "Hijacked", "active", false), a));
        m.put("DELETE /api/v1/branches/{id}", () -> api.delete(BASE + "/branches/" + branchB, a));

        m.put("GET /api/v1/departments/{id}", () -> api.get(BASE + "/departments/" + departmentB, a));
        m.put("PUT /api/v1/departments/{id}", () -> api.put(BASE + "/departments/" + departmentB, api.map("name", "Hijacked", "active", false), a));
        m.put("DELETE /api/v1/departments/{id}", () -> api.delete(BASE + "/departments/" + departmentB, a));

        m.put("GET /api/v1/users/{id}", () -> api.get(BASE + "/users/" + userB, a));
        m.put("PUT /api/v1/users/{id}", () -> api.put(BASE + "/users/" + userB, api.map("displayName", "Hijacked"), a));
        m.put("PUT /api/v1/users/{id}/role", () -> api.put(BASE + "/users/" + userB + "/role", api.map("role", "HR_MANAGER"), a));
        m.put("POST /api/v1/users/{id}/suspend", () -> api.post(BASE + "/users/" + userB + "/suspend", null, a));
        m.put("POST /api/v1/users/{id}/reactivate", () -> api.post(BASE + "/users/" + userB + "/reactivate", null, a));

        m.put("GET /api/v1/devices/{id}", () -> api.get(BASE + "/devices/" + devB, a));
        m.put("PUT /api/v1/devices/{id}", () -> api.put(BASE + "/devices/" + devB, api.map("name", "Hijacked"), a));
        m.put("POST /api/v1/devices/{id}/revoke", () -> api.post(BASE + "/devices/" + devB + "/revoke", null, a));
        return m;
    }

    @Test
    void everyIdBasedEndpointAnswersExactlyLikeForAnIdThatDoesNotExist() {
        for (var attack : attacksOnBeta().entrySet()) {
            Api.Res res = attack.getValue().get();
            assertThat(res.status()).as(attack.getKey() + " with an id of another organisation: " + res.raw()).isEqualTo(404);
            assertThat(res.code()).as(attack.getKey()).isEqualTo("NOT_FOUND");
            // the answer must not even hint that the row exists elsewhere
            assertThat(res.raw()).as(attack.getKey()).doesNotContain("Beta");
        }
        // and nothing of Beta was changed
        assertThat(Database.ownerQuery("SELECT name FROM branches WHERE id = ?", branchB).get(0)).startsWith("Beta Harbour");
        assertThat(Database.ownerQuery("SELECT name FROM departments WHERE id = ?", departmentB).get(0)).startsWith("Beta Ops");
        assertThat(Database.ownerQuery("SELECT display_name || '/' || role_code || '/' || status FROM users WHERE id = ?", employeeB.userId()).get(0))
                .doesNotContain("Hijacked").endsWith("/EMPLOYEE/ACTIVE");
        assertThat(api.get("/api/v1/auth/me", employeeB.access()).status()).as("Beta's person still works").isEqualTo(200);
        assertThat(Database.ownerQuery("SELECT name || '/' || status FROM devices WHERE id = ?", betaDevice()).get(0)).isEqualTo("Beta band/ACTIVE");
    }

    @Test
    void theOwnDataEndpointsNeverShowOrAcceptAnotherOrganisationsData() {
        UUID devB = betaDevice();
        String a = adminA.access();

        for (String path : new String[] {"/devices?size=100", "/consents", "/biometrics?size=100", "/biometrics/daily?size=100", "/predictions?size=100", "/checkins?size=100",
                "/biometrics?deviceId=" + devB, "/devices?type=BLE_HEART_RATE_BAND"}) {
            Api.Res r = api.get(BASE + path, a);
            assertThat(r.status()).as(path).isEqualTo(200);
            assertThat(r.raw()).as(path).doesNotContain(devB.toString()).doesNotContain("Beta band");
        }
        assertThat(api.get(BASE + "/biometrics?deviceId=" + devB, a).json().path("totalItems").asInt()).isZero();

        // sending data "from" Beta's device is refused as "not yours", exactly like a made-up device
        String at = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES).minusSeconds(1200).toString();
        assertThat(api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", true, "policyVersion", "1"), a).status()).isEqualTo(200);
        Api.Res stolen = api.post(BASE + "/biometrics", api.map("records", java.util.List.of(api.map("recordedAt", at, "source", "MEASURED",
                "deviceId", devB, "heartRateBpm", 70, "qualityScore", 0.9))), a);
        Api.Res made = api.post(BASE + "/biometrics", api.map("records", java.util.List.of(api.map("recordedAt", at, "source", "MEASURED",
                "deviceId", UUID.randomUUID(), "heartRateBpm", 70, "qualityScore", 0.9))), a);
        assertThat(stolen.status()).isEqualTo(400);
        assertThat(stolen.raw()).contains("not one of your devices");
        assertThat(made.status()).isEqualTo(stolen.status());
        assertThat(made.code()).isEqualTo(stolen.code());
        assertThat(made.json().path("errors").toString()).as("the same answer, whether the device exists elsewhere or not")
                .isEqualTo(stolen.json().path("errors").toString());
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE device_id = ? AND user_id <> ?", devB, employeeB.userId())).isZero();

        // Beta's person still has exactly what they had
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ?", employeeB.userId())).isEqualTo(1);
        assertThat(api.get(BASE + "/biometrics", employeeB.access()).json().path("totalItems").asInt()).isEqualTo(1);
    }

    @Test
    void theAnswerForAnotherOrganisationsIdIsIdenticalToTheAnswerForARandomId() {
        for (String path : new String[] {"/branches/", "/departments/", "/users/"}) {
            Api.Res foreign = api.get(BASE + path + (path.equals("/users/") ? employeeB.userId() : path.equals("/branches/") ? branchB : departmentB), adminA.access());
            Api.Res random = api.get(BASE + path + UUID.randomUUID(), adminA.access());
            assertThat(foreign.status()).as(path).isEqualTo(random.status());
            assertThat(foreign.code()).as(path).isEqualTo(random.code());
            assertThat(foreign.text("detail")).as(path).isEqualTo(random.text("detail"));
        }
    }

    @Test
    void listsOnlyEverContainOwnRows() {
        String a = adminA.access();
        String[] betaFacts = {branchB.toString(), departmentB.toString(), employeeB.userId().toString(),
                adminB.userId().toString(), adminB.orgId().toString(), employeeB.email(), adminB.email(), "Beta"};
        for (String path : new String[] {"/branches", "/departments", "/users"}) {
            Api.Res res = api.get(BASE + path + "?size=100", a);
            assertThat(res.status()).as(path).isEqualTo(200);
            for (String fact : betaFacts) {
                assertThat(res.raw()).as(path + " must not contain " + fact).doesNotContain(fact);
            }
        }
        Api.Res users = api.get(BASE + "/users?size=100", adminA.access());
        assertThat(users.json().path("items").size()).isEqualTo(4); // Alpha: admin, HR, branch manager, employee
        for (var item : users.json().path("items")) {
            assertThat(item.path("id").asString()).isNotEqualTo(employeeB.userId().toString());
        }

        // The audit log of Alpha may contain a Beta id in exactly one place: the "path" of an ACCESS_DENIED event,
        // which only repeats the address Alpha's own person typed (e.g. a forbidden /platform/organizations/<id>).
        // Nothing else of Beta may appear, and every row must belong to Alpha.
        Api.Res audit = api.get(BASE + "/audit-logs?size=100", adminA.access());
        assertThat(audit.status()).isEqualTo(200);
        for (var item : audit.json().path("items")) {
            assertThat(item.path("orgId").asString()).isEqualTo(adminA.orgId().toString());
            assertThat(item.path("actorUserId").asString()).isNotIn(employeeB.userId().toString(), adminB.userId().toString());
            String withoutPath = item.toString().replace(item.path("details").path("path").asString(), "");
            for (String fact : betaFacts) {
                assertThat(withoutPath).as("audit item " + item.path("action").asString() + " must not contain " + fact).doesNotContain(fact);
            }
            if (item.toString().contains(adminB.orgId().toString())) {
                assertThat(item.path("action").asString()).as("only an echoed, denied request may mention it").isEqualTo("ACCESS_DENIED");
            }
        }
    }

    @Test
    void searchAndFiltersCannotWidenTheView() {
        String a = adminA.access();
        assertThat(api.get(BASE + "/users?q=" + employeeB.email(), a).json().path("items").size()).isZero();
        assertThat(api.get(BASE + "/users?q=Beta", a).json().path("items").size()).isZero();
        assertThat(api.get(BASE + "/users?branchId=" + branchB, a).json().path("items").size()).isZero();
        assertThat(api.get(BASE + "/users?q=%", a).json().path("items").size()).as("a % is a character, not a wildcard").isZero();
        // control: the people really are called "BRANCH_MANAGER Person", so the literal text finds one ...
        assertThat(api.get(BASE + "/users?q=BRANCH_MANAGER", a).json().path("items").size()).isEqualTo(1);
        // ... but "_" must not act as "any one character": "BRANCH_MANAGE_" would match "BRANCH_MANAGER" if it did
        assertThat(api.get(BASE + "/users?q=BRANCH_MANAGE_", a).json().path("items").size()).as("a _ is a character, not a wildcard").isZero();
        assertThat(api.get(BASE + "/users?q=" + "' OR 1=1 --", a).status()).isIn(200, 400);
        assertThat(api.get(BASE + "/users?q=" + "' OR 1=1 --", a).raw()).doesNotContain(employeeB.email());
    }

    @Test
    void referencesInRequestBodiesCannotPointIntoAnotherOrganisation() {
        String a = adminA.access();
        Api.Res placeBranch = api.post(BASE + "/users", api.map("email", uniqueEmail("x"), "displayName", "X", "role", "EMPLOYEE", "branchId", branchB), a);
        assertThat(placeBranch.status()).isEqualTo(400);
        assertThat(placeBranch.raw()).doesNotContain("Beta");

        Api.Res placeDept = api.post(BASE + "/users", api.map("email", uniqueEmail("x"), "displayName", "X", "role", "EMPLOYEE", "departmentId", departmentB), a);
        assertThat(placeDept.status()).isEqualTo(400);

        Api.Res deptInForeignBranch = api.post(BASE + "/departments", api.map("name", "Planted " + UUID.randomUUID(), "branchId", branchB), a);
        assertThat(deptInForeignBranch.status()).isEqualTo(400);

        Api.Res moveOwnUser = api.put(BASE + "/users/" + employeeA.userId(), api.map("displayName", "Moved", "branchId", branchB), a);
        assertThat(moveOwnUser.status()).isEqualTo(400);

        Api.Res moveDept = api.put(BASE + "/departments/" + departmentA, api.map("name", "Alpha Finance", "branchId", branchB, "active", true), a);
        assertThat(moveDept.status()).isEqualTo(400);

        assertThat(Database.ownerCount("SELECT count(*) FROM users WHERE branch_id = ? AND org_id <> ?", branchB, adminB.orgId())).isZero();
        assertThat(Database.ownerCount("SELECT count(*) FROM departments WHERE branch_id = ? AND org_id <> ?", branchB, adminB.orgId())).isZero();
    }

    @Test
    void anEmailRegisteredInAnotherOrganisationCannotBeInvitedAndRevealsNothingElse() {
        Api.Res r = api.post(BASE + "/users", api.map("email", employeeB.email(), "displayName", "Dup", "role", "EMPLOYEE"), adminA.access());
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("EMAIL_TAKEN");
        assertThat(r.raw()).doesNotContain(employeeB.userId().toString()).doesNotContain(adminB.orgId().toString());
    }

    @Test
    void theOrganisationEndpointsOnlyEverTouchTheCallersOwnOrganisation() {
        Api.Res mine = api.get(BASE + "/organizations/current", adminA.access());
        assertThat(mine.json().path("id").asString()).isEqualTo(adminA.orgId().toString());
        Api.Res theirs = api.get(BASE + "/organizations/current", adminB.access());
        assertThat(theirs.json().path("id").asString()).isEqualTo(adminB.orgId().toString());

        Api.Res rename = api.patch(BASE + "/organizations/current", api.map("name", "Alpha Renamed"), adminA.access());
        assertThat(rename.status()).isEqualTo(200);
        assertThat(Database.ownerQuery("SELECT name FROM organizations WHERE id = ?", adminB.orgId()).get(0)).isEqualTo("Beta Logistics");
        assertThat(Database.ownerQuery("SELECT slug FROM organizations WHERE id = ?", adminA.orgId()).get(0)).as("slug never changes").doesNotContain("renamed");
    }

    @Test
    void anOrganisationIdSentByTheClientIsIgnored() {
        // there is no way to say "act for organisation X": extra fields, headers and parameters have no effect
        String a = adminA.access();
        Api.Res viaHeader = api.send(org.springframework.http.HttpMethod.GET, BASE + "/branches?size=100", null, a,
                "X-Org-Id", adminB.orgId().toString(), "X-Tenant-Id", adminB.orgId().toString());
        assertThat(viaHeader.raw()).doesNotContain(branchB.toString());
        Api.Res viaParam = api.get(BASE + "/branches?size=100&orgId=" + adminB.orgId() + "&org_id=" + adminB.orgId(), a);
        assertThat(viaParam.raw()).doesNotContain(branchB.toString());
        Api.Res viaBody = api.post(BASE + "/branches", api.map("name", "Smuggled " + UUID.randomUUID(), "orgId", adminB.orgId(), "org_id", adminB.orgId()), a);
        assertThat(viaBody.status()).isEqualTo(201);
        assertThat(Database.ownerCount("SELECT count(*) FROM branches WHERE name LIKE 'Smuggled%' AND org_id = ?", adminB.orgId())).isZero();
        assertThat(Database.ownerCount("SELECT count(*) FROM branches WHERE name LIKE 'Smuggled%' AND org_id = ?", adminA.orgId())).isGreaterThanOrEqualTo(1);
    }

    @Test
    void betaCanNotReachAlphaEither() {
        String b = adminB.access();
        assertThat(api.get(BASE + "/branches/" + branchA, b).status()).isEqualTo(404);
        assertThat(api.get(BASE + "/departments/" + departmentA, b).status()).isEqualTo(404);
        assertThat(api.get(BASE + "/users/" + employeeA.userId(), b).status()).isEqualTo(404);
        assertThat(api.post(BASE + "/users/" + adminA.userId() + "/suspend", null, b).status()).isEqualTo(404);
        assertThat(api.put(BASE + "/users/" + adminA.userId() + "/role", api.map("role", "EMPLOYEE"), b).status()).isEqualTo(404);
        assertThat(api.get(BASE + "/users?size=100", b).raw()).doesNotContain(adminA.email()).doesNotContain(employeeA.email());
        assertThat(api.get("/api/v1/auth/me", adminA.access()).status()).as("Alpha's admin is untouched").isEqualTo(200);
    }

    @Test
    void platformEndpointsAreClosedToEveryTenantRoleEvenWithAnotherOrganisationsId() {
        for (Account tenant : new Account[] {adminA, hrA, branchManagerA, employeeA, solo}) {
            for (String path : new String[] {"/platform/organizations", "/platform/organizations/" + adminB.orgId(), "/platform/audit-logs"}) {
                assertThat(api.get(BASE + path, tenant.access()).status()).as(tenant.role() + " " + path).isEqualTo(403);
            }
            assertThat(api.post(BASE + "/platform/organizations/" + adminB.orgId() + "/suspend", null, tenant.access()).status())
                    .as(tenant.role() + " suspend").isEqualTo(403);
            assertThat(api.post(BASE + "/platform/organizations/" + adminB.orgId() + "/reactivate", null, tenant.access()).status())
                    .as(tenant.role() + " reactivate").isEqualTo(403);
        }
        assertThat(Database.ownerQuery("SELECT status FROM organizations WHERE id = ?", adminB.orgId()).get(0)).isEqualTo("ACTIVE");
    }

    // ------------------------------------------------------------------------------- catalogue check

    @Test
    void everyEndpointOfTheRunningApplicationIsCoveredByAnIsolationProbe() {
        Set<String> real = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.stressguard")) {
                return;
            }
            Set<String> patterns = info.getPathPatternsCondition().getPatternValues();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : patterns) {
                for (RequestMethod method : methods) {
                    real.add(method.name() + " " + pattern);
                }
            }
        });

        Set<String> covered = new TreeSet<>(PUBLIC_OR_SELF);
        covered.addAll(attacksOnBeta().keySet());
        // collection and singleton endpoints: covered by listsOnlyEverContainOwnRows, referencesInRequestBodies..., the
        // organisation test and the platform test above
        covered.addAll(Set.of(
                "GET /api/v1/branches", "POST /api/v1/branches", "GET /api/v1/departments", "POST /api/v1/departments",
                "GET /api/v1/users", "POST /api/v1/users", "GET /api/v1/audit-logs",
                "GET /api/v1/organizations/current", "PATCH /api/v1/organizations/current",
                "GET /api/v1/platform/organizations", "GET /api/v1/platform/organizations/{id}",
                "POST /api/v1/platform/organizations/{id}/suspend", "POST /api/v1/platform/organizations/{id}/reactivate",
                "GET /api/v1/platform/audit-logs",
                // own data only: covered by theOwnDataEndpointsNeverShowOrAcceptAnotherOrganisationsData and the person-level tests
                "GET /api/v1/consents", "PUT /api/v1/consents/{purpose}", "GET /api/v1/devices", "POST /api/v1/devices",
                "GET /api/v1/biometrics", "POST /api/v1/biometrics", "GET /api/v1/biometrics/daily",
                // download and erasure of the own account: no id in the request, only the signed-in person; AccountDataTest proves
                // that the download holds nobody else's data and that the erasure function refuses any person but the caller
                "GET /api/v1/me/export", "POST /api/v1/me/erasure",
                // the analysis: AnalysisIsolationTest (another company, a colleague, an administrator, a smuggled person id)
                "POST /api/v1/analyses", "GET /api/v1/predictions", "DELETE /api/v1/predictions",
                // the daily sleep and mood note: own rows only (row-level security on user and organisation); CheckinApiTest proves it
                // for a colleague, an administrator and another company, and DatabaseSecurityTest for the table itself
                "GET /api/v1/checkins", "PUT /api/v1/checkins/{day}", "DELETE /api/v1/checkins/{day}"));

        assertThat(real).as("endpoints that exist but have no isolation probe: add one before shipping them")
                .isEqualTo(covered);
        assertThat(real.size()).as("sanity: the application really has endpoints").isGreaterThanOrEqualTo(30);
    }
}

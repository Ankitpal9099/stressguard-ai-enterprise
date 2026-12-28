package com.stressguard;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.Role;
import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.TwoCompanyTest;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Who may call what: all six roles against every protected endpoint. A role that is not allowed must get 403;
 * a role that is allowed must get anything BUT 401/403 (the calls use ids that do not exist, so allowed callers
 * get a harmless 404, and nothing is changed).
 */
class RbacTest extends TwoCompanyTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private static final Set<Role> ALL = EnumSet.allOf(Role.class);
    private static final Set<Role> ADMIN_ONLY = EnumSet.of(Role.ORG_ADMIN);
    private static final Set<Role> SUPER_ONLY = EnumSet.of(Role.SUPER_ADMIN);
    private static final Set<Role> STRUCTURE_READERS = EnumSet.of(Role.ORG_ADMIN, Role.HR_MANAGER, Role.BRANCH_MANAGER, Role.EMPLOYEE);
    private static final Set<Role> PEOPLE_READERS = EnumSet.of(Role.ORG_ADMIN, Role.HR_MANAGER, Role.BRANCH_MANAGER);
    private static final Set<Role> PEOPLE_EDITORS = EnumSet.of(Role.ORG_ADMIN, Role.HR_MANAGER);
    /** Own consent, own devices, own summaries: every role that is a person in a company or an individual. The platform's Super Admin has none. */
    private static final Set<Role> SELF_SERVICE = EnumSet.complementOf(EnumSet.of(Role.SUPER_ADMIN));

    private record Rule(Set<Role> allowed, Function<String, Api.Res> call) {
    }

    private final UUID ghost = UUID.randomUUID();

    private Map<String, Rule> rules() {
        Map<String, Rule> m = new LinkedHashMap<>();
        String b = "/api/v1";
        m.put("GET /api/v1/auth/me", new Rule(ALL, t -> api.get(b + "/auth/me", t)));
        m.put("GET /api/v1/organizations/current", new Rule(ALL, t -> api.get(b + "/organizations/current", t)));
        m.put("PATCH /api/v1/organizations/current", new Rule(ADMIN_ONLY, t -> api.patch(b + "/organizations/current", api.map("name", "Alpha Industries"), t)));

        m.put("GET /api/v1/branches", new Rule(STRUCTURE_READERS, t -> api.get(b + "/branches", t)));
        m.put("GET /api/v1/branches/{id}", new Rule(STRUCTURE_READERS, t -> api.get(b + "/branches/" + ghost, t)));
        m.put("POST /api/v1/branches", new Rule(ADMIN_ONLY, t -> api.post(b + "/branches", api.map("name", "Rbac " + UUID.randomUUID()), t)));
        m.put("PUT /api/v1/branches/{id}", new Rule(ADMIN_ONLY, t -> api.put(b + "/branches/" + ghost, api.map("name", "n", "active", true), t)));
        m.put("DELETE /api/v1/branches/{id}", new Rule(ADMIN_ONLY, t -> api.delete(b + "/branches/" + ghost, t)));

        m.put("GET /api/v1/departments", new Rule(STRUCTURE_READERS, t -> api.get(b + "/departments", t)));
        m.put("GET /api/v1/departments/{id}", new Rule(STRUCTURE_READERS, t -> api.get(b + "/departments/" + ghost, t)));
        m.put("POST /api/v1/departments", new Rule(ADMIN_ONLY, t -> api.post(b + "/departments", api.map("name", "Rbac " + UUID.randomUUID()), t)));
        m.put("PUT /api/v1/departments/{id}", new Rule(ADMIN_ONLY, t -> api.put(b + "/departments/" + ghost, api.map("name", "n", "active", true), t)));
        m.put("DELETE /api/v1/departments/{id}", new Rule(ADMIN_ONLY, t -> api.delete(b + "/departments/" + ghost, t)));

        m.put("GET /api/v1/users", new Rule(PEOPLE_READERS, t -> api.get(b + "/users", t)));
        m.put("GET /api/v1/users/{id}", new Rule(PEOPLE_READERS, t -> api.get(b + "/users/" + ghost, t)));
        m.put("POST /api/v1/users", new Rule(PEOPLE_EDITORS, t -> api.post(b + "/users",
                api.map("email", uniqueEmail("rbac"), "displayName", "Rbac", "role", "EMPLOYEE"), t)));
        m.put("PUT /api/v1/users/{id}", new Rule(PEOPLE_EDITORS, t -> api.put(b + "/users/" + ghost, api.map("displayName", "n"), t)));
        m.put("PUT /api/v1/users/{id}/role", new Rule(ADMIN_ONLY, t -> api.put(b + "/users/" + ghost + "/role", api.map("role", "EMPLOYEE"), t)));
        m.put("POST /api/v1/users/{id}/suspend", new Rule(ADMIN_ONLY, t -> api.post(b + "/users/" + ghost + "/suspend", null, t)));
        m.put("POST /api/v1/users/{id}/reactivate", new Rule(ADMIN_ONLY, t -> api.post(b + "/users/" + ghost + "/reactivate", null, t)));

        m.put("GET /api/v1/audit-logs", new Rule(ADMIN_ONLY, t -> api.get(b + "/audit-logs", t)));
        m.put("GET /api/v1/platform/audit-logs", new Rule(SUPER_ONLY, t -> api.get(b + "/platform/audit-logs", t)));
        m.put("GET /api/v1/platform/organizations", new Rule(SUPER_ONLY, t -> api.get(b + "/platform/organizations", t)));
        m.put("GET /api/v1/platform/organizations/{id}", new Rule(SUPER_ONLY, t -> api.get(b + "/platform/organizations/" + ghost, t)));
        m.put("POST /api/v1/platform/organizations/{id}/suspend", new Rule(SUPER_ONLY, t -> api.post(b + "/platform/organizations/" + ghost + "/suspend", null, t)));
        m.put("POST /api/v1/platform/organizations/{id}/reactivate", new Rule(SUPER_ONLY, t -> api.post(b + "/platform/organizations/" + ghost + "/reactivate", null, t)));

        // personal wellness data: each person for themselves, nobody for anybody else (no administrator role is listed here, on purpose)
        m.put("GET /api/v1/consents", new Rule(SELF_SERVICE, t -> api.get(b + "/consents", t)));
        m.put("PUT /api/v1/consents/{purpose}", new Rule(SELF_SERVICE, t -> api.put(b + "/consents/AGGREGATE_SHARING", api.map("granted", false, "policyVersion", "1"), t)));
        m.put("POST /api/v1/devices", new Rule(SELF_SERVICE, t -> api.post(b + "/devices", api.map("name", "Rbac " + UUID.randomUUID(), "deviceType", "SMARTWATCH"), t)));
        m.put("GET /api/v1/devices", new Rule(SELF_SERVICE, t -> api.get(b + "/devices", t)));
        m.put("GET /api/v1/devices/{id}", new Rule(SELF_SERVICE, t -> api.get(b + "/devices/" + ghost, t)));
        m.put("PUT /api/v1/devices/{id}", new Rule(SELF_SERVICE, t -> api.put(b + "/devices/" + ghost, api.map("name", "n"), t)));
        m.put("POST /api/v1/devices/{id}/revoke", new Rule(SELF_SERVICE, t -> api.post(b + "/devices/" + ghost + "/revoke", null, t)));
        m.put("POST /api/v1/biometrics", new Rule(SELF_SERVICE, t -> api.post(b + "/biometrics", api.map("records", java.util.List.of(
                api.map("recordedAt", java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
                        .minus(java.util.concurrent.ThreadLocalRandom.current().nextInt(1, 4000), java.time.temporal.ChronoUnit.MINUTES).toString(),
                        "source", "USER_ENTERED", "heartRateBpm", 70))), t)));
        m.put("GET /api/v1/biometrics", new Rule(SELF_SERVICE, t -> api.get(b + "/biometrics", t)));
        m.put("GET /api/v1/biometrics/daily", new Rule(SELF_SERVICE, t -> api.get(b + "/biometrics/daily", t)));
        m.put("POST /api/v1/analyses", new Rule(SELF_SERVICE, t -> api.post(b + "/analyses", api.map("basis", "MEASURED"), t)));
        m.put("GET /api/v1/predictions", new Rule(SELF_SERVICE, t -> api.get(b + "/predictions", t)));
        m.put("DELETE /api/v1/predictions", new Rule(SELF_SERVICE, t -> api.delete(b + "/predictions", t)));
        // the data rights: the export is harmless to call; the erasure is called with a WRONG password on purpose, so that an
        // allowed role gets 400 (and nothing is erased) while a refused role gets 403
        // the daily sleep and mood check-in: own data only, every person role, never the Super Admin
        m.put("PUT /api/v1/checkins/{day}", new Rule(SELF_SERVICE, t -> api.put(b + "/checkins/" + java.time.LocalDate.now(java.time.ZoneOffset.UTC), api.map("mood", 3), t)));
        m.put("GET /api/v1/checkins", new Rule(SELF_SERVICE, t -> api.get(b + "/checkins", t)));
        m.put("DELETE /api/v1/checkins/{day}", new Rule(SELF_SERVICE, t -> api.delete(b + "/checkins/" + java.time.LocalDate.now(java.time.ZoneOffset.UTC), t)));
        m.put("GET /api/v1/me/export", new Rule(SELF_SERVICE, t -> api.get(b + "/me/export", t)));
        m.put("POST /api/v1/me/erasure", new Rule(SELF_SERVICE, t -> api.post(b + "/me/erasure",
                api.map("password", "Definitely-Not-The-Password-1", "confirmation", "DELETE"), t)));
        return m;
    }

    @Test
    void everyRoleGetsExactlyTheAccessItShouldOnEveryEndpoint() {
        // sending summaries needs consent: everybody who may send gives it first, so that a refusal can only mean "not your role"
        for (Role role : SELF_SERVICE) {
            assertThat(api.put("/api/v1/consents/BIOMETRIC_PROCESSING", api.map("granted", true, "policyVersion", "1"), byRole(role).access()).status()).isEqualTo(200);
            assertThat(api.put("/api/v1/consents/STRESS_ANALYSIS", api.map("granted", true, "policyVersion", "1"), byRole(role).access()).status()).isEqualTo(200);
            assertThat(api.put("/api/v1/consents/WELLNESS_CHECKIN", api.map("granted", true, "policyVersion", "1"), byRole(role).access()).status()).isEqualTo(200);
        }
        int checks = 0;
        for (var entry : rules().entrySet()) {
            for (Role role : Role.values()) {
                Api.Res res = entry.getValue().call().apply(byRole(role).access());
                boolean allowed = entry.getValue().allowed().contains(role);
                String label = role + " on " + entry.getKey() + " -> " + res.status() + " " + res.raw();
                if (allowed) {
                    assertThat(res.status()).as(label).isNotIn(401, 403).isLessThan(500);
                } else {
                    assertThat(res.status()).as(label).isEqualTo(403);
                    assertThat(res.code()).as(label).isEqualTo("FORBIDDEN");
                }
                checks++;
            }
        }
        assertThat(checks).isEqualTo(rules().size() * 6);
    }

    @Test
    void withoutATokenEveryProtectedEndpointAnswers401() {
        Set<String> open = Set.of("POST /api/v1/auth/register", "POST /api/v1/auth/login", "POST /api/v1/auth/refresh",
                "POST /api/v1/auth/logout", "POST /api/v1/auth/activate");
        Set<String> real = realEndpoints();
        int probed = 0;
        for (String endpoint : real) {
            if (open.contains(endpoint)) {
                continue;
            }
            String[] parts = endpoint.split(" ", 2);
            String path = parts[1].replace("{id}", UUID.randomUUID().toString()).replace("{purpose}", "BIOMETRIC_PROCESSING").replace("{day}", "2026-01-01");
            Api.Res res = api.send(org.springframework.http.HttpMethod.valueOf(parts[0]), path, "{}", null);
            assertThat(res.status()).as(endpoint + " without token").isEqualTo(401);
            probed++;
        }
        assertThat(probed).isGreaterThanOrEqualTo(25);
    }

    @Test
    void theRoleMatrixCoversEveryProtectedEndpointOfTheApplication() {
        Set<String> protectedEndpoints = new TreeSet<>(realEndpoints());
        protectedEndpoints.removeAll(Set.of("POST /api/v1/auth/register", "POST /api/v1/auth/login", "POST /api/v1/auth/refresh",
                "POST /api/v1/auth/logout", "POST /api/v1/auth/activate", "POST /api/v1/auth/change-password"));
        assertThat(new TreeSet<>(rules().keySet())).as("an endpoint without a row in the role matrix").isEqualTo(protectedEndpoints);
    }

    private Set<String> realEndpoints() {
        Set<String> real = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            if (handler.getBeanType().getName().startsWith("com.stressguard")) {
                for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                    for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                        real.add(method.name() + " " + pattern);
                    }
                }
            }
        });
        return real;
    }

    // ----------------------------------------------------------------------- changes take effect at once

    @Test
    void aRoleChangeTakesEffectOnTheNextRequestWithTheSameToken() {
        Account admin = registerCompany("Role Switch Co");
        Account person = addPerson(admin, Role.EMPLOYEE, null, null);

        assertThat(api.get("/api/v1/users", person.access()).status()).as("employee").isEqualTo(403);
        assertThat(api.put("/api/v1/users/" + person.userId() + "/role", api.map("role", "HR_MANAGER"), admin.access()).status()).isEqualTo(200);
        assertThat(api.get("/api/v1/users", person.access()).status()).as("same token, now HR").isEqualTo(200);
        assertThat(api.put("/api/v1/users/" + person.userId() + "/role", api.map("role", "EMPLOYEE"), admin.access()).status()).isEqualTo(200);
        assertThat(api.get("/api/v1/users", person.access()).status()).as("same token, employee again").isEqualTo(403);
    }

    @Test
    void aSuspendedPersonLosesAccessAtOnceAndKeepsNoSession() {
        Account admin = registerCompany("Suspend Co");
        Account person = addPerson(admin, Role.EMPLOYEE, null, null);
        assertThat(api.get("/api/v1/auth/me", person.access()).status()).isEqualTo(200);

        assertThat(api.post("/api/v1/users/" + person.userId() + "/suspend", null, admin.access()).status()).isEqualTo(200);

        assertThat(api.get("/api/v1/auth/me", person.access()).status()).as("access token").isEqualTo(401);
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", person.refresh()), null).status()).as("refresh token").isEqualTo(401);
        assertThat(api.post("/api/v1/auth/login", api.map("email", person.email(), "password", PASSWORD), null).status()).as("login").isEqualTo(401);

        assertThat(api.post("/api/v1/users/" + person.userId() + "/reactivate", null, admin.access()).status()).isEqualTo(200);
        assertThat(api.post("/api/v1/auth/login", api.map("email", person.email(), "password", PASSWORD), null).status()).as("login after reactivation").isEqualTo(200);
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", person.refresh()), null).status())
                .as("the sessions that were ended stay ended").isEqualTo(401);
    }

    @Test
    void aSuspendedOrganisationLocksOutEverybodyInIt() {
        Account admin = registerCompany("Doomed Co");
        Account person = addPerson(admin, Role.EMPLOYEE, null, null);

        Api.Res suspend = api.post("/api/v1/platform/organizations/" + admin.orgId() + "/suspend", null, superAdmin.access());
        assertThat(suspend.status()).as(suspend.raw()).isEqualTo(200);
        assertThat(suspend.text("status")).isEqualTo("SUSPENDED");

        assertThat(api.get("/api/v1/auth/me", admin.access()).status()).isEqualTo(401);
        assertThat(api.get("/api/v1/auth/me", person.access()).status()).isEqualTo(401);
        assertThat(api.post("/api/v1/auth/login", api.map("email", person.email(), "password", PASSWORD), null).status()).isEqualTo(401);
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", person.refresh()), null).status()).isEqualTo(401);

        Api.Res reactivate = api.post("/api/v1/platform/organizations/" + admin.orgId() + "/reactivate", null, superAdmin.access());
        assertThat(reactivate.status()).isEqualTo(200);
        assertThat(api.get("/api/v1/auth/me", admin.access()).status()).as("access returns with the organisation").isEqualTo(200);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE entity_id = ? AND action IN ('ORG_SUSPENDED', 'ORG_REACTIVATED')",
                admin.orgId().toString())).isEqualTo(2);
    }

    @Test
    void theSuperAdminCanSeeOrganisationsButNeverPeopleOrStructure() {
        Api.Res orgs = api.get("/api/v1/platform/organizations?size=100", superAdmin.access());
        assertThat(orgs.status()).isEqualTo(200);
        assertThat(orgs.raw()).contains(adminA.orgId().toString()).contains(adminB.orgId().toString());
        assertThat(orgs.raw()).doesNotContain(employeeA.email()).doesNotContain(adminA.email());

        assertThat(api.get("/api/v1/users", superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/users/" + employeeA.userId(), superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/branches/" + branchA, superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/departments", superAdmin.access()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/organizations/current", superAdmin.access()).json().path("type").asString()).isEqualTo("PLATFORM");
    }

    @Test
    void thePlatformAuditLogShowsEveryOrganisationButOnlyTheSuperAdminMayRead() {
        Api.Res all = api.get("/api/v1/platform/audit-logs?size=100", superAdmin.access());
        assertThat(all.status()).isEqualTo(200);
        assertThat(all.raw()).contains(adminA.orgId().toString());
        assertThat(api.get("/api/v1/platform/audit-logs", adminA.access()).status()).isEqualTo(403);
    }

    @Test
    void aBranchManagerSeesOnlyTheirOwnBranch() {
        Api.Res list = api.get("/api/v1/users?size=100", branchManagerA.access());
        assertThat(list.status()).isEqualTo(200);
        for (var item : list.json().path("items")) {
            assertThat(item.path("branchId").asString()).as("every visible person is in the manager's branch").isEqualTo(branchA.toString());
        }
        assertThat(list.raw()).doesNotContain(adminA.email()); // the admin has no branch
        assertThat(api.get("/api/v1/users/" + adminA.userId(), branchManagerA.access()).status()).isEqualTo(404);
        assertThat(api.get("/api/v1/users/" + employeeA.userId(), branchManagerA.access()).status()).isEqualTo(200);
    }
}

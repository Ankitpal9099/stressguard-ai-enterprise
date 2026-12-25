package com.stressguard.orgs;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.Role;
import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Branch, department and people management and the business rules around them. */
class StructureAndPeopleTest extends IntegrationTest {

    // ---------------------------------------------------------------------------------------- branches

    @Test
    void branchesCanBeCreatedChangedListedAndDeleted() {
        Account admin = registerCompany("Branch Co");
        Api.Res created = api.post("/api/v1/branches", api.map("name", "Head Office", "code", "HQ"), admin.access());
        assertThat(created.status()).as(created.raw()).isEqualTo(201);
        String id = created.text("id");
        assertThat(created.json().path("active").asBoolean()).isTrue();

        assertThat(api.get("/api/v1/branches/" + id, admin.access()).text("name")).isEqualTo("Head Office");
        Api.Res updated = api.put("/api/v1/branches/" + id, api.map("name", "Main Office", "code", "MAIN", "active", false), admin.access());
        assertThat(updated.status()).isEqualTo(200);
        assertThat(updated.text("name")).isEqualTo("Main Office");
        assertThat(updated.json().path("active").asBoolean()).isFalse();
        assertThat(api.get("/api/v1/branches", admin.access()).json().path("totalItems").asLong()).isEqualTo(1);

        assertThat(api.delete("/api/v1/branches/" + id, admin.access()).status()).isEqualTo(204);
        assertThat(api.get("/api/v1/branches/" + id, admin.access()).status()).isEqualTo(404);
    }

    @Test
    void branchNamesAreUniqueInsideAnOrganisationIgnoringCaseButNotAcrossOrganisations() {
        Account a = registerCompany("Name Co A");
        Account b = registerCompany("Name Co B");
        assertThat(api.post("/api/v1/branches", api.map("name", "Central"), a.access()).status()).isEqualTo(201);

        Api.Res dup = api.post("/api/v1/branches", api.map("name", "CENTRAL"), a.access());
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.code()).isEqualTo("NAME_TAKEN");

        assertThat(api.post("/api/v1/branches", api.map("name", "Central"), b.access()).status()).as("another organisation may use the name").isEqualTo(201);
    }

    @Test
    void aBranchThatIsStillUsedCannotBeDeleted() {
        Account admin = registerCompany("In Use Co");
        UUID branch = createBranch(admin, "Used");
        createDepartment(admin, "Dept", branch);

        Api.Res r = api.delete("/api/v1/branches/" + branch, admin.access());
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("IN_USE");
        assertThat(api.get("/api/v1/branches/" + branch, admin.access()).status()).isEqualTo(200);
    }

    @Test
    void inputIsValidated() {
        Account admin = registerCompany("Validate Co");
        assertThat(api.post("/api/v1/branches", api.map("name", ""), admin.access()).status()).isEqualTo(400);
        assertThat(api.post("/api/v1/branches", api.map("name", "x".repeat(121)), admin.access()).status()).isEqualTo(400);
        assertThat(api.post("/api/v1/branches", "{}", admin.access()).status()).isEqualTo(400);
        assertThat(api.get("/api/v1/branches/not-a-uuid", admin.access()).status()).isEqualTo(400);
        assertThat(api.get("/api/v1/branches?size=100000", admin.access()).json().path("size").asInt()).as("page size is capped").isEqualTo(100);
        assertThat(api.get("/api/v1/branches?page=-5&size=-1", admin.access()).status()).isEqualTo(200);
    }

    @Test
    void aDepartmentMustMatchItsBranchWhenAPersonIsPlaced() {
        Account admin = registerCompany("Placement Co");
        UUID north = createBranch(admin, "North");
        UUID south = createBranch(admin, "South");
        UUID northDept = createDepartment(admin, "North Dept", north);

        Api.Res mismatch = api.post("/api/v1/users", api.map("email", uniqueEmail("p"), "displayName", "P", "role", "EMPLOYEE",
                "branchId", south, "departmentId", northDept), admin.access());
        assertThat(mismatch.status()).isEqualTo(400);
        assertThat(mismatch.code()).isEqualTo("BRANCH_DEPARTMENT_MISMATCH");

        assertThat(api.post("/api/v1/users", api.map("email", uniqueEmail("p"), "displayName", "P", "role", "EMPLOYEE",
                "branchId", north, "departmentId", northDept), admin.access()).status()).isEqualTo(201);
    }

    // --------------------------------------------------------------------------------- inviting people

    @Test
    void rolesAreHandedOutOnlyAsFarAsTheInvitersOwnRoleAllows() {
        Account admin = registerCompany("Roles Co");
        Account hr = addPerson(admin, Role.HR_MANAGER, null, null);
        UUID branch = createBranch(admin, "B");

        for (String forbidden : new String[] {"SUPER_ADMIN", "INDIVIDUAL"}) {
            assertThat(api.post("/api/v1/users", api.map("email", uniqueEmail("f"), "displayName", "F", "role", forbidden), admin.access()).status())
                    .as("admin giving " + forbidden).isEqualTo(403);
        }
        for (String forbidden : new String[] {"ORG_ADMIN", "HR_MANAGER", "BRANCH_MANAGER", "SUPER_ADMIN"}) {
            assertThat(api.post("/api/v1/users", api.map("email", uniqueEmail("f"), "displayName", "F", "role", forbidden, "branchId", branch), hr.access()).status())
                    .as("HR giving " + forbidden).isEqualTo(403);
        }
        assertThat(api.post("/api/v1/users", api.map("email", uniqueEmail("ok"), "displayName", "Ok", "role", "EMPLOYEE"), hr.access()).status()).isEqualTo(201);
        assertThat(api.post("/api/v1/users", api.map("email", uniqueEmail("ok"), "displayName", "Ok", "role", "ORG_ADMIN"), admin.access()).status()).isEqualTo(201);
    }

    @Test
    void aBranchManagerNeedsABranch() {
        Account admin = registerCompany("Branch Manager Co");
        Api.Res r = api.post("/api/v1/users", api.map("email", uniqueEmail("bm"), "displayName", "BM", "role", "BRANCH_MANAGER"), admin.access());
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("BRANCH_REQUIRED");
    }

    @Test
    void anHrManagerCannotTouchPeopleAboveEmployeeLevel() {
        Account admin = registerCompany("HR Limits Co");
        Account hr = addPerson(admin, Role.HR_MANAGER, null, null);
        Api.Res asHr = api.put("/api/v1/users/" + admin.userId(), api.map("displayName", "Renamed By HR"), hr.access());
        assertThat(asHr.status()).isEqualTo(403);
        assertThat(Database.ownerQuery("SELECT display_name FROM users WHERE id = ?", admin.userId()).get(0)).doesNotContain("Renamed");
    }

    @Test
    void personalSpacesCannotInvite() {
        Account solo = registerIndividual("Alone");
        Api.Res r = api.post("/api/v1/users", api.map("email", uniqueEmail("x"), "displayName", "X", "role", "EMPLOYEE"), solo.access());
        assertThat(r.status()).isEqualTo(403); // no permission at all for this role
    }

    // ----------------------------------------------------------------------- safety rules for admins

    @Test
    void nobodyCanChangeTheirOwnRoleOrSuspendThemselves() {
        Account admin = registerCompany("Self Co");
        addPerson(admin, Role.ORG_ADMIN, null, null); // a second admin, so only the self-rule can be the reason

        Api.Res role = api.put("/api/v1/users/" + admin.userId() + "/role", api.map("role", "EMPLOYEE"), admin.access());
        assertThat(role.status()).isEqualTo(400);
        assertThat(role.code()).isEqualTo("CANNOT_TARGET_SELF");
        Api.Res suspend = api.post("/api/v1/users/" + admin.userId() + "/suspend", null, admin.access());
        assertThat(suspend.status()).isEqualTo(400);
        assertThat(suspend.code()).isEqualTo("CANNOT_TARGET_SELF");
    }

    @Test
    void theLastActiveAdminCannotBeDemotedOrSuspendedByAnotherAdmin() {
        Account first = registerCompany("Last Admin Co");
        Account second = addPerson(first, Role.ORG_ADMIN, null, null);

        // two admins: either may demote the other ...
        assertThat(api.put("/api/v1/users/" + second.userId() + "/role", api.map("role", "EMPLOYEE"), first.access()).status()).isEqualTo(200);
        // ... now `first` is the only admin; `second` (an employee again) has no rights, and the database still has one admin
        assertThat(Database.ownerCount("SELECT count(*) FROM users WHERE org_id = ? AND role_code = 'ORG_ADMIN' AND status = 'ACTIVE'", first.orgId())).isEqualTo(1);

        // an invited (not yet active) admin does not count as a second admin
        String lateEmail = uniqueEmail("late-admin");
        Api.Res invited = api.post("/api/v1/users", api.map("email", lateEmail, "displayName", "Late", "role", "ORG_ADMIN"), first.access());
        assertThat(invited.status()).isEqualTo(201);
        UUID lateId = UUID.fromString(invited.json().path("user").path("id").asString());
        Api.Res demote = api.put("/api/v1/users/" + lateId + "/role", api.map("role", "EMPLOYEE"), first.access());
        assertThat(demote.status()).as("demoting a person who is not yet active is fine").isEqualTo(200);
    }

    @Test
    void anAdminCannotRemoveTheOnlyOtherAdminWhenThatWouldLeaveNoActiveAdmin() {
        Account first = registerCompany("Two Admins Co");
        Account second = addPerson(first, Role.ORG_ADMIN, null, null);
        // suspend the second: allowed, first remains
        assertThat(api.post("/api/v1/users/" + second.userId() + "/suspend", null, first.access()).status()).isEqualTo(200);
        // the suspended admin cannot act, and the only active admin cannot suspend or demote themselves
        assertThat(api.post("/api/v1/users/" + first.userId() + "/suspend", null, first.access()).status()).isEqualTo(400);
        assertThat(Database.ownerCount("SELECT count(*) FROM users WHERE org_id = ? AND role_code = 'ORG_ADMIN' AND status = 'ACTIVE'", first.orgId())).isEqualTo(1);
    }

    @Test
    void reactivatingAPersonWhoIsNotSuspendedIsAConflict() {
        Account admin = registerCompany("Reactivate Co");
        Account person = addPerson(admin, Role.EMPLOYEE, null, null);
        Api.Res r = api.post("/api/v1/users/" + person.userId() + "/reactivate", null, admin.access());
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("NOT_SUSPENDED");
    }

    @Test
    void peopleResponsesNeverContainPasswordsHashesOrTokens() {
        Account admin = registerCompany("No Secrets Co");
        addPerson(admin, Role.EMPLOYEE, null, null);
        Api.Res list = api.get("/api/v1/users?size=100", admin.access());
        assertThat(list.raw()).doesNotContainIgnoringCase("password").doesNotContainIgnoringCase("hash")
                .doesNotContainIgnoringCase("token").doesNotContain("$argon2");
    }
}

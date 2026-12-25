package com.stressguard.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Role;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class RoleRulesTest {

    @Test
    void orgAdminMayGiveEveryCompanyRoleButNeverSuperAdminOrIndividual() {
        assertThat(RoleRules.assignableBy(Role.ORG_ADMIN, OrgType.COMPANY))
                .containsExactlyInAnyOrder(Role.ORG_ADMIN, Role.HR_MANAGER, Role.BRANCH_MANAGER, Role.EMPLOYEE)
                .doesNotContain(Role.SUPER_ADMIN, Role.INDIVIDUAL);
    }

    @Test
    void hrManagerMayOnlyAddEmployees() {
        assertThat(RoleRules.assignableBy(Role.HR_MANAGER, OrgType.COMPANY)).containsExactly(Role.EMPLOYEE);
    }

    @Test
    void everyOtherRoleMayGiveNothing() {
        for (Role role : EnumSet.of(Role.SUPER_ADMIN, Role.BRANCH_MANAGER, Role.EMPLOYEE, Role.INDIVIDUAL)) {
            assertThat(RoleRules.assignableBy(role, OrgType.COMPANY)).as(role.name()).isEmpty();
        }
    }

    @Test
    void personalAndPlatformSpacesNeverHandOutRoles() {
        for (Role role : Role.values()) {
            assertThat(RoleRules.assignableBy(role, OrgType.PERSONAL)).as(role + " in a personal space").isEmpty();
            assertThat(RoleRules.assignableBy(role, OrgType.PLATFORM)).as(role + " on the platform").isEmpty();
        }
    }
}

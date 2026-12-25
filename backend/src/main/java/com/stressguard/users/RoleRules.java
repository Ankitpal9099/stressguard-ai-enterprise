package com.stressguard.users;

import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Role;
import java.util.EnumSet;
import java.util.Set;

/**
 * Who may create and change whom. These rules stop privilege escalation: an HR Manager can add Employees
 * but can never create an Org Admin, and nobody can hand out SUPER_ADMIN or INDIVIDUAL inside a company.
 */
final class RoleRules {

    private RoleRules() {
    }

    /** The roles the actor may give to a new person, and the roles whose people the actor may change. */
    static Set<Role> assignableBy(Role actor, OrgType orgType) {
        if (orgType != OrgType.COMPANY) {
            return EnumSet.noneOf(Role.class);
        }
        return switch (actor) {
            case ORG_ADMIN -> EnumSet.of(Role.ORG_ADMIN, Role.HR_MANAGER, Role.BRANCH_MANAGER, Role.EMPLOYEE);
            case HR_MANAGER -> EnumSet.of(Role.EMPLOYEE);
            default -> EnumSet.noneOf(Role.class);
        };
    }
}

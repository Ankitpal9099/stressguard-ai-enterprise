package com.stressguard.shared.security;

/** The six roles. The codes match the rows in the database table "roles". */
public enum Role {
    SUPER_ADMIN,
    ORG_ADMIN,
    BRANCH_MANAGER,
    HR_MANAGER,
    EMPLOYEE,
    INDIVIDUAL
}

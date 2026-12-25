package com.stressguard.shared.security;

/**
 * PLATFORM = the operator of the service (Super Admins live here).
 * COMPANY  = a customer organisation with branches, departments and staff.
 * PERSONAL = the private space of one individual user.
 */
public enum OrgType {
    PLATFORM,
    COMPANY,
    PERSONAL
}

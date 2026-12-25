package com.stressguard.shared.security;

import java.util.UUID;

/**
 * The signed-in person, as read from the database on this request (not trusted from the token, except for
 * the ids): a role change or a suspension therefore takes effect immediately.
 */
public record AuthenticatedUser(
        UUID userId,
        UUID orgId,
        OrgType orgType,
        Role role,
        UUID branchId,
        UUID departmentId,
        String email,
        String displayName) {
}

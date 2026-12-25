package com.stressguard.users;

import com.stressguard.orgs.OrgStatus;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Role;
import java.time.Instant;
import java.util.UUID;

/** What sign-in needs to know about a person and their organisation. Contains the password hash: never send it out. */
public record UserAuthView(
        UUID id,
        UUID orgId,
        OrgType orgType,
        OrgStatus orgStatus,
        String email,
        String displayName,
        String passwordHash,
        Role role,
        UserStatus status,
        UUID branchId,
        UUID departmentId,
        int failedLoginCount,
        Instant lockedUntil,
        Instant passwordChangedAt) {

    /** May this person use the service right now? */
    public boolean mayUseService() {
        return status == UserStatus.ACTIVE && orgStatus == OrgStatus.ACTIVE;
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public AuthenticatedUser toPrincipal() {
        return new AuthenticatedUser(id, orgId, orgType, role, branchId, departmentId, email, displayName);
    }
}

package com.stressguard.auth;

import com.stressguard.audit.AuditService;
import com.stressguard.auth.AuthDtos.AuthResponse;
import com.stressguard.auth.AuthDtos.UserSummary;
import com.stressguard.orgs.OrganizationService;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Role;
import com.stressguard.shared.security.Tokens;
import com.stressguard.shared.web.ClientInfo;
import com.stressguard.users.UserAccounts;
import com.stressguard.users.UserAuthView;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database steps of sign-in. Every method is one transaction. The caller ({@link AuthService}) sets the
 * tenant context BEFORE calling, because the connection is chosen when the transaction begins.
 */
@Component
class AuthTx {

    /** Result of a refresh attempt. A rejection must commit (it may revoke tokens), so it is a value, not an exception. */
    sealed interface Rotation permits Rotation.Accepted, Rotation.Rejected {
        record Accepted(AuthResponse response) implements Rotation {
        }

        record Rejected() implements Rotation {
        }
    }

    private final RefreshTokenStore tokens;
    private final JwtService jwt;
    private final UserAccounts accounts;
    private final OrganizationService organizations;
    private final AuditService audit;
    private final StressGuardProperties.Security settings;

    AuthTx(RefreshTokenStore tokens, JwtService jwt, UserAccounts accounts, OrganizationService organizations,
           AuditService audit, StressGuardProperties properties) {
        this.tokens = tokens;
        this.jwt = jwt;
        this.accounts = accounts;
        this.organizations = organizations;
        this.audit = audit;
        this.settings = properties.security();
    }

    // ---------------------------------------------------------------------------------------- register

    @Transactional
    AuthResponse register(UUID orgId, OrgType orgType, String organizationName, String email, String displayName,
                          String passwordHash) {
        organizations.create(orgId, organizationName, orgType);
        Role role = orgType == OrgType.COMPANY ? Role.ORG_ADMIN : Role.INDIVIDUAL;
        UUID userId = accounts.createFirstUser(orgId, email, displayName, role, passwordHash);
        AuthenticatedUser principal = new AuthenticatedUser(userId, orgId, orgType, role, null, null, email, displayName);
        audit.event("REGISTERED").org(orgId).actor(userId).entity("USER", userId)
                .detail("accountType", orgType.name()).save();
        return startSession(principal);
    }

    // ------------------------------------------------------------------------------------------ login

    @Transactional
    AuthResponse loginSucceeded(UserAuthView user) {
        accounts.recordSuccessfulLogin(user.id());
        audit.event("LOGIN_SUCCESS").org(user.orgId()).actor(user.id()).entity("USER", user.id()).save();
        return startSession(user.toPrincipal());
    }

    /** @return the number of failed attempts in a row, including this one */
    @Transactional
    int loginFailed(UserAuthView user, String reason) {
        int count = accounts.recordFailedLogin(user.id(), settings.maxFailedLogins(), settings.lockDuration());
        audit.event("LOGIN_FAILED").failure().org(user.orgId()).actor(user.id()).entity("USER", user.id())
                .detail("reason", reason).detail("failedInARow", count).save();
        return count;
    }

    /** A refused sign-in that is not a wrong password (locked, suspended, not activated). Counts nothing. */
    @Transactional
    void loginRefused(UserAuthView user, String reason) {
        audit.event("LOGIN_FAILED").failure().org(user.orgId()).actor(user.id()).entity("USER", user.id())
                .detail("reason", reason).save();
    }

    // --------------------------------------------------------------------------------------- refresh

    @Transactional(readOnly = true)
    Optional<RefreshTokenStore.Row> findToken(String hash) {
        return tokens.findByHash(hash);
    }

    @Transactional
    Rotation rotate(RefreshTokenStore.Row old, UserAuthView user) {
        Instant now = Instant.now();
        if (old.usedAt() != null) {
            return reuseDetected(old); // this token was already exchanged once: a replay, so a possible theft
        }
        if (old.revokedAt() != null) {
            // the session was already ended (logout, password change, suspension, or an earlier theft alarm):
            // refuse quietly, do not raise a second alarm for the same incident
            return new Rotation.Rejected();
        }
        if (!old.expiresAt().isAfter(now) || !old.familyExpiresAt().isAfter(now)) {
            return new Rotation.Rejected();
        }
        if (user == null || !user.mayUseService()) {
            tokens.revokeFamily(old.familyId());
            return new Rotation.Rejected();
        }
        UUID nextId = UUID.randomUUID();
        if (!tokens.markUsed(old.id(), nextId)) {
            return reuseDetected(old); // two requests used the same token at once: treat like a stolen token
        }
        String next = Tokens.newOpaque();
        Instant expires = earlier(now.plus(settings.refreshTtl()), old.familyExpiresAt());
        tokens.insert(nextId, old.orgId(), old.userId(), old.familyId(), Tokens.sha256(next), expires,
                old.familyExpiresAt(), ClientInfo.current());
        return new Rotation.Accepted(response(user.toPrincipal(), next));
    }

    private Rotation reuseDetected(RefreshTokenStore.Row old) {
        tokens.revokeFamily(old.familyId());
        audit.event("REFRESH_REUSE_DETECTED").failure().org(old.orgId()).actor(old.userId())
                .entity("USER", old.userId()).detail("familyId", old.familyId().toString()).save();
        return new Rotation.Rejected();
    }

    // ---------------------------------------------------------------------------- logout, passwords

    @Transactional
    void logout(RefreshTokenStore.Row row) {
        tokens.revokeFamily(row.familyId());
        audit.event("LOGOUT").org(row.orgId()).actor(row.userId()).entity("USER", row.userId()).save();
    }

    /** Sets the new password, ends every session of the person, and starts a fresh one for this device. */
    @Transactional
    AuthResponse passwordChanged(UserAuthView user, String newHash) {
        accounts.replacePassword(user.id(), newHash);
        tokens.revokeAllForUser(user.id());
        audit.event("PASSWORD_CHANGED").org(user.orgId()).actor(user.id()).entity("USER", user.id()).save();
        return startSession(user.toPrincipal());
    }

    @Transactional
    void revokeAllSessions(UUID userId) {
        tokens.revokeAllForUser(userId);
    }

    // --------------------------------------------------------------------------------------- helpers

    private AuthResponse startSession(AuthenticatedUser principal) {
        Instant now = Instant.now();
        String refresh = Tokens.newOpaque();
        Instant familyEnds = now.plus(settings.sessionMaxAge());
        tokens.insert(UUID.randomUUID(), principal.orgId(), principal.userId(), UUID.randomUUID(), Tokens.sha256(refresh),
                earlier(now.plus(settings.refreshTtl()), familyEnds), familyEnds, ClientInfo.current());
        return response(principal, refresh);
    }

    private AuthResponse response(AuthenticatedUser principal, String refreshToken) {
        JwtService.AccessToken access = jwt.issue(principal);
        return new AuthResponse(access.value(), "Bearer", access.expiresInSeconds(), refreshToken, UserSummary.of(principal));
    }

    private static Instant earlier(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}

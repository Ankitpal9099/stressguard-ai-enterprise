package com.stressguard.auth;

import com.stressguard.audit.AuditService;
import com.stressguard.auth.AuthDtos.AccountType;
import com.stressguard.auth.AuthDtos.ActivateRequest;
import com.stressguard.auth.AuthDtos.AuthResponse;
import com.stressguard.auth.AuthDtos.ChangePasswordRequest;
import com.stressguard.auth.AuthDtos.LoginRequest;
import com.stressguard.auth.AuthDtos.MeResponse;
import com.stressguard.auth.AuthDtos.RegisterRequest;
import com.stressguard.auth.AuthDtos.UserSummary;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.security.Emails;
import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Tokens;
import com.stressguard.shared.tenant.TenantContext;
import com.stressguard.users.UserAccounts;
import com.stressguard.users.UserActivationService;
import com.stressguard.users.UserAuthView;
import com.stressguard.users.UserStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Registration, sign-in, token rotation, sign-out and password change.
 *
 * <p>This class is deliberately NOT transactional: slow password hashing must not hold a database
 * connection, and each step needs its own tenant context set before its transaction begins.
 */
@Service
public class AuthService {

    private final AuthTx tx;
    private final PasswordService passwords;
    private final UserAccounts accounts;
    private final UserActivationService activation;
    private final PermissionRegistry permissions;
    private final AuditService audit;

    public AuthService(AuthTx tx, PasswordService passwords, UserAccounts accounts, UserActivationService activation,
                       PermissionRegistry permissions, AuditService audit) {
        this.tx = tx;
        this.passwords = passwords;
        this.accounts = accounts;
        this.activation = activation;
        this.permissions = permissions;
        this.audit = audit;
    }

    // ---------------------------------------------------------------------------------------- register

    public AuthResponse register(RegisterRequest request) {
        String email = Emails.normalize(request.email());
        OrgType type = request.accountType() == AccountType.ORGANIZATION ? OrgType.COMPANY : OrgType.PERSONAL;
        String organizationName;
        if (type == OrgType.COMPANY) {
            if (request.organizationName() == null || request.organizationName().isBlank()) {
                throw ApiException.badRequest("ORGANIZATION_NAME_REQUIRED", "A company needs an organisation name");
            }
            organizationName = request.organizationName().strip();
        } else {
            organizationName = request.displayName().strip() + " (personal)";
        }
        passwords.requireStrong(request.password(), email);
        String hash = passwords.hash(request.password());
        UUID orgId = UUID.randomUUID();
        return TenantContext.callAs(TenantContext.forOrg(orgId),
                () -> tx.register(orgId, type, organizationName, email, request.displayName().strip(), hash));
    }

    // ------------------------------------------------------------------------------------------ login

    public AuthResponse login(LoginRequest request) {
        String email = Emails.normalize(request.email());
        Optional<UserAuthView> found = accounts.findForLogin(email);
        if (found.isEmpty()) {
            passwords.spendTime(request.password());
            audit.event("LOGIN_FAILED").failure().detail("reason", "UNKNOWN_EMAIL").saveIndependent();
            throw invalidCredentials();
        }
        UserAuthView user = found.get();

        String refusal = refusalReason(user);
        if (refusal != null) {
            passwords.spendTime(request.password());
            TenantContext.runAs(TenantContext.forOrg(user.orgId()), () -> tx.loginRefused(user, refusal));
            throw invalidCredentials();
        }
        if (!passwords.matches(request.password(), user.passwordHash())) {
            TenantContext.runAs(TenantContext.forOrg(user.orgId()), () -> tx.loginFailed(user, "BAD_PASSWORD"));
            throw invalidCredentials();
        }
        return TenantContext.callAs(TenantContext.forOrg(user.orgId()), () -> tx.loginSucceeded(user));
    }

    private static String refusalReason(UserAuthView user) {
        if (user.orgStatus() != com.stressguard.orgs.OrgStatus.ACTIVE) {
            return "ORG_SUSPENDED";
        }
        if (user.status() == UserStatus.SUSPENDED) {
            return "USER_SUSPENDED";
        }
        if (user.status() == UserStatus.INVITED || user.passwordHash() == null) {
            return "NOT_ACTIVATED";
        }
        if (user.isLocked(Instant.now())) {
            return "LOCKED";
        }
        return null;
    }

    // --------------------------------------------------------------------------------------- refresh

    public AuthResponse refresh(String presentedToken) {
        String hash = Tokens.sha256(presentedToken);
        RefreshTokenStore.Row row = TenantContext.callAs(TenantContext.forTokenLookup(hash), () -> tx.findToken(hash))
                .orElseThrow(AuthService::invalidRefresh);
        UserAuthView user = accounts.find(row.userId(), row.orgId()).orElse(null);
        AuthTx.Rotation result = TenantContext.callAs(TenantContext.forOrg(row.orgId()), () -> tx.rotate(row, user));
        if (result instanceof AuthTx.Rotation.Accepted accepted) {
            return accepted.response();
        }
        throw invalidRefresh();
    }

    /** Ends the login session the token belongs to. Always succeeds, so it reveals nothing about tokens. */
    public void logout(String presentedToken) {
        String hash = Tokens.sha256(presentedToken);
        TenantContext.callAs(TenantContext.forTokenLookup(hash), () -> tx.findToken(hash)).ifPresent(row ->
                TenantContext.runAs(TenantContext.forOrg(row.orgId()), () -> tx.logout(row)));
    }

    // ------------------------------------------------------------------------------------- password

    /**
     * For actions that must not be done with a stolen access token alone (change the password, erase the account):
     * the signed-in person proves again that they know the password. A wrong answer counts towards the lock, so
     * this is not a free password-guessing tool.
     */
    public void requireCurrentPassword(String currentPassword) {
        verifyCurrentPassword(currentPassword);
    }

    private UserAuthView verifyCurrentPassword(String currentPassword) {
        AuthenticatedUser me = CurrentUser.require();
        UserAuthView user = accounts.find(me.userId(), me.orgId()).orElseThrow(() -> ApiException.unauthorized("Not signed in"));
        if (user.isLocked(Instant.now())) {
            throw ApiException.tooManyRequests("Too many failed attempts. Try again later.");
        }
        if (!passwords.matches(currentPassword, user.passwordHash())) {
            // a stolen access token must not be a free password-guessing tool: failures count towards the lock
            TenantContext.runAs(TenantContext.forOrg(user.orgId()), () -> tx.loginFailed(user, "BAD_CURRENT_PASSWORD"));
            throw ApiException.badRequest("WRONG_PASSWORD", "The current password is not correct");
        }
        return user;
    }

    public AuthResponse changePassword(ChangePasswordRequest request) {
        AuthenticatedUser me = CurrentUser.require();
        UserAuthView user = verifyCurrentPassword(request.currentPassword());
        passwords.requireStrong(request.newPassword(), me.email());
        if (request.newPassword().equals(request.currentPassword())) {
            throw ApiException.badRequest("WEAK_PASSWORD", "The new password must differ from the current one");
        }
        String newHash = passwords.hash(request.newPassword());
        return TenantContext.callAs(TenantContext.forOrg(user.orgId()), () -> tx.passwordChanged(user, newHash));
    }

    public void activate(ActivateRequest request) {
        passwords.requireStrong(request.password(), null);
        activation.activate(request.token(), passwords.hash(request.password()));
    }

    // ------------------------------------------------------------------------------------------- me

    public MeResponse me() {
        AuthenticatedUser me = CurrentUser.require();
        List<String> granted = permissions.permissionsOf(me.role()).stream().sorted().toList();
        return new MeResponse(UserSummary.of(me), granted);
    }

    private static ApiException invalidCredentials() {
        return ApiException.unauthorized("Invalid e-mail or password");
    }

    private static ApiException invalidRefresh() {
        return ApiException.unauthorized("The refresh token is invalid or has expired");
    }
}

package com.stressguard.auth;

import com.stressguard.shared.security.UserAuthentication;
import com.stressguard.users.UserAccounts;
import com.stressguard.users.UserAuthView;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

/**
 * Turns a valid token into the signed-in person. The signature only proves who the token was issued to;
 * the person, their role and the state of their organisation are read from the database on every request.
 * That is what makes a suspension, a role change or a password change take effect at once.
 */
@Component
class UserJwtConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final UserAccounts accounts;
    private final PermissionRegistry permissions;

    UserJwtConverter(UserAccounts accounts, PermissionRegistry permissions) {
        this.accounts = accounts;
        this.permissions = permissions;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        UUID userId;
        UUID orgId;
        try {
            userId = UUID.fromString(jwt.getSubject());
            orgId = UUID.fromString(jwt.getClaimAsString("org"));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new InvalidBearerTokenException("Malformed token");
        }
        UserAuthView user = accounts.find(userId, orgId)
                .filter(UserAuthView::mayUseService)
                .orElseThrow(() -> new InvalidBearerTokenException("The person is not allowed to use the service"));
        if (user.passwordChangedAt() != null && jwt.getIssuedAt() != null
                && jwt.getIssuedAt().isBefore(user.passwordChangedAt().truncatedTo(ChronoUnit.SECONDS))) {
            throw new InvalidBearerTokenException("The password was changed after this token was issued");
        }
        return new UserAuthentication(user.toPrincipal(), permissions.authoritiesOf(user.role()));
    }
}

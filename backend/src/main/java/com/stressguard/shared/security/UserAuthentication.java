package com.stressguard.shared.security;

import java.util.Collection;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

/** The authentication of a request whose bearer token was valid and whose person is still allowed in. */
public final class UserAuthentication extends AbstractAuthenticationToken {

    private final AuthenticatedUser user;

    public UserAuthentication(AuthenticatedUser user, Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.user = user;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public AuthenticatedUser getPrincipal() {
        return user;
    }

    @Override
    public String getName() {
        return user.userId().toString();
    }
}

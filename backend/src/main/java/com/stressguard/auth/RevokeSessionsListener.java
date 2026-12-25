package com.stressguard.auth;

import com.stressguard.shared.security.UserAccessRevoked;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** When a person is suspended, every login session of theirs ends (in the same transaction as the suspension). */
@Component
class RevokeSessionsListener {

    private final RefreshTokenStore tokens;

    RevokeSessionsListener(RefreshTokenStore tokens) {
        this.tokens = tokens;
    }

    @EventListener
    void on(UserAccessRevoked event) {
        tokens.revokeAllForUser(event.userId());
    }
}

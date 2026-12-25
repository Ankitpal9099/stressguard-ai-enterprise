package com.stressguard.users;

import com.stressguard.audit.AuditService;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.Tokens;
import com.stressguard.shared.tenant.TenantContext;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Completes an invitation: the invited person sets their own password with the activation token.
 * Not transactional itself, because it needs two different tenant contexts one after the other.
 */
@Service
public class UserActivationService {

    private final ActivationTx tx;

    public UserActivationService(ActivationTx tx) {
        this.tx = tx;
    }

    /** @param passwordHash the already hashed new password (hashing happens in the auth module) */
    public void activate(String token, String passwordHash) {
        String hash = Tokens.sha256(token);
        OneTimeTokenStore.Row row = TenantContext.callAs(TenantContext.forTokenLookup(hash), () -> tx.find(hash))
                .filter(r -> r.purpose().equals("ACTIVATION") && r.usedAt() == null && r.expiresAt().isAfter(Instant.now()))
                .orElseThrow(UserActivationService::invalid);
        TenantContext.runAs(TenantContext.forOrg(row.orgId()), () -> tx.complete(row, passwordHash));
    }

    private static ApiException invalid() {
        return ApiException.badRequest("INVALID_TOKEN", "This activation link is invalid or has expired");
    }

    @Component
    static class ActivationTx {
        private final OneTimeTokenStore tokens;
        private final UserAuthTx users;
        private final AuditService audit;

        ActivationTx(OneTimeTokenStore tokens, UserAuthTx users, AuditService audit) {
            this.tokens = tokens;
            this.users = users;
            this.audit = audit;
        }

        @Transactional(readOnly = true)
        Optional<OneTimeTokenStore.Row> find(String hash) {
            return tokens.findByHash(hash);
        }

        @Transactional
        void complete(OneTimeTokenStore.Row row, String passwordHash) {
            if (!tokens.markUsed(row.id()) || !users.activate(row.userId(), passwordHash, Instant.now())) {
                throw invalid(); // rolls back, so a token is not used up by a person who cannot be activated
            }
            audit.event("USER_ACTIVATED").org(row.orgId()).actor(row.userId()).entity("USER", row.userId()).save();
        }
    }
}

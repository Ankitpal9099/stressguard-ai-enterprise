package com.stressguard.users;

import com.stressguard.shared.security.Role;
import com.stressguard.shared.tenant.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * What the auth module may ask of the users module. The reading methods set their own tenant context, so
 * they are called WITHOUT an open transaction. The writing methods join the caller's transaction and need
 * the caller to have set the context first.
 */
@Service
public class UserAccounts {

    private final UserAuthTx tx;
    private final UserRepository users;

    public UserAccounts(UserAuthTx tx, UserRepository users) {
        this.tx = tx;
        this.users = users;
    }

    /** Finds a person by e-mail for sign-in. Two steps, because the organisation is not known before the e-mail. */
    public Optional<UserAuthView> findForLogin(String email) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("findForLogin must be called outside a transaction");
        }
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        Optional<UserAuthTx.LoginKey> key = TenantContext.callAs(TenantContext.forLogin(normalized), () -> tx.keyByEmail(normalized));
        return key.flatMap(k -> find(k.userId(), k.orgId()));
    }

    /** Loads a person (and the state of their organisation) inside their own organisation's context. */
    public Optional<UserAuthView> find(UUID userId, UUID orgId) {
        return TenantContext.callAs(TenantContext.forOrg(orgId), () -> tx.view(userId, orgId));
    }

    /** @return the new number of failed attempts in a row */
    @Transactional
    public int recordFailedLogin(UUID userId, int maxFailures, Duration lockFor) {
        return tx.addFailedLogin(userId, maxFailures, Instant.now().plus(lockFor));
    }

    @Transactional
    public void recordSuccessfulLogin(UUID userId) {
        tx.markSuccessfulLogin(userId);
    }

    @Transactional
    public void replacePassword(UUID userId, String passwordHash) {
        tx.replacePassword(userId, passwordHash, Instant.now());
    }

    /**
     * Creates the very first person of a new organisation (registration, bootstrap). The caller already runs
     * under {@code TenantContext.forOrg(orgId)} and the organisation row exists in the same transaction.
     */
    @Transactional
    public UUID createFirstUser(UUID orgId, String email, String displayName, Role role, String passwordHash) {
        UserAccount user = new UserAccount(orgId, email.strip().toLowerCase(Locale.ROOT), displayName.strip(), role,
                UserStatus.ACTIVE, null, null);
        user.setPasswordHash(passwordHash);
        users.saveAndFlush(user); // a taken e-mail address fails here with a 409
        return user.getId();
    }
}

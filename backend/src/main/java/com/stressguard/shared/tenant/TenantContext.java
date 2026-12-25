package com.stressguard.shared.tenant;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Who is asking the database. It is read by {@link TenantAwareDataSource} each time a connection is handed
 * out and is copied into PostgreSQL session settings, where the Row-Level Security policies read it.
 *
 * <p>It lives in a thread-local, so it must be set BEFORE a transaction begins (the connection is chosen at
 * that moment). An empty context means "nobody": every policy then hides every row (fail closed).
 *
 * @param orgId       the organisation of the signed-in person (the tenant)
 * @param platform    true only while a Super Admin runs an explicit platform operation, or at start-up
 * @param loginEmail  during login only: the one e-mail being looked up
 * @param lookupHash  while a token is used: the SHA-256 of the one token being looked up
 */
public record TenantContext(UUID orgId, boolean platform, String loginEmail, String lookupHash) {

    public static final TenantContext NONE = new TenantContext(null, false, null, null);

    private static final ThreadLocal<TenantContext> CURRENT = new ThreadLocal<>();

    public static TenantContext forOrg(UUID orgId) {
        return new TenantContext(Objects.requireNonNull(orgId, "orgId"), false, null, null);
    }

    public static TenantContext forLogin(String email) {
        return new TenantContext(null, false, Objects.requireNonNull(email, "email").toLowerCase(Locale.ROOT), null);
    }

    public static TenantContext forTokenLookup(String sha256Hex) {
        return new TenantContext(null, false, null, Objects.requireNonNull(sha256Hex, "sha256Hex"));
    }

    /** Platform scope. Only {@code PlatformAccess} (a Super Admin) and the start-up code may use it. */
    public static TenantContext platform(UUID orgId) {
        return new TenantContext(orgId, true, null, null);
    }

    public static TenantContext current() {
        TenantContext c = CURRENT.get();
        return c == null ? NONE : c;
    }

    /** Used by the web filter. Everything else should prefer {@link #callAs}. */
    public static void set(TenantContext context) {
        CURRENT.set(Objects.requireNonNull(context));
    }

    public static void clear() {
        CURRENT.remove();
    }

    /** Runs the action with the given context and puts the old one back afterwards. */
    public static <T> T callAs(TenantContext context, Supplier<T> action) {
        TenantContext previous = CURRENT.get();
        CURRENT.set(Objects.requireNonNull(context));
        try {
            return action.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    public static void runAs(TenantContext context, Runnable action) {
        callAs(context, () -> {
            action.run();
            return null;
        });
    }
}

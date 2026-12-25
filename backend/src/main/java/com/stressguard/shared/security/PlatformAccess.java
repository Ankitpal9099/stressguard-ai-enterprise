package com.stressguard.shared.security;

import com.stressguard.shared.tenant.TenantContext;
import java.util.function.Supplier;
import org.springframework.security.access.AccessDeniedException;

/**
 * The only door to platform-wide database access during a request. The Row-Level Security policies give
 * extra read rights to a context marked "platform"; this class marks it, and only for a Super Admin, and
 * only for the duration of the call. Everything else a Super Admin does is limited to their own tenant.
 */
public final class PlatformAccess {

    private PlatformAccess() {
    }

    public static <T> T call(Supplier<T> action) {
        AuthenticatedUser user = CurrentUser.require();
        if (user.role() != Role.SUPER_ADMIN) {
            throw new AccessDeniedException("Platform operations need the SUPER_ADMIN role");
        }
        return TenantContext.callAs(TenantContext.platform(user.orgId()), action);
    }
}

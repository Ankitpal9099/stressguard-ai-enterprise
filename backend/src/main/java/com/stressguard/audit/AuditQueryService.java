package com.stressguard.audit;

import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.security.PlatformAccess;
import com.stressguard.shared.web.PageResponse;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Reads the audit log. The organisation list is filtered twice: by the query and by the database policy.
 * This class is not transactional on purpose: the tenant context must be final before the reader's
 * transaction (and its connection) begins.
 */
@Service
public class AuditQueryService {

    private final AuditLogReader reader;

    public AuditQueryService(AuditLogReader reader) {
        this.reader = reader;
    }

    /** The audit log of the signed-in person's own organisation. */
    public PageResponse<AuditLogResponse> forOwnOrganization(String action, Instant from, Instant to, int page, int size) {
        UUID org = CurrentUser.require().orgId();
        return reader.read(org, action, from, to, page, size);
    }

    /** The audit log of the whole platform (Super Admin only). */
    public PageResponse<AuditLogResponse> forPlatform(String action, Instant from, Instant to, int page, int size) {
        return PlatformAccess.call(() -> reader.read(null, action, from, to, page, size));
    }
}

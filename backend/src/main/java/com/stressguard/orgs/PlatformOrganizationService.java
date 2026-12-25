package com.stressguard.orgs;

import com.stressguard.orgs.OrgDtos.OrganizationResponse;
import com.stressguard.shared.security.PlatformAccess;
import com.stressguard.shared.web.PageResponse;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The Super Admin's view of all organisations. Not transactional itself: {@link PlatformAccess} first sets the
 * platform context (and checks the role), and only then does {@link PlatformOrganizationOps} open its transaction.
 */
@Service
public class PlatformOrganizationService {

    private final PlatformOrganizationOps ops;

    public PlatformOrganizationService(PlatformOrganizationOps ops) {
        this.ops = ops;
    }

    public PageResponse<OrganizationResponse> list(int page, int size) {
        return PlatformAccess.call(() -> ops.list(page, size));
    }

    public OrganizationResponse get(UUID id) {
        return PlatformAccess.call(() -> ops.get(id));
    }

    public OrganizationResponse suspend(UUID id) {
        return PlatformAccess.call(() -> ops.setStatus(id, OrgStatus.SUSPENDED));
    }

    public OrganizationResponse reactivate(UUID id) {
        return PlatformAccess.call(() -> ops.setStatus(id, OrgStatus.ACTIVE));
    }
}

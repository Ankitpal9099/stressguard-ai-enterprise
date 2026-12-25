package com.stressguard.orgs;

import com.stressguard.audit.AuditService;
import com.stressguard.orgs.OrgDtos.OrganizationResponse;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.web.PageResponse;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class PlatformOrganizationOps {

    private final OrganizationRepository organizations;
    private final AuditService audit;

    PlatformOrganizationOps(OrganizationRepository organizations, AuditService audit) {
        this.organizations = organizations;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    PageResponse<OrganizationResponse> list(int page, int size) {
        return PageResponse.of(organizations.findAll(PageResponse.pageable(page, size, Sort.by("createdAt").descending())),
                OrganizationResponse::of);
    }

    @Transactional(readOnly = true)
    OrganizationResponse get(UUID id) {
        return OrganizationResponse.of(organizations.findById(id).orElseThrow(() -> ApiException.notFound("Organisation")));
    }

    @Transactional
    OrganizationResponse setStatus(UUID id, OrgStatus status) {
        Organization organization = organizations.findById(id).orElseThrow(() -> ApiException.notFound("Organisation"));
        if (organization.getType() == OrgType.PLATFORM) {
            throw ApiException.badRequest("PLATFORM_PROTECTED", "The platform organisation cannot be suspended");
        }
        organization.setStatus(status);
        organizations.saveAndFlush(organization);
        audit.event(status == OrgStatus.SUSPENDED ? "ORG_SUSPENDED" : "ORG_REACTIVATED")
                .org(id).entity("ORGANIZATION", id).save();
        return OrganizationResponse.of(organization);
    }
}

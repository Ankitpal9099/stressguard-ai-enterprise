package com.stressguard.orgs;

import com.stressguard.audit.AuditService;
import com.stressguard.orgs.OrgDtos.OrganizationResponse;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.security.OrgType;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrganizationService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final OrganizationRepository organizations;
    private final AuditService audit;

    public OrganizationService(OrganizationRepository organizations, AuditService audit) {
        this.organizations = organizations;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public OrganizationResponse current() {
        return OrganizationResponse.of(load(CurrentUser.require().orgId()));
    }

    @Transactional
    public OrganizationResponse rename(String name) {
        Organization organization = load(CurrentUser.require().orgId());
        String before = organization.getName();
        organization.setName(name.strip());
        organizations.saveAndFlush(organization);
        audit.event("ORG_UPDATED").entity("ORGANIZATION", organization.getId())
                .detail("from", before).detail("to", organization.getName()).save();
        return OrganizationResponse.of(organization);
    }

    /**
     * Creates a tenant. The caller must already run under {@code TenantContext.forOrg(id)}, because the
     * database only lets a context insert the organisation it belongs to.
     */
    @Transactional
    public Organization create(UUID id, String name, OrgType type) {
        Organization organization = new Organization(id, name.strip(), slugFor(name, type), type);
        return organizations.saveAndFlush(organization);
    }

    @Transactional(readOnly = true)
    public Organization load(UUID id) {
        return organizations.findById(id).orElseThrow(() -> ApiException.notFound("Organisation"));
    }

    static String slugFor(String name, OrgType type) {
        String suffix = HexFormat.of().formatHex(randomBytes(type == OrgType.PERSONAL ? 6 : 3));
        return switch (type) {
            case PLATFORM -> "platform";
            case PERSONAL -> "p-" + suffix;
            case COMPANY -> {
                String ascii = Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("[^\\p{ASCII}]", "");
                String base = ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
                if (base.length() > 60) {
                    base = base.substring(0, 60).replaceAll("-+$", "");
                }
                yield (base.isEmpty() ? "org" : base) + "-" + suffix;
            }
        };
    }

    private static byte[] randomBytes(int n) {
        byte[] bytes = new byte[n];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}

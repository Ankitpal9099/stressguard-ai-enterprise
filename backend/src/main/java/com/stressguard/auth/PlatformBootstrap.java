package com.stressguard.auth;

import com.stressguard.audit.AuditService;
import com.stressguard.orgs.OrganizationRepository;
import com.stressguard.orgs.OrganizationService;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.security.Emails;
import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Role;
import com.stressguard.shared.tenant.TenantContext;
import com.stressguard.users.UserAccounts;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the platform organisation and the first Super Admin, once, when stressguard.bootstrap.admin-email and
 * admin-password are set in the environment. There is no default account anywhere in the code or the database.
 */
@Component
class PlatformBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PlatformBootstrap.class);

    private final StressGuardProperties.Bootstrap settings;
    private final PasswordService passwords;
    private final Steps steps;

    PlatformBootstrap(StressGuardProperties properties, PasswordService passwords, Steps steps) {
        this.settings = properties.bootstrap();
        this.passwords = passwords;
        this.steps = steps;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (settings.adminEmail() == null || settings.adminEmail().isBlank()
                || settings.adminPassword() == null || settings.adminPassword().isBlank()) {
            log.info("No bootstrap admin configured; skipping");
            return;
        }
        if (TenantContext.callAs(TenantContext.platform(null), steps::platformExists)) {
            log.info("Platform organisation exists; bootstrap admin not needed");
            return;
        }
        String email = Emails.normalize(settings.adminEmail());
        passwords.requireStrong(settings.adminPassword(), email);
        String hash = passwords.hash(settings.adminPassword());
        UUID orgId = UUID.randomUUID();
        try {
            TenantContext.runAs(TenantContext.forOrg(orgId), () -> steps.create(orgId, email, settings.adminName(), hash));
            log.info("Created the platform organisation and the first Super Admin");
        } catch (DataIntegrityViolationException e) {
            log.info("Another instance created the platform organisation first; nothing to do");
        }
    }

    @Component
    static class Steps {
        private final OrganizationRepository organizations;
        private final OrganizationService organizationService;
        private final UserAccounts accounts;
        private final AuditService audit;

        Steps(OrganizationRepository organizations, OrganizationService organizationService, UserAccounts accounts,
              AuditService audit) {
            this.organizations = organizations;
            this.organizationService = organizationService;
            this.accounts = accounts;
            this.audit = audit;
        }

        @Transactional(readOnly = true)
        boolean platformExists() {
            return organizations.findBySlug("platform").isPresent();
        }

        @Transactional
        void create(UUID orgId, String email, String name, String hash) {
            organizationService.create(orgId, "StressGuard Platform", OrgType.PLATFORM);
            UUID userId = accounts.createFirstUser(orgId, email, name, Role.SUPER_ADMIN, hash);
            audit.event("BOOTSTRAP_ADMIN_CREATED").org(orgId).actor(userId).entity("USER", userId).save();
        }
    }
}

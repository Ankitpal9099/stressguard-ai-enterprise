package com.stressguard.orgs;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.OrgType;
import org.junit.jupiter.api.Test;

class SlugTest {

    @Test
    void companySlugIsUrlSafeLowerCaseWithRandomSuffix() {
        String slug = OrganizationService.slugFor("  Acme  Corp. (India) ", OrgType.COMPANY);
        assertThat(slug).matches("acme-corp-india-[0-9a-f]{6}");
    }

    @Test
    void twoCompaniesWithTheSameNameGetDifferentSlugs() {
        assertThat(OrganizationService.slugFor("Acme", OrgType.COMPANY)).isNotEqualTo(OrganizationService.slugFor("Acme", OrgType.COMPANY));
    }

    @Test
    void oddNamesStillGiveAValidSlug() {
        assertThat(OrganizationService.slugFor("\u00c9cole Sup\u00e9rieure", OrgType.COMPANY)).matches("[a-z0-9-]+-[0-9a-f]{6}");
        assertThat(OrganizationService.slugFor("!!!", OrgType.COMPANY)).matches("org-[0-9a-f]{6}");
        assertThat(OrganizationService.slugFor("x".repeat(500), OrgType.COMPANY).length()).isLessThanOrEqualTo(90);
    }

    @Test
    void personalAndPlatformSlugsDoNotContainTheName() {
        assertThat(OrganizationService.slugFor("Alice Smith", OrgType.PERSONAL)).matches("p-[0-9a-f]{12}");
        assertThat(OrganizationService.slugFor("Whatever", OrgType.PLATFORM)).isEqualTo("platform");
    }
}

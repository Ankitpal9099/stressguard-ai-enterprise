package com.stressguard.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.Emails;
import com.stressguard.shared.security.Tokens;
import com.stressguard.shared.tenant.TenantContext;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SharedUnitTest {

    // ------------------------------------------------------------------------------------------ tokens

    @Test
    void opaqueTokensAreLongRandomAndUrlSafe() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String token = Tokens.newOpaque();
            assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]+"); // 256 bits, no padding
            assertThat(seen.add(token)).as("no duplicates").isTrue();
        }
    }

    @Test
    void sha256MatchesTheKnownTestVector() {
        assertThat(Tokens.sha256("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(Tokens.sha256("abc")).hasSize(64);
    }

    // ------------------------------------------------------------------------------------------ e-mail

    @Test
    void emailsAreTrimmedLowerCasedAndAsciiOnly() {
        assertThat(Emails.normalize("  Alice@Example.TEST ")).isEqualTo("alice@example.test");
        assertThatThrownBy(() -> Emails.normalize("al\u00efce@example.test")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> Emails.normalize("a b@example.test")).isInstanceOf(ApiException.class);
    }

    // ----------------------------------------------------------------------------------- tenant context

    @Test
    void contextIsEmptyByDefaultAndRestoredAfterCallAs() {
        TenantContext.clear();
        UUID org = UUID.randomUUID();
        assertThat(TenantContext.current()).isEqualTo(TenantContext.NONE);

        String seen = TenantContext.callAs(TenantContext.forOrg(org), () -> TenantContext.current().orgId().toString());
        assertThat(seen).isEqualTo(org.toString());
        assertThat(TenantContext.current()).isEqualTo(TenantContext.NONE);
    }

    @Test
    void nestedContextsRestoreTheOuterOne() {
        UUID outer = UUID.randomUUID();
        UUID inner = UUID.randomUUID();
        TenantContext.runAs(TenantContext.forOrg(outer), () -> {
            TenantContext.runAs(TenantContext.forOrg(inner), () -> assertThat(TenantContext.current().orgId()).isEqualTo(inner));
            assertThat(TenantContext.current().orgId()).isEqualTo(outer);
        });
        assertThat(TenantContext.current()).isEqualTo(TenantContext.NONE);
    }

    @Test
    void contextIsRestoredEvenWhenTheActionThrows() {
        assertThatThrownBy(() -> TenantContext.runAs(TenantContext.forOrg(UUID.randomUUID()), () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.current()).isEqualTo(TenantContext.NONE);
    }

    @Test
    void contextDoesNotLeakIntoAnotherThread() throws Exception {
        TenantContext.set(TenantContext.forOrg(UUID.randomUUID()));
        try {
            TenantContext[] other = new TenantContext[1];
            Thread t = new Thread(() -> other[0] = TenantContext.current());
            t.start();
            t.join();
            assertThat(other[0]).isEqualTo(TenantContext.NONE);
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void loginContextLowerCasesTheEmail() {
        assertThat(TenantContext.forLogin("Bob@Example.TEST").loginEmail()).isEqualTo("bob@example.test");
    }
}

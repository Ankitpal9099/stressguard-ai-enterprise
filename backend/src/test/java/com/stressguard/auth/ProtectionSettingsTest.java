package com.stressguard.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * The Phase 1 safety settings, in one application context of their own: a small per-person limit, a tight limit
 * for the heavy calls, one trusted proxy, and the API description switched off.
 */
@TestPropertySource(properties = {
        "stressguard.security.api-requests-per-minute=10",
        "stressguard.security.sensitive-requests-per10-minutes=2",
        "stressguard.security.trusted-proxy-hops=1",
        "stressguard.cors.allowed-origins=https://web.example.test",
        "springdoc.api-docs.enabled=false",
        "springdoc.swagger-ui.enabled=false"})
class ProtectionSettingsTest extends IntegrationTest {

    @Test
    void aPersonWhoAsksTooOftenIsSlowedDownButOthersAreNot() {
        Account busy = registerIndividual("Busy");
        Account calm = registerIndividual("Calm");

        int refused = 0;
        Api.Res last = null;
        for (int i = 0; i < 14; i++) {
            last = api.get("/api/v1/auth/me", busy.access());
            if (last.status() == 429) {
                refused++;
            }
        }
        assertThat(refused).as("14 requests with a limit of 10 a minute").isEqualTo(4);
        assertThat(last.code()).isEqualTo("RATE_LIMITED");
        assertThat(Long.parseLong(last.header("Retry-After"))).isBetween(1L, 60L);
        assertThat(last.text("requestId")).isNotBlank();

        assertThat(api.get("/api/v1/auth/me", calm.access()).status()).as("another person is not affected").isEqualTo(200);
    }

    @Test
    void downloadingAllDataAndErasingAreLimitedMuchTighter() {
        Account p = registerIndividual("Heavy");

        assertThat(api.get("/api/v1/me/export", p.access()).status()).isEqualTo(200);
        assertThat(api.get("/api/v1/me/export", p.access()).status()).isEqualTo(200);
        Api.Res third = api.get("/api/v1/me/export", p.access());
        assertThat(third.status()).isEqualTo(429);
        assertThat(third.code()).isEqualTo("RATE_LIMITED");

        // the erasure has its own counter: two tries with a wrong password, then it is refused before the password is looked at
        Account q = registerIndividual("Heavy Two");
        Object wrong = api.map("password", "Definitely-Not-The-Password-1", "confirmation", "DELETE");
        assertThat(api.post("/api/v1/me/erasure", wrong, q.access()).status()).isEqualTo(400);
        assertThat(api.post("/api/v1/me/erasure", wrong, q.access()).status()).isEqualTo(400);
        assertThat(api.post("/api/v1/me/erasure", wrong, q.access()).status()).isEqualTo(429);
    }

    @Test
    void theAuditLogRecordsTheClientBehindTheProxyNotTheProxy() {
        String email = uniqueEmail("proxy");
        // the proxy appended the real client (203.0.113.9) at the end; the caller's own forged entry is ignored
        api.send(org.springframework.http.HttpMethod.POST, "/api/v1/auth/login",
                api.map("email", email, "password", "Wrong-Password-1"), null, "X-Forwarded-For", "6.6.6.6, 203.0.113.9");

        assertThat(Database.ownerQuery("SELECT ip FROM audit_logs WHERE action = 'LOGIN_FAILED' AND ip = '203.0.113.9'")).isNotEmpty();
        assertThat(Database.ownerQuery("SELECT ip FROM audit_logs WHERE ip = '6.6.6.6'")).isEmpty();
    }

    @Test
    void aPageOnTheAllowedAddressMayReadTheDownloadFileNameAndTheRetryTime() {
        Account p = registerIndividual("Cors");
        Api.Res r = api.send(org.springframework.http.HttpMethod.GET, "/api/v1/me/export", null, p.access(), "Origin", "https://web.example.test");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.header("Access-Control-Allow-Origin")).isEqualTo("https://web.example.test");
        assertThat(r.header("Access-Control-Expose-Headers")).contains("Content-Disposition").contains("Retry-After").contains("X-Request-Id");
    }

    @Test
    void theApiDescriptionAndTheSwaggerPageAreGoneWhenSwitchedOff() {
        Account p = registerIndividual("Docs");
        for (String path : new String[] {"/v3/api-docs", "/swagger-ui.html", "/swagger-ui/index.html"}) {
            assertThat(api.get(path, null).status()).as(path + " without a sign-in").isEqualTo(401);
            assertThat(api.get(path, p.access()).status()).as(path + " signed in").isEqualTo(404);
        }
        assertThat(api.get("/actuator/health", null).status()).as("health stays public for the host's checks").isEqualTo(200);
    }
}

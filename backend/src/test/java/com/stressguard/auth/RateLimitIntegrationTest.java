package com.stressguard.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Own application context with a low limit (5 per minute), so the limiter can be hit. */
@TestPropertySource(properties = "stressguard.security.auth-requests-per-minute=5")
class RateLimitIntegrationTest extends IntegrationTest {

    @Test
    void theSixthAuthRequestInAMinuteIsRefusedWithRetryAfter() {
        Api.Res last = null;
        int refused = 0;
        for (int i = 0; i < 8; i++) {
            last = api.post("/api/v1/auth/login", api.map("email", "nobody@example.test", "password", "Wrong-Password-1"),
                    null);
            if (last.status() == 429) {
                refused++;
            }
        }
        assertThat(refused).as("8 requests with a limit of 5 per minute").isEqualTo(3);
        assertThat(last.status()).isEqualTo(429);
        assertThat(last.code()).isEqualTo("RATE_LIMITED");
        assertThat(Long.parseLong(last.header("Retry-After"))).isBetween(1L, 60L);
        assertThat(last.text("requestId")).isNotBlank();
    }

    @Test
    void theLimitOnlyCoversTheAuthEndpoints() {
        // 20 calls to an ordinary protected endpoint (answered 401) are never rate limited
        for (int i = 0; i < 20; i++) {
            assertThat(api.get("/api/v1/branches", null).status()).isEqualTo(401);
        }
    }
}

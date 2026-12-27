package com.stressguard.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.FakeEngine;
import com.stressguard.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** Own application context WITHOUT an engine address and key: the application must start, and the analysis must say so. */
@SpringBootTest(properties = {
        "stressguard.security.jwt-secret=" + IntegrationTest.JWT_SECRET,
        "stressguard.security.auth-requests-per-minute=100000",
        "stressguard.invitations.expose-token=true",
        "stressguard.bootstrap.admin-email=" + IntegrationTest.PLATFORM_ADMIN_EMAIL,
        "stressguard.bootstrap.admin-password=" + IntegrationTest.PLATFORM_ADMIN_PASSWORD,
        "stressguard.ai-engine.url=",
        "stressguard.ai-engine.api-key="})
class AnalysisNotConfiguredTest extends AnalysisTestBase {

    @Test
    void withoutAnEngineTheApplicationStartsAndTheAnalysisAnswers503() {
        Account p = personWithMeasured(3);

        Api.Res r = analyse(p, null);

        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("ANALYSIS_NOT_CONFIGURED");
        assertThat(FakeEngine.calls()).isEmpty();
        assertThat(storedResults(p)).isZero();
        // nothing else is affected: the person can still store and read their summaries and their results
        assertThat(api.get(BASE + "/biometrics", p.access()).status()).isEqualTo(200);
        assertThat(api.get(BASE + "/predictions", p.access()).status()).isEqualTo(200);
    }
}

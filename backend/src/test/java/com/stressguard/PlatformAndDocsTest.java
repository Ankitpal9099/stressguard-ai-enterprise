package com.stressguard;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.IntegrationTest;
import org.junit.jupiter.api.Test;

class PlatformAndDocsTest extends IntegrationTest {

    @Test
    void theBootstrapAdminExistsOnceWithAHashedPasswordAndNoOtherDefaultAccountExists() {
        assertThat(Database.ownerCount("SELECT count(*) FROM users WHERE role_code = 'SUPER_ADMIN'")).isEqualTo(1);
        assertThat(Database.ownerCount("SELECT count(*) FROM organizations WHERE type = 'PLATFORM'")).isEqualTo(1);
        assertThat(Database.ownerQuery("SELECT password_hash FROM users WHERE role_code = 'SUPER_ADMIN'").get(0)).startsWith("$argon2id$");
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'BOOTSTRAP_ADMIN_CREATED'")).isEqualTo(1);
        assertThat(platformAdmin().role().name()).isEqualTo("SUPER_ADMIN");
    }

    @Test
    void healthIsPublicButRevealsNoDetail() {
        Api.Res health = api.get("/actuator/health", null);
        assertThat(health.status()).isEqualTo(200);
        assertThat(health.text("status")).isEqualTo("UP");
        assertThat(health.raw()).doesNotContain("jdbc").doesNotContain("postgres").doesNotContain("diskSpace");
    }

    @Test
    void otherActuatorEndpointsAreNotExposed() {
        for (String path : new String[] {"/actuator/env", "/actuator/beans", "/actuator/heapdump", "/actuator/metrics", "/actuator/mappings", "/actuator/loggers"}) {
            int status = api.get(path, null).status();
            assertThat(status).as(path).isIn(401, 403, 404);
            int asUser = api.get(path, registerIndividual("Actuator").access()).status();
            assertThat(asUser).as(path + " as a signed-in person").isIn(403, 404);
        }
    }

    @Test
    void theOpenApiDescriptionListsTheApiAndDeclaresBearerAuth() {
        Api.Res docs = api.get("/v3/api-docs", null);
        assertThat(docs.status()).isEqualTo(200);
        assertThat(docs.json().path("openapi").asString()).startsWith("3.");
        assertThat(docs.json().path("paths").size()).isGreaterThanOrEqualTo(20);
        assertThat(docs.json().path("components").path("securitySchemes").path("bearerAuth").path("scheme").asString()).isEqualTo("bearer");
        assertThat(docs.json().path("paths").has("/api/v1/auth/login")).isTrue();
        assertThat(docs.json().path("paths").has("/api/v1/users/{id}/suspend")).isTrue();
        // the public auth endpoints do not claim to need a token
        assertThat(docs.json().path("paths").path("/api/v1/auth/login").path("post").path("security").size()).isZero();
    }

    @Test
    void corsIsClosedUnlessAnOriginIsListed() {
        Api.Res preflight = api.send(org.springframework.http.HttpMethod.OPTIONS, "/api/v1/auth/login", null, null,
                "Origin", "https://evil.example", "Access-Control-Request-Method", "POST");
        assertThat(preflight.header("Access-Control-Allow-Origin")).isNull();
        assertThat(preflight.status()).isIn(401, 403);
    }
}

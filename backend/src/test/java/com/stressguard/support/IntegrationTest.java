package com.stressguard.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.Role;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base of every integration test: the real application, the real filter chain and a real PostgreSQL.
 * All subclasses share one Spring context (same settings), so the application starts only once.
 */
@SpringBootTest(properties = {
        "stressguard.security.jwt-secret=" + IntegrationTest.JWT_SECRET,
        "stressguard.security.auth-requests-per-minute=100000",
        "stressguard.security.api-requests-per-minute=100000",
        "stressguard.security.sensitive-requests-per10-minutes=100000",
        "stressguard.invitations.expose-token=true",
        "stressguard.bootstrap.admin-email=" + IntegrationTest.PLATFORM_ADMIN_EMAIL,
        "stressguard.bootstrap.admin-password=" + IntegrationTest.PLATFORM_ADMIN_PASSWORD,
        "stressguard.ai-engine.url=${stressguard.test.engine-url}",
        "stressguard.ai-engine.api-key=" + FakeEngine.KEY,
        "stressguard.ai-engine.requests-per-minute=100000"})
@AutoConfigureMockMvc
public abstract class IntegrationTest {

    public static final String JWT_SECRET = "test-only-signing-secret-0123456789-abcdef";
    public static final String PASSWORD = "Correct-Horse-Battery-9";
    public static final String PLATFORM_ADMIN_EMAIL = "root@platform.test";
    public static final String PLATFORM_ADMIN_PASSWORD = "Platform-Admin-Test-Pass-1";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", Database.POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> Database.APP);
        registry.add("spring.datasource.password", () -> Database.APP_PASSWORD);
        registry.add("spring.flyway.url", Database.POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", () -> Database.OWNER);
        registry.add("spring.flyway.password", () -> Database.OWNER_PASSWORD);
        // the AI engine is a stand-in on this machine (see FakeEngine); its address is only known at run time
        // (a test that needs NO engine writes its own @SpringBootTest properties; see AnalysisNotConfiguredTest)
        registry.add("stressguard.test.engine-url", FakeEngine::url);
    }

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JsonMapper json;

    protected Api api;

    @BeforeEach
    void createApi() {
        api = new Api(mvc, json);
    }

    // ------------------------------------------------------------------------------------ test accounts

    /** A signed-in test person. */
    public record Account(String email, String password, String access, String refresh, UUID userId, UUID orgId, Role role) {
        public Account withTokens(String newAccess, String newRefresh) {
            return new Account(email, password, newAccess, newRefresh, userId, orgId, role);
        }
    }

    protected static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
    }

    protected Account registerCompany(String name) {
        String email = uniqueEmail("admin");
        Api.Res r = api.post("/api/v1/auth/register", api.map("accountType", "ORGANIZATION", "displayName", name + " Admin",
                "email", email, "password", PASSWORD, "organizationName", name), null);
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return fromAuth(r, email, PASSWORD);
    }

    protected Account registerIndividual(String name) {
        String email = uniqueEmail("solo");
        Api.Res r = api.post("/api/v1/auth/register", api.map("accountType", "INDIVIDUAL", "displayName", name,
                "email", email, "password", PASSWORD), null);
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return fromAuth(r, email, PASSWORD);
    }

    /** Invites a person with the given role, activates them with the exposed token and signs them in. */
    protected Account addPerson(Account admin, Role role, UUID branchId, UUID departmentId) {
        String email = uniqueEmail(role.name().toLowerCase().replace('_', '-'));
        Api.Res invite = api.post("/api/v1/users", api.map("email", email, "displayName", role + " Person",
                "role", role.name(), "branchId", branchId, "departmentId", departmentId), admin.access());
        assertThat(invite.status()).as(invite.raw()).isEqualTo(201);
        String token = invite.json().path("activationToken").asString();
        assertThat(token).isNotBlank();
        Api.Res activate = api.post("/api/v1/auth/activate", api.map("token", token, "password", PASSWORD), null);
        assertThat(activate.status()).as(activate.raw()).isEqualTo(204);
        return login(email, PASSWORD);
    }

    protected Account login(String email, String password) {
        Api.Res r = api.post("/api/v1/auth/login", api.map("email", email, "password", password), null);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        return fromAuth(r, email, password);
    }

    protected Account platformAdmin() {
        return login(PLATFORM_ADMIN_EMAIL, PLATFORM_ADMIN_PASSWORD);
    }

    protected Account fromAuth(Api.Res r, String email, String password) {
        return new Account(email, password, r.text("accessToken"), r.text("refreshToken"),
                UUID.fromString(r.json().path("user").path("id").asString()),
                UUID.fromString(r.json().path("user").path("orgId").asString()),
                Role.valueOf(r.json().path("user").path("role").asString()));
    }

    protected UUID createBranch(Account admin, String name) {
        Api.Res r = api.post("/api/v1/branches", api.map("name", name + " " + UUID.randomUUID().toString().substring(0, 6)), admin.access());
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return UUID.fromString(r.text("id"));
    }

    protected UUID createDepartment(Account admin, String name, UUID branchId) {
        Api.Res r = api.post("/api/v1/departments", api.map("name", name + " " + UUID.randomUUID().toString().substring(0, 6),
                "branchId", branchId), admin.access());
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return UUID.fromString(r.text("id"));
    }
}

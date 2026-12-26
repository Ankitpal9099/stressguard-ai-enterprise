package com.stressguard.wellness;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * "API contract tests pass": what the API PROMISES, checked against what it really does.
 * (1) Every endpoint that exists is in the published OpenAPI description, and nothing is described that does not exist.
 * (2) Every failure, whatever its cause, has the same shape. (3) Every list has the same paging shape and limit.
 */
class ApiContractTest extends WellnessTestBase {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private Set<String> realEndpoints() {
        Set<String> real = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            if (handler.getBeanType().getName().startsWith("com.stressguard")) {
                for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                    for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                        real.add(method.name() + " " + pattern);
                    }
                }
            }
        });
        return real;
    }

    // ------------------------------------------------------------------------------------ (1) OpenAPI

    @Test
    void theOpenApiDescriptionListsExactlyTheEndpointsThatExist() {
        Api.Res docs = api.get("/v3/api-docs", null);
        assertThat(docs.status()).isEqualTo(200);

        Set<String> described = new TreeSet<>();
        docs.json().path("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            String method = op.getKey().toUpperCase(Locale.ROOT);
            if (Set.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(method)) {
                described.add(method + " " + path.getKey());
            }
        }));
        Set<String> real = realEndpoints();

        Set<String> undocumented = new TreeSet<>(real);
        undocumented.removeAll(described);
        Set<String> imaginary = new TreeSet<>(described);
        imaginary.removeAll(real);
        assertThat(undocumented).as("endpoints that exist but are not described").isEmpty();
        assertThat(imaginary).as("endpoints that are described but do not exist").isEmpty();
        assertThat(real.size()).as("the application has 42 endpoints").isEqualTo(42);
    }

    @Test
    void everyDescribedOperationSaysWhatItReturnsAndWhoMayCallIt() {
        Api.Res docs = api.get("/v3/api-docs", null);
        List<String> weak = new ArrayList<>();
        boolean globalBearer = docs.json().path("security").toString().contains("bearerAuth");
        assertThat(globalBearer).as("bearer authentication is the default").isTrue();
        Set<String> open = Set.of("/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout", "/api/v1/auth/activate");
        docs.json().path("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            var operation = op.getValue();
            String name = op.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey();
            if (operation.path("responses").size() == 0) {
                weak.add(name + ": no responses described");
            }
            boolean declaredOpen = operation.has("security") && operation.path("security").size() == 0;
            if (open.contains(path.getKey()) != declaredOpen) {
                weak.add(name + ": public/protected does not match the real security rules");
            }
        }));
        assertThat(weak).isEmpty();
    }

    @Test
    void theNewEndpointsDescribeTheirRequestBodies() {
        Api.Res docs = api.get("/v3/api-docs", null);
        var schemas = docs.json().path("components").path("schemas");
        for (String name : new String[] {"BiometricBatchRequest", "BiometricSample", "BatchResult", "DeviceRequest", "DeviceResponse", "ConsentRequest", "ConsentResponse", "DailySummaryResponse"}) {
            assertThat(schemas.has(name)).as("schema " + name).isTrue();
        }
        var sample = schemas.path("BiometricSample").path("properties");
        assertThat(sample.path("heartRateBpm").path("minimum").asInt()).isEqualTo(20);
        assertThat(sample.path("heartRateBpm").path("maximum").asInt()).isEqualTo(250);
        assertThat(schemas.path("BiometricSample").path("required").toString()).contains("recordedAt").contains("source");
        assertThat(schemas.path("BiometricBatchRequest").path("properties").path("records").path("maxItems").asInt()).isEqualTo(1000);
        assertThat(sample.path("source").path("enum").toString()).contains("MEASURED").contains("SIMULATED").contains("USER_ENTERED").contains("UNAVAILABLE");
    }

    // ------------------------------------------------------------------------------------ (2) one error format

    private void assertProblem(String what, Api.Res r, int expectedStatus, String expectedCode) {
        assertThat(r.status()).as(what + ": " + r.raw()).isEqualTo(expectedStatus);
        assertThat(r.header("Content-Type")).as(what).contains("json");
        var j = r.json();
        assertThat(j.path("status").asInt()).as(what + " status field").isEqualTo(expectedStatus);
        assertThat(j.path("title").asString()).as(what + " title").isNotBlank();
        assertThat(j.path("detail").asString()).as(what + " detail").isNotBlank();
        assertThat(j.path("code").asString()).as(what + " code").isEqualTo(expectedCode);
        assertThat(j.path("requestId").asString()).as(what + " requestId").isNotBlank();
        assertThat(j.path("timestamp").asString()).as(what + " timestamp").isNotBlank();
        Instant.parse(j.path("timestamp").asString());
        assertThat(r.header("X-Request-Id")).as(what + " header").isEqualTo(j.path("requestId").asString());
        // no stack traces, class names or SQL ever leave the server
        assertThat(r.raw()).as(what).doesNotContain("Exception").doesNotContain("org.springframework").doesNotContain("at com.").doesNotContain("SQL").doesNotContain("postgres");
    }

    @Test
    void everyKindOfFailureHasTheSameShape() {
        Account person = registerIndividual("Contract");
        giveConsent(person);
        UUID device = registerDevice(person, "Band", "BLE_HEART_RATE_BAND");
        String t = person.access();

        assertProblem("no token", api.get(BASE + "/devices", null), 401, "UNAUTHORIZED");
        assertProblem("bad token", api.get(BASE + "/devices", "not-a-token"), 401, "UNAUTHORIZED");
        assertProblem("wrong role", api.get(BASE + "/devices", superAdmin.access()), 403, "FORBIDDEN");
        assertProblem("unknown id", api.get(BASE + "/devices/" + UUID.randomUUID(), t), 404, "NOT_FOUND");
        assertProblem("id is not a uuid", api.get(BASE + "/devices/xyz", t), 400, "HTTP_400");
        assertProblem("validation", api.post(BASE + "/devices", api.map("name", ""), t), 400, "VALIDATION_FAILED");
        assertProblem("validation in a record", send(person, measured(device, minutesAgo(5), 999)), 400, "VALIDATION_FAILED");
        assertProblem("rule in a record", send(person, measured(UUID.randomUUID(), minutesAgo(5), 70)), 400, "VALIDATION_FAILED");
        assertProblem("conflict", registerTwice(t), 409, "NAME_TAKEN");
        assertProblem("consent needed", sendWithoutConsent(), 403, "CONSENT_REQUIRED");
        assertProblem("policy changed", api.put(BASE + "/consents/BIOMETRIC_PROCESSING", api.map("granted", true, "policyVersion", "9"), t), 409, "POLICY_VERSION_MISMATCH");
        assertProblem("malformed json", api.send(HttpMethod.POST, BASE + "/devices", "{name:", t), 400, "HTTP_400");
        assertProblem("wrong method", api.send(HttpMethod.DELETE, BASE + "/devices", null, t), 405, "HTTP_405");
        assertProblem("unknown path", api.get(BASE + "/nothing-here", t), 404, "HTTP_404");
    }

    private Api.Res registerTwice(String token) {
        api.post(BASE + "/devices", api.map("name", "Twin", "deviceType", "SMARTWATCH"), token);
        return api.post(BASE + "/devices", api.map("name", "Twin", "deviceType", "SMARTWATCH"), token);
    }

    private Api.Res sendWithoutConsent() {
        Account other = registerIndividual("Contract No Consent");
        return send(other, typedIn(minutesAgo(5), 70));
    }

    @Test
    void theRequestIdFromTheCallerIsEchoedAndAMissingOneIsCreated() {
        Account person = registerIndividual("Request Id");
        Api.Res own = api.send(HttpMethod.GET, BASE + "/devices", null, person.access(), "X-Request-Id", "caller-chosen-id-1");
        assertThat(own.header("X-Request-Id")).isEqualTo("caller-chosen-id-1");
        Api.Res made = api.get(BASE + "/devices", person.access());
        assertThat(made.header("X-Request-Id")).isNotBlank();
        Api.Res hostile = api.send(HttpMethod.GET, BASE + "/devices", null, person.access(), "X-Request-Id", "bad id\r\nX-Injected: 1 " + "x".repeat(200));
        assertThat(hostile.header("X-Request-Id")).as("a hostile id is replaced, not echoed").doesNotContain("Injected").hasSizeLessThanOrEqualTo(64);
        assertThat(hostile.header("X-Injected")).isNull();
    }

    // ------------------------------------------------------------------------------------ (3) one list format

    @Test
    void everyListEndpointHasTheSamePagingShapeAndTheSameLimit() {
        Account person = registerIndividual("Paging");
        Map<String, String> lists = new LinkedHashMap<>();
        for (String path : new String[] {"/devices", "/biometrics", "/biometrics/daily"}) {
            lists.put(path, person.access());
        }
        for (String path : new String[] {"/branches", "/departments", "/users", "/audit-logs"}) {
            lists.put(path, adminA.access());
        }
        for (String path : new String[] {"/platform/organizations", "/platform/audit-logs"}) {
            lists.put(path, superAdmin.access());
        }

        for (var list : lists.entrySet()) {
            String path = BASE + list.getKey();
            Api.Res r = api.get(path, list.getValue());
            assertThat(r.status()).as(path).isEqualTo(200);
            var j = r.json();
            for (String field : new String[] {"items", "page", "size", "totalItems", "totalPages"}) {
                assertThat(j.has(field)).as(path + " has " + field).isTrue();
            }
            assertThat(j.path("items").isArray()).as(path).isTrue();
            assertThat(j.path("page").asInt()).as(path).isZero();

            Api.Res huge = api.get(path + "?size=100000&page=-1", list.getValue());
            assertThat(huge.status()).as(path + " huge size").isEqualTo(200);
            assertThat(huge.json().path("size").asInt()).as(path + " size is capped").isLessThanOrEqualTo(100).isGreaterThanOrEqualTo(1);
            assertThat(huge.json().path("page").asInt()).as(path + " negative page").isZero();
            assertThat(huge.json().path("items").size()).as(path).isLessThanOrEqualTo(100);

            Api.Res zero = api.get(path + "?size=0", list.getValue());
            assertThat(zero.json().path("size").asInt()).as(path + " size 0").isGreaterThanOrEqualTo(1);
            assertThat(api.get(path + "?size=abc", list.getValue()).status()).as(path + " size is not a number").isEqualTo(400);
        }
    }

    @Test
    void totalsAddUpAcrossPages() {
        Account person = registerIndividual("Totals");
        for (int i = 0; i < 7; i++) {
            registerDevice(person, "Dev " + i, "SMARTWATCH");
        }
        Set<String> seen = new TreeSet<>();
        int pages = api.get(BASE + "/devices?size=3", person.access()).json().path("totalPages").asInt();
        assertThat(pages).isEqualTo(3);
        for (int page = 0; page < pages; page++) {
            Api.Res r = api.get(BASE + "/devices?size=3&page=" + page, person.access());
            assertThat(r.json().path("totalItems").asInt()).isEqualTo(7);
            r.json().path("items").forEach(i -> assertThat(seen.add(i.path("id").asString())).as("no device appears on two pages").isTrue());
        }
        assertThat(seen).hasSize(7);
        assertThat(api.get(BASE + "/devices?size=3&page=3", person.access()).json().path("items").size()).as("past the end: empty, not an error").isZero();
    }
}

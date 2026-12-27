package com.stressguard.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stressguard.biometrics.BiometricDtos.BiometricResponse;
import com.stressguard.biometrics.BiometricSource;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.config.StressGuardProperties.AiEngine;
import com.stressguard.shared.error.ApiException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The engine client on its own, against small throw-away servers: what it refuses to configure, what it sends, and what it does
 * when the other side is slow, absent, hostile or simply wrong. No Spring: these cases are easier to provoke directly.
 */
class AiEngineClientTest {

    private static final String KEY = "client-test-key-0123456789-abcdefghijkl";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final List<HttpServer> servers = new ArrayList<>();

    @AfterEach
    void stopServers() {
        servers.forEach(s -> s.stop(0));
    }

    private HttpServer serve(HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", handler);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        servers.add(server);
        return server;
    }

    private static String url(HttpServer s) {
        return "http://127.0.0.1:" + s.getAddress().getPort();
    }

    private static AiEngineClient client(String url, String key, Duration readTimeout) {
        return new AiEngineClient(new StressGuardProperties(null, null, null, null, null, null,
                new AiEngine(url, key, Duration.ofSeconds(2), readTimeout, 12000, 6)), JSON);
    }

    private static void reply(HttpExchange e, int status, byte[] body) throws IOException {
        e.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            e.getResponseBody().write(body);
        }
        e.close();
    }

    private static BiometricResponse row() {
        return new BiometricResponse(UUID.randomUUID(), Instant.parse("2026-12-25T10:00:00Z"), 60, BiometricSource.MEASURED, UUID.randomUUID(),
                72, new BigDecimal("45.2"), new BigDecimal("14.1"), new BigDecimal("33.4"), new BigDecimal("0.80"), 0, new BigDecimal("0.90"),
                Instant.parse("2026-12-25T10:05:00Z"));
    }

    // ------------------------------------------------------------------------------------ what it refuses to start with

    @Test
    void anUnsafeOrHalfGivenConfigurationIsRefusedAtStartWithoutRevealingTheKey() {
        String secret = "do-not-print-this-key-0123456789-abcdefgh";
        assertThatThrownBy(() -> client("http://engine.example.com", secret, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("https").hasMessageNotContaining(secret);
        assertThatThrownBy(() -> client("https://engine.example.com", "", Duration.ofSeconds(5)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("together");
        assertThatThrownBy(() -> client("", secret, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("together").hasMessageNotContaining(secret);
        assertThatThrownBy(() -> client("https://engine.example.com", "too-short", Duration.ofSeconds(5)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("32").hasMessageNotContaining("too-short");
        for (String bad : new String[] {"ftp://engine.example.com", "engine.example.com", "https://user:pw@engine.example.com",
                "https://engine.example.com/?key=1", "https://engine.example.com/#x", "https://", "not a url"}) {
            assertThatThrownBy(() -> client(bad, secret, Duration.ofSeconds(5))).as(bad).isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining(secret);
        }
    }

    @Test
    void goodAddressesAreAcceptedAndTheCallAddressIsBuiltCorrectly() {
        assertThat(client("https://engine.example.com", KEY, Duration.ofSeconds(5)).configured()).isTrue();
        assertThat(client("", "", Duration.ofSeconds(5)).configured()).as("neither given: simply off").isFalse();
        assertThat(client("  ", " ", Duration.ofSeconds(5)).configured()).isFalse();

        assertThat(AiEngineClient.analyzeUri("https://engine.example.com")).isEqualTo(URI.create("https://engine.example.com/v1/analyze"));
        assertThat(AiEngineClient.analyzeUri("https://engine.example.com/")).isEqualTo(URI.create("https://engine.example.com/v1/analyze"));
        assertThat(AiEngineClient.analyzeUri("https://engine.example.com/ai")).isEqualTo(URI.create("https://engine.example.com/ai/v1/analyze"));
        assertThat(AiEngineClient.analyzeUri("https://engine.example.com:8443/ai/")).isEqualTo(URI.create("https://engine.example.com:8443/ai/v1/analyze"));
        for (String local : new String[] {"http://localhost:8000", "http://127.0.0.1:8000", "http://[::1]:8000", "http://LOCALHOST:8000"}) {
            assertThat(AiEngineClient.analyzeUri(local).getPath()).as(local).isEqualTo("/v1/analyze");
        }
    }

    @Test
    void theSettingsNeverPrintTheirKey() {
        AiEngine settings = new AiEngine("https://engine.example.com", KEY, Duration.ofSeconds(3), Duration.ofSeconds(30), 12000, 6);
        assertThat(settings.toString()).doesNotContain(KEY).contains("hidden").contains("engine.example.com");
        assertThat(new AiEngine("", "", null, null, 12000, 6).toString()).contains("(none)");
    }

    // ------------------------------------------------------------------------------------ what it sends

    @Test
    void theRequestHasNoIdentityAndTheKeyIsOnlyInTheHeader() throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer server = serve(e -> {
            seen.add(e.getRequestMethod() + " " + e.getRequestURI() + " key=" + e.getRequestHeaders().getFirst("X-Api-Key")
                    + " body=" + new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(e, 200, "{\"status\":\"OK\"}".getBytes(StandardCharsets.UTF_8));
        });
        BiometricResponse r = row();

        JsonNode answer = client(url(server), KEY, Duration.ofSeconds(5)).analyze(List.of(r), Instant.parse("2026-12-25T10:30:00Z"));

        assertThat(answer.path("status").asString()).isEqualTo("OK");
        assertThat(seen).hasSize(1);
        String call = seen.get(0);
        assertThat(call).startsWith("POST /v1/analyze key=" + KEY + " body=");
        assertThat(call.substring(0, call.indexOf(" body="))).as("the key is not in the address").doesNotContain("?");
        String body = call.substring(call.indexOf(" body=") + 6);
        assertThat(body).doesNotContain(r.id().toString()).doesNotContain(r.deviceId().toString()).doesNotContain("receivedAt")
                .doesNotContain("deviceId").doesNotContain(KEY);
        JsonNode sent = JSON.readTree(body).path("records").get(0);
        assertThat(sent.path("recordedAt").asString()).isEqualTo("2026-12-25T10:00:00Z");
        assertThat(sent.path("source").asString()).isEqualTo("MEASURED");
        assertThat(sent.path("heartRateBpm").asInt()).isEqualTo(72);
        assertThat(sent.path("hrvRmssdMs").isNumber()).as("numbers stay numbers").isTrue();
        assertThat(sent.path("hrvRmssdMs").decimalValue()).isEqualByComparingTo("45.2");
        assertThat(sent.path("steps").asInt()).isZero();
        assertThat(JSON.readTree(body).path("asOf").asString()).isEqualTo("2026-12-25T10:30:00Z");
    }

    @Test
    void aGapIsSentAsAGapWithoutValues() {
        BiometricResponse gap = new BiometricResponse(UUID.randomUUID(), Instant.parse("2026-12-25T10:01:00Z"), 60, BiometricSource.UNAVAILABLE,
                null, null, null, null, null, null, null, null, Instant.parse("2026-12-25T10:05:00Z"));
        JsonNode sent = client("https://engine.example.com", KEY, Duration.ofSeconds(5)).requestBody(List.of(gap), Instant.now()).path("records").get(0);
        List<String> names = new ArrayList<>();
        sent.propertyNames().forEach(names::add);
        assertThat(names).containsExactlyInAnyOrder("recordedAt", "source", "windowSeconds");
        assertThat(sent.path("source").asString()).isEqualTo("UNAVAILABLE");
    }

    // ------------------------------------------------------------------------------------ what it does when the other side misbehaves

    @Test
    void anEngineThatIsNotThereIsAnErrorNotAHang() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            closedPort = s.getLocalPort();
        }
        long start = System.nanoTime();
        assertThatThrownBy(() -> client("http://127.0.0.1:" + closedPort, KEY, Duration.ofSeconds(5)).analyze(List.of(row()), Instant.now()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status().value()).isEqualTo(503);
                    assertThat(e.code()).isEqualTo("ANALYSIS_UNAVAILABLE");
                    assertThat(e.getMessage()).doesNotContain(String.valueOf(closedPort)).doesNotContain("127.0.0.1");
                });
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void aSlowAnswerIsGivenUpAfterTheTimeLimit() throws Exception {
        HttpServer server = serve(e -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            reply(e, 200, "{}".getBytes(StandardCharsets.UTF_8));
        });
        long start = System.nanoTime();
        assertThatThrownBy(() -> client(url(server), KEY, Duration.ofMillis(500)).analyze(List.of(row()), Instant.now()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("ANALYSIS_UNAVAILABLE"));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_800));
    }

    @Test
    void aRedirectIsNeverFollowedSoTheKeyCannotTravelOn() throws Exception {
        AtomicInteger hitsOnTheOtherServer = new AtomicInteger();
        List<String> keysSeenThere = new CopyOnWriteArrayList<>();
        HttpServer elsewhere = serve(e -> {
            hitsOnTheOtherServer.incrementAndGet();
            keysSeenThere.add(String.valueOf(e.getRequestHeaders().getFirst("X-Api-Key")));
            reply(e, 200, "{\"status\":\"OK\"}".getBytes(StandardCharsets.UTF_8));
        });
        HttpServer redirecting = serve(e -> {
            e.getResponseHeaders().add("Location", url(elsewhere) + "/v1/analyze");
            reply(e, 307, new byte[0]);
        });

        assertThatThrownBy(() -> client(url(redirecting), KEY, Duration.ofSeconds(5)).analyze(List.of(row()), Instant.now()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("ANALYSIS_BAD_RESPONSE"));
        assertThat(hitsOnTheOtherServer.get()).as("the redirect target was never called").isZero();
        assertThat(keysSeenThere).isEmpty();
    }

    @Test
    void anAnswerThatIsTooLargeIsRefused() throws Exception {
        byte[] huge = new byte[3 * 1024 * 1024];
        java.util.Arrays.fill(huge, (byte) ' ');
        HttpServer server = serve(e -> reply(e, 200, huge));
        assertThatThrownBy(() -> client(url(server), KEY, Duration.ofSeconds(10)).analyze(List.of(row()), Instant.now()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("ANALYSIS_BAD_RESPONSE"));
    }

    @Test
    void errorAnswersAreMappedAndTheirTextIsNeverPassedOn() throws Exception {
        String marker = "ENGINE-INTERNAL-TEXT-777";
        AtomicInteger status = new AtomicInteger(500);
        HttpServer server = serve(e -> reply(e, status.get(), ("{\"code\":\"BOOM\",\"detail\":\"" + marker + "\"}").getBytes(StandardCharsets.UTF_8)));
        AiEngineClient client = client(url(server), KEY, Duration.ofSeconds(5));

        for (int s : new int[] {500, 502, 503, 504}) {
            status.set(s);
            assertThatThrownBy(() -> client.analyze(List.of(row()), Instant.now())).as("http " + s)
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.status().value()).isEqualTo(503);
                        assertThat(e.getMessage()).doesNotContain(marker);
                    });
        }
        for (int s : new int[] {301, 400, 401, 403, 404, 413, 422}) {
            status.set(s);
            assertThatThrownBy(() -> client.analyze(List.of(row()), Instant.now())).as("http " + s)
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.status().value()).isEqualTo(502);
                        assertThat(e.code()).isEqualTo("ANALYSIS_BAD_RESPONSE");
                        assertThat(e.getMessage()).doesNotContain(marker);
                    });
        }
    }
}

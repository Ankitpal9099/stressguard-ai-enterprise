package com.stressguard.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * A stand-in for the AI engine: a real HTTP server on this machine that answers like the real service. Its answers are
 * recordings of the REAL engine (src/test/resources/engine/*.json, made by running the Python engine on made-up people), not
 * answers invented for the test, so the Java side is tested against the real contract. Like the real engine it checks the
 * key (401 without it), and it records every call: what the backend sends is as much under test as what it does with the answer.
 *
 * <p>One instance for the whole test run (all test classes share one Spring context, so one address).
 */
public final class FakeEngine {

    public static final String KEY = "fake-engine-key-for-tests-0123456789abcdef";

    /** What the backend sent: the path, the headers (names in lower case) and the body. */
    public record Call(String method, String path, Map<String, String> headers, String body) {
    }

    /** What the fake answers. delayMillis lets a test provoke a time-out. */
    public record Reply(int status, String body, long delayMillis) {
    }

    private static final HttpServer SERVER;
    private static final List<Call> CALLS = new CopyOnWriteArrayList<>();
    private static volatile Reply fixedReply;
    private static volatile Runnable onCall;
    private static volatile long delayMillis;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            SERVER.createContext("/", FakeEngine::handle);
            SERVER.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "fake-engine");
                t.setDaemon(true);
                return t;
            }));
            SERVER.start();
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private FakeEngine() {
    }

    public static String url() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    /** Back to the normal behaviour: a good answer of the right data family. Call it at the start of every test. */
    public static void reset() {
        CALLS.clear();
        fixedReply = null;
        onCall = null;
        delayMillis = 0;
    }

    public static List<Call> calls() {
        return List.copyOf(CALLS);
    }

    public static Call lastCall() {
        List<Call> calls = calls();
        return calls.isEmpty() ? null : calls.get(calls.size() - 1);
    }

    /** Every call from now on gets this answer. */
    public static void reply(int status, String body) {
        fixedReply = new Reply(status, body, 0);
    }

    public static void replyFixture(String name) {
        reply(200, fixture(name));
    }

    public static void delayEveryAnswerBy(long millis) {
        delayMillis = millis;
    }

    /** Runs while a call is being served: the backend is waiting for the answer at that moment. */
    public static void whileServing(Runnable action) {
        onCall = action;
    }

    public static String fixture(String name) {
        try (InputStream in = FakeEngine.class.getResourceAsStream("/engine/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test fixture engine/" + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            Map<String, String> headers = new TreeMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), String.join(",", v)));
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Call call = new Call(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers, body);
            CALLS.add(call);

            Runnable hook = onCall;
            if (hook != null) {
                hook.run();
            }
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            int status;
            String answer;
            if (!"POST".equals(call.method()) || !"/v1/analyze".equals(call.path())) {
                status = 404;
                answer = "{\"code\":\"NOT_FOUND\"}";
            } else if (!KEY.equals(headers.get("x-api-key"))) {
                status = 401;
                answer = "{\"code\":\"UNAUTHORIZED\"}";
            } else if (fixedReply != null) {
                status = fixedReply.status();
                answer = fixedReply.body();
            } else {
                status = 200;
                // the engine answers in the family it was given; a request with simulated readings gets the simulated recording
                answer = fixture(body.contains("\"source\":\"SIMULATED\"") ? "analyze-ok.json" : "analyze-ok-measured.json");
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}

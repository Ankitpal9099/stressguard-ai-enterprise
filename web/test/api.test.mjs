import test from "node:test";
import assert from "node:assert/strict";
import { ApiError, createApi, memoryStorage } from "../js/api.js";

const BASE = "https://api.example.test/api/v1";
const HEALTH = "https://api.example.test/actuator/health";
const json = (status, body, headers = {}) => new Response(body === undefined ? null : JSON.stringify(body), { status, headers: { "Content-Type": "application/json", ...headers } });

/** A fake network: `routes` answers by "METHOD /path" and every call is recorded. */
function fakeNet(routes) {
  const calls = [];
  const fetchImpl = async (url, init) => {
    const u = new URL(url);
    const key = `${init.method} ${u.pathname}`;
    calls.push({ key, url, init, body: init.body ? JSON.parse(init.body) : undefined, auth: init.headers.Authorization });
    const route = routes[key];
    if (!route) throw new Error("unexpected call " + key);
    return typeof route === "function" ? route(calls[calls.length - 1], calls) : route;
  };
  return { fetchImpl, calls };
}

const tokens = (n) => ({ accessToken: "access-" + n, refreshToken: "refresh-" + n, tokenType: "Bearer", expiresIn: 900, user: { id: "u1", displayName: "Demo", email: "demo@example.test" } });
const make = (routes, extra = {}) => {
  const net = fakeNet(routes);
  const ended = [];
  const storage = memoryStorage();
  const api = createApi({ apiBase: BASE, healthUrl: HEALTH, fetchImpl: net.fetchImpl, storage, onSessionEnded: (w) => ended.push(w), ...extra });
  return { api, net, ended, storage };
};

test("signing in keeps the tokens for this tab and sends the access token as a bearer header, never in the address", async () => {
  const { api, net, storage } = make({
    "POST /api/v1/auth/login": json(200, tokens(1)),
    "GET /api/v1/consents": json(200, { items: [], currentPolicyVersion: "1" }),
  });
  const user = await api.login({ email: "demo@example.test", password: "a made up password" });
  assert.equal(user.displayName, "Demo");
  assert.ok(api.hasSession());
  assert.deepEqual(JSON.parse(storage.getItem("stressguard.session")), { accessToken: "access-1", refreshToken: "refresh-1" });
  await api.consents();
  const call = net.calls[1];
  assert.equal(call.auth, "Bearer access-1");
  for (const c of net.calls) assert.ok(!c.url.includes("access-1") && !c.url.includes("refresh-1"), "no token in an address");
  assert.equal(call.init.credentials, "omit");
  assert.equal(call.init.redirect, "error");
  assert.equal(call.init.cache, "no-store");
  assert.equal(net.calls[0].auth, undefined, "the sign-in call itself carries no token");
});

test("a call without a session fails at once and sends nothing", async () => {
  const { api, net } = make({});
  await assert.rejects(api.consents(), (e) => e instanceof ApiError && e.status === 401 && e.code === "UNAUTHORIZED");
  assert.equal(net.calls.length, 0);
});

test("a 401 renews the token once and repeats the call; the new refresh token replaces the old one", async () => {
  let consentCalls = 0;
  const { api, net, storage } = make({
    "POST /api/v1/auth/login": json(200, tokens(1)),
    "POST /api/v1/auth/refresh": json(200, tokens(2)),
    "GET /api/v1/consents": () => (++consentCalls === 1 ? json(401, { status: 401, code: "UNAUTHORIZED" }) : json(200, { items: [], currentPolicyVersion: "1" })),
  });
  await api.login({ email: "a@example.test", password: "x" });
  const res = await api.consents();
  assert.equal(res.currentPolicyVersion, "1");
  const keys = net.calls.map((c) => c.key);
  assert.deepEqual(keys, ["POST /api/v1/auth/login", "GET /api/v1/consents", "POST /api/v1/auth/refresh", "GET /api/v1/consents"]);
  assert.deepEqual(net.calls[2].body, { refreshToken: "refresh-1" });
  assert.equal(net.calls[3].auth, "Bearer access-2");
  assert.equal(JSON.parse(storage.getItem("stressguard.session")).refreshToken, "refresh-2");
});

test("two calls that both get 401 share ONE renewal (a refresh token works only once)", async () => {
  const { api, net } = make({
    "POST /api/v1/auth/login": json(200, tokens(1)),
    "POST /api/v1/auth/refresh": async () => { await new Promise((r) => setTimeout(r, 20)); return json(200, tokens(2)); },
    "GET /api/v1/consents": (c) => (c.auth === "Bearer access-1" ? json(401, { code: "UNAUTHORIZED" }) : json(200, { items: [], currentPolicyVersion: "1" })),
    "GET /api/v1/predictions": (c) => (c.auth === "Bearer access-1" ? json(401, { code: "UNAUTHORIZED" }) : json(200, { items: [], page: 0, size: 5, totalItems: 0, totalPages: 0 })),
  });
  await api.login({ email: "a@example.test", password: "x" });
  const [a, b] = await Promise.all([api.consents(), api.predictions({ page: 0, size: 5 })]);
  assert.equal(a.currentPolicyVersion, "1");
  assert.equal(b.totalItems, 0);
  assert.equal(net.calls.filter((c) => c.key === "POST /api/v1/auth/refresh").length, 1);
});

test("when the renewal fails the session is ended and the screen is told", async () => {
  const { api, ended, storage } = make({
    "POST /api/v1/auth/login": json(200, tokens(1)),
    "GET /api/v1/consents": json(401, { code: "UNAUTHORIZED" }),
    "POST /api/v1/auth/refresh": json(401, { code: "UNAUTHORIZED" }),
  });
  await api.login({ email: "a@example.test", password: "x" });
  await assert.rejects(api.consents(), (e) => e.status === 401);
  assert.deepEqual(ended, ["expired"]);
  assert.equal(storage.getItem("stressguard.session"), null);
  assert.equal(api.hasSession(), false);
});

test("a 401 right after a successful renewal is passed on, not looped", async () => {
  const { api, net } = make({
    "POST /api/v1/auth/login": json(200, tokens(1)),
    "POST /api/v1/auth/refresh": json(200, tokens(2)),
    "GET /api/v1/consents": json(401, { code: "UNAUTHORIZED" }),
  });
  await api.login({ email: "a@example.test", password: "x" });
  await assert.rejects(api.consents(), (e) => e.status === 401);
  assert.equal(net.calls.filter((c) => c.key === "GET /api/v1/consents").length, 2);
});

test("errors carry the server's code, request id, field list and Retry-After", async () => {
  const { api } = make({
    "POST /api/v1/auth/register": json(400, { status: 400, code: "VALIDATION_FAILED", detail: "The request is not valid", requestId: "req-1", errors: [{ field: "password", message: "too short" }] }),
    "POST /api/v1/auth/login": json(429, { status: 429, code: "RATE_LIMITED", requestId: "req-2" }, { "Retry-After": "17" }),
  });
  await assert.rejects(api.register({ displayName: "A", email: "a@example.test", password: "x" }), (e) => e.code === "VALIDATION_FAILED" && e.requestId === "req-1" && e.errors[0].field === "password");
  await assert.rejects(api.login({ email: "a@example.test", password: "x" }), (e) => e.status === 429 && e.retryAfter === 17);
});

test("an answer that is not JSON (an HTML error page of a proxy) still becomes a clean error", async () => {
  const { api } = make({ "POST /api/v1/auth/login": new Response("<html>Bad gateway</html>", { status: 502, headers: { "Content-Type": "text/html" } }) });
  await assert.rejects(api.login({ email: "a@example.test", password: "x" }), (e) => e instanceof ApiError && e.status === 502 && e.code === null && e.detail === null);
});

test("no connection and no answer in time are told apart", async () => {
  const down = createApi({ apiBase: BASE, healthUrl: HEALTH, fetchImpl: async () => { throw new TypeError("Failed to fetch"); }, storage: memoryStorage() });
  await assert.rejects(down.login({ email: "a@example.test", password: "x" }), (e) => e.network === true && e.timeout === false);
  const slow = createApi({
    apiBase: BASE, healthUrl: HEALTH, storage: memoryStorage(), timeoutMs: 30,
    fetchImpl: (url, init) => new Promise((_, reject) => init.signal.addEventListener("abort", () => reject(Object.assign(new Error("aborted"), { name: "AbortError" })))),
  });
  await assert.rejects(slow.login({ email: "a@example.test", password: "x" }), (e) => e.timeout === true && e.network === false);
});

test("signing out forgets the session even when the server cannot be reached, and sends the refresh token to end it", async () => {
  const { api, net, storage } = make({
    "POST /api/v1/auth/login": json(200, tokens(1)),
    "POST /api/v1/auth/logout": () => { throw new TypeError("offline"); },
  });
  await api.login({ email: "a@example.test", password: "x" });
  await api.logout();
  assert.equal(storage.getItem("stressguard.session"), null);
  assert.deepEqual(net.calls[1].body, { refreshToken: "refresh-1" });
});

test("resuming a session renews the tokens and returns the person; a dead session returns an error", async () => {
  const net = fakeNet({
    "POST /api/v1/auth/refresh": json(200, tokens(5)),
    "GET /api/v1/auth/me": json(200, { user: { id: "u1", displayName: "Demo" }, permissions: [] }),
  });
  const storage = memoryStorage();
  storage.setItem("stressguard.session", JSON.stringify({ accessToken: "old", refreshToken: "refresh-4" }));
  const api = createApi({ apiBase: BASE, healthUrl: HEALTH, fetchImpl: net.fetchImpl, storage });
  assert.equal((await api.resume()).displayName, "Demo");
  assert.equal(JSON.parse(storage.getItem("stressguard.session")).refreshToken, "refresh-5");
  const empty = createApi({ apiBase: BASE, healthUrl: HEALTH, fetchImpl: net.fetchImpl, storage: memoryStorage() });
  assert.equal(await empty.resume(), null);
});

test("a damaged stored session is ignored, not trusted", async () => {
  const storage = memoryStorage();
  storage.setItem("stressguard.session", "{not json");
  const api = createApi({ apiBase: BASE, healthUrl: HEALTH, fetchImpl: async () => { throw new Error("no call expected"); }, storage });
  assert.equal(api.hasSession(), false);
  storage.setItem("stressguard.session", JSON.stringify({ accessToken: 5 }));
  assert.equal(api.hasSession(), false);
});

test("the calls the screen makes use the right method, path and body", async () => {
  const ok = (body) => json(200, body);
  const { api, net } = make({
    "POST /api/v1/auth/login": json(200, tokens(1)),
    "PUT /api/v1/consents/STRESS_ANALYSIS": ok({ purpose: "STRESS_ANALYSIS", granted: true }),
    "POST /api/v1/devices": json(201, { id: "d1" }),
    "GET /api/v1/devices": ok({ items: [] }),
    "POST /api/v1/biometrics": json(201, { received: 1, accepted: 1, duplicates: 0 }),
    "GET /api/v1/biometrics": ok({ items: [], totalItems: 0 }),
    "POST /api/v1/analyses": json(201, { status: "OK" }),
    "GET /api/v1/predictions": ok({ items: [] }),
    "DELETE /api/v1/predictions": ok({ deleted: 2 }),
  });
  await api.login({ email: "a@example.test", password: "x" });
  await api.setConsent("STRESS_ANALYSIS", true, "1");
  await api.createDevice("Browser demo (made up)", "SIMULATOR");
  await api.devices({ size: 100 });
  await api.sendSummaries([{ recordedAt: "2026-12-27T10:00:00Z" }]);
  await api.summaries({ source: "SIMULATED", size: 1 });
  await api.analyse("SIMULATED");
  await api.predictions({ page: 1, size: 5 });
  assert.deepEqual(await api.deletePredictions(), { deleted: 2 });
  const by = Object.fromEntries(net.calls.map((c) => [c.key, c]));
  assert.deepEqual(by["PUT /api/v1/consents/STRESS_ANALYSIS"].body, { granted: true, policyVersion: "1" });
  assert.deepEqual(by["POST /api/v1/devices"].body, { name: "Browser demo (made up)", deviceType: "SIMULATOR" });
  assert.deepEqual(by["POST /api/v1/analyses"].body, { basis: "SIMULATED" });
  assert.deepEqual(by["POST /api/v1/biometrics"].body, { records: [{ recordedAt: "2026-12-27T10:00:00Z" }] });
  assert.match(net.calls.find((c) => c.key === "GET /api/v1/biometrics").url, /\?source=SIMULATED&size=1$/);
  assert.match(net.calls.find((c) => c.key === "GET /api/v1/predictions").url, /\?page=1&size=5$/);
  await api.analyse("MEASURED", "2026-12-27T10:00:00Z");
  assert.deepEqual(net.calls[net.calls.length - 1].body, { basis: "MEASURED", asOf: "2026-12-27T10:00:00Z" });
});

test("the server check needs no sign-in", async () => {
  const { api, net } = make({ "GET /actuator/health": json(200, { status: "UP" }) });
  assert.deepEqual(await api.health(), { status: "UP" });
  assert.equal(net.calls[0].auth, undefined);
});

test("the screen is told whether the server answered: false for no answer or a time-out, true for any answer even an error", async () => {
  const seen = [];
  const down = createApi({ apiBase: BASE, healthUrl: HEALTH, fetchImpl: async () => { throw new TypeError("Failed to fetch"); }, storage: memoryStorage(), onReachability: (ok) => seen.push(ok) });
  await assert.rejects(down.login({ email: "a@example.test", password: "x" }));
  const slow = createApi({
    apiBase: BASE, healthUrl: HEALTH, storage: memoryStorage(), timeoutMs: 20, onReachability: (ok) => seen.push(ok),
    fetchImpl: (url, init) => new Promise((_, reject) => init.signal.addEventListener("abort", () => reject(Object.assign(new Error("aborted"), { name: "AbortError" })))),
  });
  await assert.rejects(slow.login({ email: "a@example.test", password: "x" }));
  assert.deepEqual(seen, [false, false]);
  const up = make({ "POST /api/v1/auth/login": json(500, { code: "INTERNAL_ERROR" }), "GET /actuator/health": json(200, { status: "UP" }) }, { onReachability: (ok) => seen.push(ok) });
  await assert.rejects(up.api.login({ email: "a@example.test", password: "x" }));
  await up.api.health();
  assert.deepEqual(seen, [false, false, true, true]);
});

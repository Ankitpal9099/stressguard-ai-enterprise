// "Download my data" and "Delete my account": the calls, the words, and the places the page must clean up.
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { ApiError, createApi, memoryStorage } from "../js/api.js";
import { formatBytes } from "../js/format.js";
import { describeError, knownErrorCodes } from "../js/messages.js";
import { ERASE_WORD, erasureSummary } from "../js/views.js";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (...p) => fs.readFileSync(path.join(web, ...p), "utf8");
const BASE = "https://api.example.test/api/v1";
const json = (status, body, headers = {}) => new Response(body === undefined ? null : JSON.stringify(body), { status, headers: { "Content-Type": "application/json", ...headers } });

function make(routes) {
  const calls = [];
  const fetchImpl = async (url, init) => {
    const u = new URL(url);
    const key = `${init.method} ${u.pathname}`;
    calls.push({ key, init, body: init.body ? JSON.parse(init.body) : undefined, auth: init.headers.Authorization });
    const route = routes[key];
    if (!route) throw new Error("unexpected call " + key);
    return typeof route === "function" ? route(calls[calls.length - 1], calls) : route;
  };
  const storage = memoryStorage();
  storage.setItem("stressguard.session", JSON.stringify({ accessToken: "access-1", refreshToken: "refresh-1" }));
  const ended = [];
  return { api: createApi({ apiBase: BASE, healthUrl: BASE + "/health", fetchImpl, storage, onSessionEnded: (w) => ended.push(w) }), calls, storage, ended };
}

const file = (text, disposition) => new Response(text, {
  status: 200, headers: { "Content-Type": "application/json", ...(disposition ? { "Content-Disposition": disposition } : {}) },
});

// ------------------------------------------------------------------------------------------------ the calls

test("the download is kept as a file, with the server's plain file name, and sent with the bearer token", async () => {
  const { api, calls } = make({ "GET /api/v1/me/export": file('{"exportVersion":1}', 'attachment; filename="stressguard-my-data-2026-12-27.json"') });
  const { blob, filename } = await api.exportData();
  assert.equal(filename, "stressguard-my-data-2026-12-27.json");
  assert.equal(await blob.text(), '{"exportVersion":1}');
  assert.equal(calls[0].auth, "Bearer access-1");
  assert.equal(calls[0].init.credentials, "omit");
});

test("a strange or missing file name from the server is replaced by a fixed, safe one", async () => {
  for (const disposition of [null, 'attachment; filename="../../etc/passwd"', 'attachment; filename="a b<script>.json"', 'attachment; filename="' + "x".repeat(200) + '.json"', "inline"]) {
    const { api } = make({ "GET /api/v1/me/export": file("{}", disposition) });
    assert.equal((await api.exportData()).filename, "stressguard-my-data.json", String(disposition));
  }
});

test("a download that is refused shows the server's code, and nothing is handed out as a file", async () => {
  const { api } = make({ "GET /api/v1/me/export": json(429, { code: "RATE_LIMITED", requestId: "r-1" }, { "Retry-After": "300" }) });
  await assert.rejects(() => api.exportData(), (e) => e instanceof ApiError && e.status === 429 && e.code === "RATE_LIMITED" && e.retryAfter === 300);
});

test("an old access token is renewed once during a download, then the file arrives", async () => {
  let first = true;
  const { api, calls } = make({
    "GET /api/v1/me/export": () => { if (first) { first = false; return json(401, { code: "UNAUTHORIZED" }); } return file("{}", 'attachment; filename="stressguard-my-data-2026-12-27.json"'); },
    "POST /api/v1/auth/refresh": json(200, { accessToken: "access-2", refreshToken: "refresh-2", user: {} }),
  });
  const { filename } = await api.exportData();
  assert.equal(filename, "stressguard-my-data-2026-12-27.json");
  assert.deepEqual(calls.map((c) => c.key), ["GET /api/v1/me/export", "POST /api/v1/auth/refresh", "GET /api/v1/me/export"]);
  assert.equal(calls[2].auth, "Bearer access-2");
});

test("erasing sends the password and the word only to the erasure address, and gives back what the server answered", async () => {
  const answer = { erased: true, removed: { biometricRecords: 12, analysisResults: 1 }, stillKept: ["The security log is kept."] };
  const { api, calls } = make({ "POST /api/v1/me/erasure": json(200, answer) });
  const result = await api.eraseAccount({ password: "a made up password", confirmation: "DELETE" });
  assert.deepEqual(result, answer);
  assert.deepEqual(calls[0].body, { password: "a made up password", confirmation: "DELETE" });
  assert.equal(calls[0].auth, "Bearer access-1");
});

test("a wrong password erases nothing and keeps the session; the person sees the server's code", async () => {
  const { api, storage } = make({ "POST /api/v1/me/erasure": json(400, { code: "WRONG_PASSWORD" }) });
  await assert.rejects(() => api.eraseAccount({ password: "nope", confirmation: "DELETE" }), (e) => e.status === 400 && e.code === "WRONG_PASSWORD");
  assert.ok(api.hasSession());
  assert.ok(storage.getItem("stressguard.session"));
});

test("after an erasure the tokens are forgotten without any call to the server", () => {
  const { api, calls, storage, ended } = make({});
  api.forgetSession();
  assert.equal(api.hasSession(), false);
  assert.equal(storage.getItem("stressguard.session"), null);
  assert.equal(calls.length, 0);
  assert.equal(ended.length, 0, "this is not an expired session");
});

// ------------------------------------------------------------------------------------------------ the words

test("file sizes are written in words and odd values are not shown as numbers", () => {
  assert.equal(formatBytes(0), "0 bytes");
  assert.equal(formatBytes(850), "850 bytes");
  assert.equal(formatBytes(12400), "12.4 KB");
  assert.equal(formatBytes(3_100_000), "3.1 MB");
  for (const bad of [-1, NaN, undefined, null, "abc"]) assert.equal(formatBytes(bad), "unknown size", String(bad));
});

test("the summary names only what was really removed, with the right singular", () => {
  assert.equal(erasureSummary({ biometricRecords: 12, dailySummaries: 1, analysisResults: 1, devices: 2, consentRecords: 3, sessions: 1 }),
    "Removed: 12 readings, 1 daily summary, 1 saved result, 2 devices, 3 consent entries, 1 sign-in session.");
  assert.equal(erasureSummary({ biometricRecords: 0, devices: 1 }), "Removed: 1 device.");
  assert.equal(erasureSummary({}), "There was no data besides the account itself.");
  assert.equal(erasureSummary(null), "There was no data besides the account itself.");
  assert.doesNotMatch(erasureSummary({ biometricRecords: "<img src=x onerror=alert(1)>" }), /img/);
});

test("the confirmation word is the one the server expects", () => {
  assert.equal(ERASE_WORD, "DELETE");
  const backend = fs.readFileSync(path.resolve(web, "..", "backend", "src", "main", "java", "com", "stressguard", "account", "AccountDtos.java"), "utf8");
  assert.match(backend, /CONFIRMATION_WORD = "DELETE"/);
});

test("the answers the new calls can give have words on this screen", () => {
  const known = new Set(knownErrorCodes());
  for (const code of ["WRONG_PASSWORD", "RATE_LIMITED", "LAST_ADMIN", "PLATFORM_OPERATOR", "DOWNLOAD_INTERRUPTED", "UNAUTHORIZED"]) assert.ok(known.has(code), code);
  const wrong = describeError(new ApiError({ status: 400, code: "WRONG_PASSWORD" }));
  assert.match(wrong.text, /Nothing was erased/);
  const slow = describeError(new ApiError({ status: 429, code: "RATE_LIMITED", retryAfter: 300 }));
  assert.match(slow.text, /300 seconds/);
});

// ------------------------------------------------------------------------------------------------ the page

test("the page has the account box and no old text that says data cannot be deleted", () => {
  const html = read("index.html");
  for (const id of ["account-card", "account-h", "export-body", "erase-body"]) assert.match(html, new RegExp(`id="${id}"`), id);
  for (const file of [["index.html"], ["js", "views.js"], ["js", "app.js"], ["README.md"]]) {
    const text = read(...file);
    assert.doesNotMatch(text, /cannot be deleted yet|cannot delete your stored|can not be deleted/i, file.join("/") + " still says data cannot be deleted");
  }
});

test("signing out or erasing leaves no typed password in the page", () => {
  const app = read("js", "app.js");
  const body = app.slice(app.indexOf("function showSignedOut"), app.indexOf("function setBusy"));
  assert.ok(body.includes('replace($("erase-body"))'), "the erase form is removed when someone signs out");
  assert.ok(body.includes('replace($("export-body"))'));
  const erase = app.slice(app.indexOf("async function onEraseSubmit"), app.indexOf("function showErased"));
  assert.ok(erase.includes("teardownBand()"), "the band is stopped before the account is erased");
  assert.ok(erase.includes("api.forgetSession()"), "the tokens are dropped after a successful erasure");
  assert.ok(erase.indexOf("teardownBand()") < erase.indexOf("api.eraseAccount"), "the band stops BEFORE the erasure call");
  assert.match(erase, /password\.value = ""/, "after a refused attempt the typed password is wiped");
});

test("after an erasure the message is in the form that is on show, so the person actually sees it", () => {
  const app = read("js", "app.js");
  const shown = app.slice(app.indexOf("function showErased"), app.indexOf("// ---", app.indexOf("function showErased")));
  assert.ok(shown.indexOf('toggleAuth("login")') > -1, "the sign-in form is switched on");
  assert.ok(shown.indexOf('toggleAuth("login")') < shown.indexOf('replace($("login-msg")'), "it is switched on before the message is placed");
  const html = read("index.html");
  assert.match(html, /<form id="login-form"[\s\S]*?id="login-msg"[\s\S]*?<\/form>/, "login-msg sits inside the sign-in form");
});

test("the file is saved through a temporary link, never by opening the data in the page", () => {
  const app = read("js", "app.js");
  const save = app.slice(app.indexOf("function saveBlob"), app.indexOf("async function downloadMyData"));
  assert.match(save, /URL\.createObjectURL/);
  assert.match(save, /link\.download = filename/);
  assert.match(save, /URL\.revokeObjectURL/);
  assert.doesNotMatch(save, /window\.open|location\.href|innerHTML/);
});

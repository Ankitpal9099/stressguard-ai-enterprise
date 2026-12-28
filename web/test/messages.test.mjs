import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { ApiError } from "../js/api.js";
import { describeError, knownErrorCodes, REASONS, reasonText } from "../js/messages.js";

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, "..", "..");
const exists = (p) => fs.existsSync(p);

test("no connection and no answer give a plain hint about the server waking up", () => {
  assert.match(describeError(new ApiError({ network: true })).text, /wake up/);
  assert.match(describeError(new ApiError({ timeout: true })).text, /waking up/);
});

test("a wrong sign-in never says whether the e-mail exists", () => {
  const d = describeError(new ApiError({ status: 401, code: "UNAUTHORIZED" }), { signingIn: true });
  assert.match(d.text, /e-mail address or the password/);
  assert.doesNotMatch(d.text, /no account|unknown e-mail|not registered/i);
});

test("the wait time of a rate limit is shown", () => {
  const d = describeError(new ApiError({ status: 429, code: "ANALYSIS_RATE_LIMITED", retryAfter: 12 }));
  assert.match(d.text, /12 seconds/);
});

test("field problems are listed (at most eight) and the request id is kept", () => {
  const errors = Array.from({ length: 12 }, (_, i) => ({ field: "records[" + i + "].heartRateBpm", message: "out of range" }));
  const d = describeError(new ApiError({ status: 400, code: "VALIDATION_FAILED", errors, requestId: "abc-123" }), { clockHint: "Check the clock." });
  assert.equal(d.fields.length, 8);
  assert.equal(d.requestId, "abc-123");
  assert.match(d.text, /Check the clock/);
});

test("analysis failures say that nothing was stored, and never repeat the engine's own words", () => {
  for (const code of ["ANALYSIS_UNAVAILABLE", "ANALYSIS_BAD_RESPONSE"]) {
    const d = describeError(new ApiError({ status: 503, code, detail: "ENGINE SAID: secret internal text" }));
    assert.match(d.text, /Nothing was stored/);
    assert.doesNotMatch(d.text + d.title, /ENGINE SAID/);
  }
  assert.match(describeError(new ApiError({ status: 403, code: "CONSENT_REQUIRED" })).text, /consent that this needs/);
});

test("an unknown 5xx is a generic server problem; an unknown 4xx shows the server's own short text", () => {
  assert.equal(describeError(new ApiError({ status: 500, code: "WHATEVER", detail: "stack trace here" })).title, "Server problem");
  assert.match(describeError(new ApiError({ status: 404, code: "NOT_FOUND", detail: "Not found" })).text, /Not found/);
  assert.equal(describeError(undefined).title, "Something went wrong");
});

test("every reason the engine can give has words on this screen, and unknown ones get a safe sentence", () => {
  const engine = path.join(repo, "ai-engine", "stressguard_ai", "engine.py");
  if (exists(engine)) {
    const codes = [...fs.readFileSync(engine, "utf8").matchAll(/Reason\(code="([A-Z_]+)"/g)].map((m) => m[1]).filter((c) => c !== "METRIC_NOT_USED");
    assert.ok(codes.length >= 5, "found the reason codes in the engine");
    for (const c of codes) assert.ok(REASONS[c], "no text for " + c);
  }
  assert.match(reasonText("SOMETHING_NEW"), /could not make a number/);
});

test("every error code the analysis can send has words on this screen", () => {
  const dir = path.join(repo, "backend", "src", "main", "java", "com", "stressguard", "analysis");
  if (!exists(dir)) return;
  const codes = new Set();
  for (const f of fs.readdirSync(dir)) for (const m of fs.readFileSync(path.join(dir, f), "utf8").matchAll(/"(ANALYSIS_[A-Z_]+)"/g)) codes.add(m[1]);
  assert.ok(codes.size >= 4);
  const known = new Set(knownErrorCodes());
  for (const c of codes) assert.ok(known.has(c), "no text for " + c);
  for (const c of ["CONSENT_REQUIRED", "EMAIL_TAKEN", "WEAK_PASSWORD", "POLICY_VERSION_MISMATCH", "UNAUTHORIZED"]) assert.ok(known.has(c), c);
});

import test from "node:test";
import assert from "node:assert/strict";
import { buildDemoRecords, chunk, gaussian, mulberry32, randomSeed, SCENARIOS, HISTORY_DAYS, WINDOWS_PER_DAY, CURRENT_MINUTES } from "../js/demo.js";

const NOW = new Date("2026-12-27T10:07:33Z");
const DEVICE = "6f1c0a52-1111-4222-8333-444455556666";
const build = (over = {}) => buildDemoRecords({ now: NOW, seed: 42, tension: 0, deviceId: DEVICE, ...over });
const decimals = (x) => (String(x).split(".")[1] || "").length;

test("the same seed makes the same made-up person, a different seed makes another one", () => {
  assert.deepEqual(build().records, build().records);
  assert.notDeepEqual(build({ seed: 43 }).records, build().records);
});

test("size: 7 earlier days of 150 windows plus 15 one-minute readings, sent in two requests of at most 1000", () => {
  const { records } = build();
  assert.equal(records.length, HISTORY_DAYS * WINDOWS_PER_DAY + CURRENT_MINUTES);
  assert.deepEqual(chunk(records).map((c) => c.length), [1000, 65]);
  assert.deepEqual(chunk([]), []);
  assert.deepEqual(chunk([1, 2, 3], 2), [[1, 2], [3]]);
});

test("every record is labelled SIMULATED, belongs to the demo device and is a one-minute window", () => {
  for (const r of build().records) {
    assert.equal(r.source, "SIMULATED");
    assert.equal(r.deviceId, DEVICE);
    assert.equal(r.windowSeconds, 60);
    assert.equal(r.qualityScore, 0.9);
    assert.ok(Number.isInteger(r.steps) && r.steps >= 0 && r.steps <= 2);
  }
});

test("the values obey the backend's rules: ranges and decimals (nothing may be rounded by the server)", () => {
  for (const r of build({ tension: 1 }).records) {
    assert.ok(Number.isInteger(r.heartRateBpm) && r.heartRateBpm >= 20 && r.heartRateBpm <= 250, "heart rate");
    assert.ok(r.hrvRmssdMs >= 0 && r.hrvRmssdMs <= 500 && decimals(r.hrvRmssdMs) <= 1, "hrv");
    assert.ok(r.respirationRateBpm >= 2 && r.respirationRateBpm <= 80 && decimals(r.respirationRateBpm) <= 1, "breathing");
    assert.ok(r.skinTemperatureC >= 20 && r.skinTemperatureC <= 45 && decimals(r.skinTemperatureC) <= 1, "temperature");
    assert.ok(r.edaMicrosiemens >= 0 && r.edaMicrosiemens <= 200 && decimals(r.edaMicrosiemens) <= 2, "eda");
  }
});

test("time rules: no record is in the future, none is older than 8 days, no window appears twice in one request", () => {
  const { records, end } = build();
  const times = records.map((r) => Date.parse(r.recordedAt));
  assert.ok(Math.max(...times) < NOW.getTime(), "nothing at or after now");
  assert.equal(end.getTime() % 60000, 0);
  assert.ok(Math.min(...times) > NOW.getTime() - 8 * 86400000);
  assert.equal(new Set(times).size, times.length);
  assert.ok(records.every((r) => /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?Z$/.test(r.recordedAt)));
});

test("the newest 15 minutes are one reading a minute and end just before the end time", () => {
  const { records, end } = build();
  const current = records.slice(-CURRENT_MINUTES);
  const gaps = current.slice(1).map((r, i) => Date.parse(r.recordedAt) - Date.parse(current[i].recordedAt));
  assert.ok(gaps.every((g) => g === 60000));
  assert.equal(Date.parse(current[current.length - 1].recordedAt), end.getTime() - 60000);
  assert.ok(current.every((r) => r.steps === 1));
});

test("tension only changes the newest 15 minutes, in the stressed direction", () => {
  const calm = build({ tension: SCENARIOS.usual.tension }).records;
  const tense = build({ tension: SCENARIOS.far.tension }).records;
  const n = HISTORY_DAYS * WINDOWS_PER_DAY;
  assert.deepEqual(calm.slice(0, n), tense.slice(0, n));
  const mean = (rs, k) => rs.slice(n).reduce((a, r) => a + r[k], 0) / CURRENT_MINUTES;
  assert.ok(mean(tense, "heartRateBpm") - mean(calm, "heartRateBpm") > 8, "heart rate goes up");
  assert.ok(mean(calm, "hrvRmssdMs") - mean(tense, "hrvRmssdMs") > 10, "HRV goes down");
  assert.ok(mean(tense, "edaMicrosiemens") > mean(calm, "edaMicrosiemens"), "skin conductance goes up");
  assert.ok(mean(calm, "skinTemperatureC") > mean(tense, "skinTemperatureC"), "skin temperature goes down");
});

test("the three scenarios are ordered and named after the INPUT, not after a promised result", () => {
  const t = Object.values(SCENARIOS).map((s) => s.tension);
  assert.deepEqual([...t].sort((a, b) => a - b), t);
  for (const s of Object.values(SCENARIOS)) assert.doesNotMatch(s.label + s.help, /\b(stressed out|burnout|anxious|ill|disease)\b/i);
});

test("a bad call fails loudly instead of making odd data", () => {
  assert.throws(() => buildDemoRecords({ now: NOW, seed: 1, tension: 0 }), /deviceId/);
  assert.throws(() => buildDemoRecords({ now: NOW, seed: 1.5, tension: 0, deviceId: DEVICE }), /seed/);
});

test("random numbers: uniform in [0,1) and the normal ones have mean 0 and spread 1", () => {
  const rng = mulberry32(7);
  const xs = Array.from({ length: 20000 }, () => rng());
  assert.ok(xs.every((x) => x >= 0 && x < 1));
  const g = mulberry32(9);
  const ns = Array.from({ length: 20000 }, () => gaussian(g));
  const m = ns.reduce((a, b) => a + b, 0) / ns.length;
  const sd = Math.sqrt(ns.reduce((a, b) => a + (b - m) ** 2, 0) / ns.length);
  assert.ok(Math.abs(m) < 0.03 && Math.abs(sd - 1) < 0.03, `mean ${m} sd ${sd}`);
});

test("the seed comes from the browser's random source", () => {
  let asked = 0;
  const fake = { getRandomValues(a) { asked += 1; a[0] = 123456; return a; } };
  assert.equal(randomSeed(fake), 123456);
  assert.equal(asked, 1);
  assert.ok(Number.isInteger(randomSeed()));
});

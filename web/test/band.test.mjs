import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { ApiError } from "../js/api.js";
import {
  Collector, MAX_QUEUE, MinuteWindows, parseHeartRate, rmssd, summariseWindow, WINDOW_MS,
} from "../js/band.js";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const view = (...bytes) => new DataView(Uint8Array.from(bytes).buffer);
const T0 = Date.UTC(2026, 11, 27, 10, 0, 0); // a whole minute, 10:00:00 UTC
const DEVICE = "11111111-2222-3333-4444-555555555555";

// ------------------------------------------------------------------------------------------------ reading one message

test("a plain 8-bit heart-rate message", () => {
  assert.deepEqual(parseHeartRate(view(0x00, 72)), { bpm: 72, contact: null, rr: [] });
});

test("a 16-bit heart rate with beat gaps (1/1024 s become milliseconds)", () => {
  const s = parseHeartRate(view(0x11, 80, 0, 0x00, 0x04, 0x00, 0x03)); // gaps 1024 and 768
  assert.equal(s.bpm, 80);
  assert.deepEqual(s.rr, [1000, 750]);
});

test("the skin-contact bits: detected, not detected, not reported", () => {
  assert.equal(parseHeartRate(view(0x06, 70)).contact, true);
  assert.equal(parseHeartRate(view(0x04, 0)).contact, false);
  assert.equal(parseHeartRate(view(0x00, 70)).contact, null);
});

test("energy expended in the message moves the beat gaps, it is not read as one", () => {
  const s = parseHeartRate(view(0x18, 70, 0x10, 0x00, 0x00, 0x04)); // flags: energy + gaps
  assert.deepEqual(s.rr, [1000]);
});

test("a message that is too short is not a reading", () => {
  assert.equal(parseHeartRate(view(0x00)), null);
  assert.equal(parseHeartRate(view(0x01, 80)), null, "16-bit format needs 3 bytes");
  assert.equal(parseHeartRate(null), null);
  assert.equal(parseHeartRate(undefined), null);
});

// ------------------------------------------------------------------------------------------------ heart-rate variability

const alternating = (n, a = 850, b = 870) => Array.from({ length: n }, (_, i) => (i % 2 ? b : a));

test("RMSSD of a clean minute is the size of the successive differences", () => {
  assert.equal(rmssd(alternating(60)), 20);
});

test("a few bad beat gaps are left out, not counted", () => {
  const rr = alternating(60);
  for (const i of [10, 25, 40]) rr[i] = 3000; // out of range
  assert.equal(rmssd(rr), 20, "the clean differences still say 20");
});

test("too few or too dirty beat gaps give no number at all", () => {
  assert.equal(rmssd(alternating(29)), null, "fewer than 30 gaps");
  const dirty = alternating(60);
  for (let i = 0; i < 60; i += 3) dirty[i] = 100;
  assert.equal(rmssd(dirty), null, "more than a fifth of the differences are lost");
  assert.equal(rmssd(null), null);
});

test("a jump of more than 20 % between two gaps is an artefact, not variability", () => {
  assert.equal(rmssd(alternating(60, 500, 800)), null);
  assert.equal(rmssd(alternating(60, 500, 700)), null, "a 40 % jump is refused by the 20 % rule itself, not only by the plausibility cap");
  assert.equal(rmssd(alternating(60, 800, 900)), 100, "a 12 % jump is real variability and is kept");
});

test("an implausible one-minute RMSSD is not stored", () => {
  assert.equal(rmssd(alternating(60, 1700, 2000)), null);
});

// ------------------------------------------------------------------------------------------------ one minute -> one record

const secondsSet = (n) => new Set(Array.from({ length: n }, (_, i) => i));
const goodWindow = (seconds = 60) => ({ hr: Array(seconds).fill(70), seconds: secondsSet(seconds), rr: alternating(seconds) });

test("a full clean minute becomes a MEASURED record with heart rate, variability and quality", () => {
  const { record } = summariseWindow(T0, goodWindow(), DEVICE);
  assert.deepEqual(record, {
    recordedAt: "2026-12-27T10:00:00.000Z", source: "MEASURED", deviceId: DEVICE, windowSeconds: 60,
    heartRateBpm: 70, hrvRmssdMs: 20, qualityScore: 1,
  });
});

test("only what the band measured is in the record: no breathing, temperature, conductance or steps", () => {
  const { record } = summariseWindow(T0, goodWindow(), DEVICE);
  for (const key of ["respirationRateBpm", "skinTemperatureC", "edaMicrosiemens", "steps"]) assert.equal(key in record, false, key);
});

test("the quality score is the share of the minute that has readings", () => {
  assert.equal(summariseWindow(T0, goodWindow(45), DEVICE).record.qualityScore, 0.75);
  assert.equal(summariseWindow(T0, goodWindow(30), DEVICE).record.qualityScore, 0.5);
});

test("a minute with readings in fewer than 30 seconds is skipped, never filled up", () => {
  assert.deepEqual(summariseWindow(T0, goodWindow(29), DEVICE), { skipped: "TOO_FEW_READINGS" });
  assert.deepEqual(summariseWindow(T0, { hr: [], seconds: new Set(), rr: [] }, DEVICE), { skipped: "TOO_FEW_READINGS" });
});

test("when the beat gaps are not clean the heart rate is kept and the variability is left out", () => {
  const { record } = summariseWindow(T0, { ...goodWindow(), rr: [] }, DEVICE);
  assert.equal(record.heartRateBpm, 70);
  assert.equal("hrvRmssdMs" in record, false);
});

test("the numbers follow the backend's rules: whole bpm, one decimal for variability, two for quality", () => {
  const win = { hr: [70, 71, 71], seconds: secondsSet(40), rr: alternating(60, 850, 873) };
  const { record } = summariseWindow(T0, win, DEVICE);
  assert.equal(Number.isInteger(record.heartRateBpm), true);
  assert.equal(record.hrvRmssdMs, 23);
  assert.equal(record.qualityScore, 0.67);
});

// ------------------------------------------------------------------------------------------------ cutting the stream into minutes

test("readings go into the UTC clock minute they were taken in", () => {
  const w = new MinuteWindows();
  w.add(T0 + 5000, { bpm: 70, contact: true, rr: [] });
  w.add(T0 + 59999, { bpm: 72, contact: true, rr: [] });
  w.add(T0 + 60000, { bpm: 75, contact: true, rr: [] });
  assert.equal(w.open.size, 2);
  assert.deepEqual([...w.open.get(T0).hr], [70, 72]);
});

test("a reading without skin contact, or outside 30..220 bpm, is ignored", () => {
  const w = new MinuteWindows();
  assert.equal(w.add(T0, { bpm: 70, contact: false, rr: [800] }), false);
  assert.equal(w.add(T0, { bpm: 0, contact: null, rr: [] }), false);
  assert.equal(w.add(T0, { bpm: 250, contact: null, rr: [] }), false);
  assert.equal(w.add(T0, null), false);
  assert.equal(w.open.size, 0);
});

test("only finished minutes are handed out, oldest first, and the running one stays", () => {
  const w = new MinuteWindows();
  w.add(T0 + 60000 + 1000, { bpm: 70, contact: true, rr: [] });
  w.add(T0 + 1000, { bpm: 70, contact: true, rr: [] });
  w.add(T0 + 120000 + 1000, { bpm: 70, contact: true, rr: [] });
  const closed = w.takeClosed(T0 + 120000 + 30000);
  assert.deepEqual(closed.map(([s]) => s), [T0, T0 + 60000]);
  assert.equal(w.open.size, 1);
  w.discardOpen();
  assert.equal(w.open.size, 0);
});

// ------------------------------------------------------------------------------------------------ the collector

/** Feeds one reading per second for `seconds` seconds from `from`, with a clean beat gap each. */
function feed(collector, from, seconds, { bpm = 70, skip = () => false } = {}) {
  for (let i = 0; i < seconds; i += 1) {
    if (skip(i)) continue;
    collector.addSample({ bpm, contact: true, rr: [i % 2 ? 870 : 850] }, from + i * 1000);
  }
}

function makeCollector(send, extra = {}) {
  let clock = T0;
  const c = new Collector({ send, deviceId: DEVICE, now: () => clock, ...extra });
  c.at = (t) => { clock = t; };
  return c;
}

const okSend = () => {
  const sent = [];
  return { sent, send: async (records) => { sent.push(...records); return { received: records.length, accepted: records.length, duplicates: 0 }; } };
};

test("a finished minute is sent once and counted as stored", async () => {
  const { sent, send } = okSend();
  const c = makeCollector(send);
  feed(c, T0, 60);
  await c.tick(T0 + 61000);
  assert.equal(sent.length, 1);
  assert.equal(sent[0].recordedAt, "2026-12-27T10:00:00.000Z");
  assert.equal(c.stats.stored, 1);
  assert.equal(c.stats.pending, 0);
  assert.equal(c.stats.lastStoredAt, "2026-12-27T10:00:00.000Z");
});

test("the minute that is still running is not sent", async () => {
  const { sent, send } = okSend();
  const c = makeCollector(send);
  feed(c, T0, 40);
  await c.tick(T0 + 41000);
  assert.equal(sent.length, 0);
});

test("a minute with too few readings is skipped and counted, not stored", async () => {
  const { sent, send } = okSend();
  const c = makeCollector(send);
  feed(c, T0, 60, { skip: (i) => i % 2 === 0 || i < 20 }); // about 20 seconds with readings
  await c.tick(T0 + 61000);
  assert.equal(sent.length, 0);
  assert.equal(c.stats.skipped, 1);
});

test("while the server cannot be reached finished minutes wait and are sent later, in order", async () => {
  let up = false;
  const sent = [];
  const send = async (records) => {
    if (!up) throw new ApiError({ network: true });
    sent.push(...records);
    return { accepted: records.length, duplicates: 0 };
  };
  const c = makeCollector(send);
  feed(c, T0, 60);
  feed(c, T0 + 60000, 60);
  await c.tick(T0 + 121000);
  assert.equal(c.stats.pending, 2);
  assert.equal(c.stats.error.network, true);
  assert.equal(sent.length, 0);
  up = true;
  await c.tick(T0 + 125000);
  assert.deepEqual(sent.map((r) => r.recordedAt), ["2026-12-27T10:00:00.000Z", "2026-12-27T10:01:00.000Z"]);
  assert.equal(c.stats.pending, 0);
  assert.equal(c.stats.error, null);
});

test("a server that is down for hours loses the oldest minutes and says so", async () => {
  const c = makeCollector(async () => { throw new ApiError({ network: true }); });
  for (let m = 0; m < MAX_QUEUE + 3; m += 1) {
    feed(c, T0 + m * WINDOW_MS, 60);
    c.at(T0 + (m + 1) * WINDOW_MS + 1000);
    await c.tick(T0 + (m + 1) * WINDOW_MS + 1000);
  }
  assert.equal(c.stats.pending, MAX_QUEUE);
  assert.equal(c.stats.dropped, 3);
});

test("a minute the server calls invalid is dropped and counted, not sent for ever", async () => {
  let calls = 0;
  const c = makeCollector(async () => { calls += 1; throw new ApiError({ status: 400, code: "VALIDATION_FAILED" }); });
  feed(c, T0, 60);
  await c.tick(T0 + 61000);
  assert.equal(c.stats.rejected, 1);
  assert.equal(c.stats.pending, 0);
  await c.tick(T0 + 66000);
  assert.equal(calls, 1);
  assert.equal(c.stats.halted, false);
});

test("three refused batches in a row stop the collecting (for example a revoked device)", async () => {
  const c = makeCollector(async () => { throw new ApiError({ status: 409, code: "DEVICE_REVOKED" }); });
  for (let m = 0; m < 3; m += 1) {
    feed(c, T0 + m * WINDOW_MS, 60);
    await c.tick(T0 + (m + 1) * WINDOW_MS + 1000);
  }
  assert.equal(c.stats.halted, true);
  assert.equal(c.running, false);
  assert.equal(c.stats.rejected, 3);
});

test("missing consent stops the collecting at once and nothing more is taken in", async () => {
  const c = makeCollector(async () => { throw new ApiError({ status: 403, code: "CONSENT_REQUIRED" }); });
  feed(c, T0, 60);
  await c.tick(T0 + 61000);
  assert.equal(c.stats.halted, true);
  assert.equal(c.running, false);
  const before = c.windows.open.size;
  c.addSample({ bpm: 70, contact: true, rr: [] }, T0 + 62000);
  assert.equal(c.windows.open.size, before, "a stopped collector takes in nothing");
});

test("being signed out (401) or rate limited keeps the minutes for the next try", async () => {
  for (const status of [401, 429, 503]) {
    const c = makeCollector(async () => { throw new ApiError({ status }); });
    feed(c, T0, 60);
    await c.tick(T0 + 61000);
    assert.equal(c.stats.pending, 1, String(status));
    assert.equal(c.stats.rejected, 0, String(status));
  }
});

test("minutes the server already had are counted as duplicates, never as new", async () => {
  const c = makeCollector(async (records) => ({ received: records.length, accepted: 0, duplicates: records.length }));
  feed(c, T0, 60);
  await c.tick(T0 + 61000);
  assert.equal(c.stats.stored, 0);
  assert.equal(c.stats.duplicates, 1);
  assert.equal(c.stats.lastStoredAt, null);
});

test("stopping throws away the running minute and gives the finished ones a last try", async () => {
  const { sent, send } = okSend();
  const c = makeCollector(send);
  feed(c, T0, 60);
  feed(c, T0 + 60000, 30); // the second minute is only half done
  c.at(T0 + 91000);
  await c.stop();
  assert.deepEqual(sent.map((r) => r.recordedAt), ["2026-12-27T10:00:00.000Z"]);
  assert.equal(c.running, false);
  assert.equal(c.windows.open.size, 0);
});

test("the live heart rate is the newest reading with skin contact, and empty without it", () => {
  const c = makeCollector(async () => ({ accepted: 0, duplicates: 0 }));
  c.addSample({ bpm: 68, contact: true, rr: [] }, T0);
  assert.equal(c.stats.lastBpm, 68);
  c.addSample({ bpm: 0, contact: false, rr: [] }, T0 + 1000);
  assert.equal(c.stats.lastBpm, null);
});

test("the collector needs a send function and a device", () => {
  assert.throws(() => new Collector({ deviceId: DEVICE }), /send/);
  assert.throws(() => new Collector({ send: async () => ({}) }), /deviceId/);
});

// ------------------------------------------------------------------------------------------------ source rules

test("the band code only reads: it never writes to the band, never calls the network or storage by itself", () => {
  for (const f of ["js/band.js", "js/ble.js"]) {
    const src = fs.readFileSync(path.join(web, f), "utf8").replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*\/\/.*$/gm, "");
    assert.doesNotMatch(src, /writeValue|writeValueWithResponse|writeValueWithoutResponse/, f);
    assert.doesNotMatch(src, /\bfetch\b|sessionStorage|localStorage|indexedDB|\bcaches\b/, f);
    assert.doesNotMatch(src, /getDevices|watchAdvertisements/, f + " must not keep or watch devices behind the person's back");
  }
  const band = fs.readFileSync(path.join(web, "js/band.js"), "utf8");
  assert.doesNotMatch(band, /^import /m, "band.js stands on its own");
  const ble = [...fs.readFileSync(path.join(web, "js/ble.js"), "utf8").matchAll(/^import .* from "(.+)";/gm)].map((m) => m[1]);
  assert.deepEqual(ble, ["./band.js"]);
});

test("nothing in the record or the screen says SIMULATED for band readings", () => {
  const { record } = summariseWindow(T0, goodWindow(), DEVICE);
  assert.equal(record.source, "MEASURED");
  const band = fs.readFileSync(path.join(web, "js/band.js"), "utf8");
  assert.doesNotMatch(band.replace(/\/\/.*$/gm, ""), /SIMULATED|USER_ENTERED/);
});

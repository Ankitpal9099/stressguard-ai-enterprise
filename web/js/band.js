// REAL READINGS FROM A BLUETOOTH HEART-RATE BAND (label MEASURED).
//
// This file holds the parts that need no browser: reading one "Heart Rate Measurement" message of the standard Bluetooth
// heart-rate service, cutting the stream into whole minutes, summarising each minute, and sending the finished minutes to the
// backend. It never invents a value:
//   * a minute with too few readings is skipped (and counted), it is not filled up;
//   * a signal the band does not report (breathing, skin temperature, skin conductance, steps) is left out of the record;
//   * heart-rate variability (RMSSD) is only added when the beat-to-beat gaps of that minute are clean enough.
// Nothing here talks to Bluetooth or to the network by itself: js/ble.js hands in the readings, and `send` is handed in.

export const WINDOW_MS = 60000;
export const HR_MIN = 30; // a reading outside 30..220 bpm is a sensor glitch (a band without skin contact often reports 0)
export const HR_MAX = 220;
export const MIN_COVERAGE = 0.5; // a minute needs readings in at least 30 of its 60 seconds, otherwise it is skipped
export const RR_MIN_MS = 300;
export const RR_MAX_MS = 2000;
export const MIN_RR_INTERVALS = 30; // beat gaps in the minute before heart-rate variability is attempted
export const MIN_RR_KEPT = 0.8; // share of the successive differences that must survive the clean-up
export const MAX_RMSSD_MS = 250; // a one-minute RMSSD above this is almost always a missed or doubled beat
export const MAX_QUEUE = 240; // finished minutes kept while the server cannot be reached (4 hours)
export const BATCH = 1000; // the backend takes at most 1000 records per request

/**
 * Reads one Heart Rate Measurement value (Bluetooth characteristic 0x2A37) from a DataView.
 * Returns { bpm, contact, rr } or null when the message is too short to be one.
 *   contact: true / false when the band says whether it touches the skin, null when it does not say.
 *   rr: beat-to-beat gaps in milliseconds (the band sends them in 1/1024 s).
 */
export function parseHeartRate(view) {
  if (!view || typeof view.byteLength !== "number" || view.byteLength < 2) return null;
  const flags = view.getUint8(0);
  const wide = (flags & 0x01) !== 0;
  const contactBits = (flags >> 1) & 0x03;
  const hasEnergy = (flags & 0x08) !== 0;
  const hasRr = (flags & 0x10) !== 0;
  let offset = 1;
  if (wide && view.byteLength < 3) return null;
  const bpm = wide ? view.getUint16(offset, true) : view.getUint8(offset);
  offset += wide ? 2 : 1;
  if (hasEnergy) offset += 2;
  const rr = [];
  if (hasRr) {
    while (offset + 1 < view.byteLength) {
      rr.push((view.getUint16(offset, true) * 1000) / 1024);
      offset += 2;
    }
  }
  return { bpm, contact: contactBits === 2 ? false : contactBits === 3 ? true : null, rr };
}

const round = (x, digits) => Number(x.toFixed(digits));

/** Root mean square of successive differences of the clean beat gaps, or null when the minute is not clean enough. */
export function rmssd(rr) {
  if (!Array.isArray(rr) || rr.length < MIN_RR_INTERVALS) return null;
  const ok = rr.map((v, i) => v >= RR_MIN_MS && v <= RR_MAX_MS && (i === 0 || Math.abs(v - rr[i - 1]) <= 0.2 * rr[i - 1]));
  const diffs = [];
  for (let i = 1; i < rr.length; i += 1) if (ok[i] && ok[i - 1]) diffs.push(rr[i] - rr[i - 1]);
  if (diffs.length < MIN_RR_KEPT * (rr.length - 1)) return null;
  const value = Math.sqrt(diffs.reduce((s, d) => s + d * d, 0) / diffs.length);
  return value > MAX_RMSSD_MS ? null : round(value, 1);
}

/**
 * One finished minute -> a backend record, or { skipped: reason }. `win` is { hr: [bpm...], seconds: Set, rr: [ms...] } of the
 * readings that were taken while the band touched the skin.
 */
export function summariseWindow(startMs, win, deviceId) {
  const coverage = Math.min(1, win.seconds.size / 60);
  if (win.hr.length === 0 || coverage < MIN_COVERAGE) return { skipped: "TOO_FEW_READINGS" };
  const record = {
    recordedAt: new Date(startMs).toISOString(), source: "MEASURED", deviceId, windowSeconds: 60,
    heartRateBpm: Math.round(win.hr.reduce((s, v) => s + v, 0) / win.hr.length),
  };
  const hrv = rmssd(win.rr);
  if (hrv !== null) record.hrvRmssdMs = hrv;
  record.qualityScore = round(coverage, 2);
  return { record };
}

/** Collects readings into whole minutes (UTC clock minutes, so a retry of the same minute is a duplicate, never a second record). */
export class MinuteWindows {
  constructor() {
    this.open = new Map();
  }

  /** `sample` is the result of parseHeartRate. A reading without skin contact or outside 30..220 bpm is ignored. */
  add(tMs, sample) {
    if (!sample || sample.contact === false || !(sample.bpm >= HR_MIN && sample.bpm <= HR_MAX)) return false;
    const start = Math.floor(tMs / WINDOW_MS) * WINDOW_MS;
    let win = this.open.get(start);
    if (!win) {
      win = { hr: [], seconds: new Set(), rr: [] };
      this.open.set(start, win);
    }
    win.hr.push(sample.bpm);
    win.seconds.add(Math.floor((tMs - start) / 1000));
    for (const v of sample.rr || []) win.rr.push(v);
    return true;
  }

  /** The minutes that are over at `nowMs`, oldest first. They are removed from the open ones. */
  takeClosed(nowMs) {
    const current = Math.floor(nowMs / WINDOW_MS) * WINDOW_MS;
    const out = [];
    for (const [start, win] of [...this.open.entries()].sort((a, b) => a[0] - b[0])) {
      if (start < current) {
        out.push([start, win]);
        this.open.delete(start);
      }
    }
    return out;
  }

  /** Forget the minute that is still running (it is never sent half done). */
  discardOpen() {
    this.open.clear();
  }
}

/**
 * Turns the readings of a running session into stored minutes.
 *   send(records) -> Promise of { accepted, duplicates }   (the backend call, handed in)
 * A minute that the server cannot take now (offline, slow) stays in a short queue and is tried again. A minute the server
 * refuses as invalid is dropped and counted, never retried for ever. If the server says consent is missing, collecting stops.
 */
export class Collector {
  constructor({ send, deviceId, now = () => Date.now(), onChange = () => {} }) {
    if (typeof send !== "function") throw new Error("send is required");
    if (!deviceId) throw new Error("deviceId is required");
    this.send = send;
    this.deviceId = deviceId;
    this.now = now;
    this.onChange = onChange;
    this.windows = new MinuteWindows();
    this.queue = [];
    this.sending = false;
    this.running = true;
    this.stats = {
      stored: 0, duplicates: 0, skipped: 0, rejected: 0, dropped: 0, pending: 0,
      lastBpm: null, lastStoredAt: null, error: null, halted: false,
    };
    this.refusals = 0; // refused batches in a row
  }

  /** One reading from the band (the result of parseHeartRate). */
  addSample(sample, tMs = this.now()) {
    if (!this.running) return;
    if (sample && sample.contact !== false && sample.bpm >= HR_MIN && sample.bpm <= HR_MAX) this.stats.lastBpm = sample.bpm;
    else if (sample && sample.contact === false) this.stats.lastBpm = null;
    this.windows.add(tMs, sample);
    this.#closeDue(tMs);
    this.onChange(this.stats);
  }

  /** Called every few seconds so that finished minutes are sent even when no new reading arrives. */
  async tick(tMs = this.now()) {
    if (!this.running) return;
    this.#closeDue(tMs);
    await this.flush();
  }

  #closeDue(tMs) {
    for (const [start, win] of this.windows.takeClosed(tMs)) {
      const s = summariseWindow(start, win, this.deviceId);
      if (s.skipped) {
        this.stats.skipped += 1;
        continue;
      }
      this.queue.push(s.record);
      while (this.queue.length > MAX_QUEUE) {
        this.queue.shift();
        this.stats.dropped += 1;
      }
    }
    this.stats.pending = this.queue.length;
  }

  async flush() {
    if (this.sending || this.queue.length === 0) return;
    this.sending = true;
    const batch = this.queue.slice(0, BATCH);
    try {
      const res = await this.send(batch);
      this.queue.splice(0, batch.length);
      this.stats.stored += res.accepted || 0;
      this.stats.duplicates += res.duplicates || 0;
      if (res.accepted) this.stats.lastStoredAt = batch[batch.length - 1].recordedAt;
      this.stats.error = null;
      this.refusals = 0;
    } catch (e) {
      this.stats.error = e;
      const status = e && e.status;
      if (status === 403 && e.code === "CONSENT_REQUIRED") {
        this.running = false;
        this.stats.halted = true;
      } else if (status >= 400 && status < 500 && status !== 401 && status !== 408 && status !== 429) {
        this.queue.splice(0, batch.length);
        this.stats.rejected += batch.length;
        this.refusals += 1;
        if (this.refusals >= 3) { // the same refusal again and again (for example a revoked device): stop instead of sending on
          this.running = false;
          this.stats.halted = true;
        }
      }
      // anything else (no network, timeout, 5xx, signed out) keeps the minutes in the queue for the next try
    } finally {
      this.sending = false;
      this.stats.pending = this.queue.length;
      this.onChange(this.stats);
    }
  }

  /** Stop collecting. The minute that is still running is thrown away; finished minutes get one last try. */
  async stop() {
    this.#closeDue(this.now());
    this.running = false;
    this.windows.discardOpen();
    for (let i = 0; this.sending && i < 200; i += 1) await new Promise((resolve) => setTimeout(resolve, 50));
    await this.flush();
    this.onChange(this.stats);
  }
}

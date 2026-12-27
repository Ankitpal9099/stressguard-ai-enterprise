// MADE-UP DEMO DATA, generated in the browser. Everything produced here is invented: there is no person behind it.
// It is always sent with the label SIMULATED on a device of type SIMULATOR, and it says NOTHING about how well the engine
// works on real people. It only lets you see the whole path (consent -> data -> analysis -> result) working.
//
// The shape follows the rules of the backend (`POST /biometrics`): one record per window, at most 1000 records per request,
// no record more than 5 minutes in the future, heart rate whole numbers, HRV/breathing/temperature one decimal, EDA and
// quality two decimals.

export const PROFILE = {
  hr: 68, hrv: 45, resp: 14, temp: 33.5, eda: 2,
  hrSd: 3, hrvSd: 7, respSd: 0.8, tempSd: 0.3, edaSd: 0.3,
  // how far each signal moves when the made-up tension is 1.0
  episode: { hr: 15, hrv: -22, resp: 3.5, temp: -1.2, eda: 1.8 },
};

/** What a person can pick. The names describe the made-up INPUT, not the result the engine will give. */
export const SCENARIOS = {
  usual: { label: "Close to usual", tension: 0, help: "The newest 15 minutes look like the person's usual resting self." },
  above: { label: "Somewhat above usual", tension: 0.25, help: "The newest 15 minutes are a little away from the usual in the stressed direction." },
  far: { label: "Far above usual", tension: 1, help: "The newest 15 minutes are far from the usual in the stressed direction." },
};

/** Small, fast, seedable random numbers (mulberry32). The same seed always gives the same person. */
export function mulberry32(seed) {
  let a = seed >>> 0;
  return function next() {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** Standard normal numbers from the uniform ones (Box-Muller). */
export function gaussian(rng) {
  let u = 0;
  while (u === 0) u = rng();
  const v = rng();
  return Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * v);
}

const clip = (x, lo, hi) => Math.min(hi, Math.max(lo, x));
const dp = (x, n) => Number(x.toFixed(n));

function oneWindow(rng, p, tension, dayShift, hour) {
  const circ = Math.sin(((hour - 6) / 24) * 2 * Math.PI); // a mild daily rhythm
  return {
    heartRateBpm: Math.round(clip(p.hr + 2 * circ + dayShift + p.episode.hr * tension + gaussian(rng) * p.hrSd, 40, 200)),
    hrvRmssdMs: dp(clip(p.hrv - 3 * circ + p.episode.hrv * tension + gaussian(rng) * p.hrvSd, 3, 300), 1),
    respirationRateBpm: dp(clip(p.resp + p.episode.resp * tension + gaussian(rng) * p.respSd, 4, 40), 1),
    skinTemperatureC: dp(clip(p.temp + p.episode.temp * tension + gaussian(rng) * p.tempSd, 25, 40), 1),
    edaMicrosiemens: dp(clip(p.eda + p.episode.eda * tension + gaussian(rng) * p.edaSd, 0.05, 50), 2),
  };
}

export const HISTORY_DAYS = 7;
export const WINDOWS_PER_DAY = 150;
export const SPACING_MINUTES = 5;
export const CURRENT_MINUTES = 15;

/**
 * The made-up person: HISTORY_DAYS earlier days of resting windows (150 a day, one every 5 minutes from 07:00 UTC) and the last
 * CURRENT_MINUTES minutes, one record per minute, with the chosen tension. `end` is "now" rounded down to the minute.
 * Returns the records (all labelled SIMULATED, all for deviceId) and the end time to analyse as of.
 */
export function buildDemoRecords({ now = new Date(), seed, tension = 0, deviceId, profile = PROFILE }) {
  if (!deviceId) throw new Error("deviceId is required");
  if (!Number.isInteger(seed)) throw new Error("seed must be a whole number");
  const rng = mulberry32(seed);
  const end = new Date(Math.floor(now.getTime() / 60000) * 60000);
  const today = Date.UTC(end.getUTCFullYear(), end.getUTCMonth(), end.getUTCDate());
  const records = [];
  for (let d = HISTORY_DAYS; d >= 1; d -= 1) {
    const dayShift = gaussian(rng) * 1.5; // a day-to-day difference
    for (let i = 0; i < WINDOWS_PER_DAY; i += 1) {
      const at = new Date(today - d * 86400000 + 7 * 3600000 + i * SPACING_MINUTES * 60000);
      const v = oneWindow(rng, profile, 0, dayShift, at.getUTCHours() + at.getUTCMinutes() / 60);
      records.push({
        recordedAt: at.toISOString(), source: "SIMULATED", deviceId, windowSeconds: 60, ...v,
        steps: Math.floor(rng() * 3), qualityScore: 0.9,
      });
    }
  }
  for (let i = 0; i < CURRENT_MINUTES; i += 1) {
    const at = new Date(end.getTime() - (CURRENT_MINUTES - i) * 60000);
    const v = oneWindow(rng, profile, tension, 0, at.getUTCHours() + at.getUTCMinutes() / 60);
    records.push({ recordedAt: at.toISOString(), source: "SIMULATED", deviceId, windowSeconds: 60, ...v, steps: 1, qualityScore: 0.9 });
  }
  return { records, end };
}

/** The backend takes at most 1000 records in one request. */
export function chunk(items, size = 1000) {
  const out = [];
  for (let i = 0; i < items.length; i += size) out.push(items.slice(i, i + size));
  return out;
}

/** A random whole-number seed from the browser's own random source. */
export function randomSeed(cryptoImpl = globalThis.crypto) {
  const a = new Uint32Array(1);
  cryptoImpl.getRandomValues(a);
  return a[0];
}

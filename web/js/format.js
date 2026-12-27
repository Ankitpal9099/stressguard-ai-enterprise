// Pure helpers: names, numbers, dates and the drawing maths of the gauge and the little trend chart.
// Nothing here touches the page, so all of it is tested with plain Node (test/format.test.mjs).

export const LEVELS = {
  LOW: { label: "Low", tone: "low", text: "close to your usual resting state" },
  MODERATE: { label: "Moderate", tone: "moderate", text: "somewhat away from your usual resting state" },
  HIGH: { label: "High", tone: "high", text: "far from your usual resting state" },
};

export function levelInfo(level) {
  return LEVELS[level] || { label: "Unknown", tone: "none", text: "no level" };
}

export const METRICS = {
  HEART_RATE: { label: "Heart rate", short: "HR", digits: 1 },
  HRV_RMSSD: { label: "Heart-rate variability (HRV)", short: "HRV", digits: 1 },
  RESPIRATION_RATE: { label: "Breathing rate", short: "Breathing", digits: 1 },
  SKIN_TEMPERATURE: { label: "Skin temperature", short: "Skin temp.", digits: 1 },
  EDA: { label: "Skin conductance (EDA)", short: "EDA", digits: 2 },
};

export function metricLabel(metric) {
  return (METRICS[metric] || { label: String(metric) }).label;
}

const UNIT_TEXT = { bpm: "bpm", ms: "ms", "breaths/min": "breaths/min", "°C": "°C", "µS": "µS" };

export function formatValue(metric, value, unit) {
  const digits = (METRICS[metric] || { digits: 1 }).digits;
  if (!Number.isFinite(value)) return "-";
  const u = unit ? " " + (UNIT_TEXT[unit] || unit) : "";
  return value.toFixed(digits) + u;
}

export const BASIS = {
  SIMULATED: { label: "Demo data (SIMULATED)", short: "SIMULATED", tone: "demo" },
  MEASURED: { label: "Real readings (MEASURED)", short: "MEASURED", tone: "real" },
  USER_ENTERED: { label: "Typed in (USER_ENTERED)", short: "USER_ENTERED", tone: "typed" },
  UNAVAILABLE: { label: "Gap (UNAVAILABLE)", short: "UNAVAILABLE", tone: "none" },
};

export function basisInfo(basis) {
  return BASIS[basis] || { label: String(basis), short: String(basis), tone: "none" };
}

export function clamp(x, lo, hi) {
  return Math.min(hi, Math.max(lo, x));
}

/** One decimal for the index, never "100.0" for 99.96 style rounding surprises. */
export function formatIndex(x) {
  if (!Number.isFinite(x)) return "-";
  return String(Math.round(clamp(x, 0, 100)));
}

export function formatPercent(x) {
  if (!Number.isFinite(x)) return "-";
  return Math.round(clamp(x, 0, 1) * 100) + " %";
}

export function formatSigned(x, digits = 1) {
  if (!Number.isFinite(x)) return "-";
  const s = Math.abs(x).toFixed(digits);
  return (x < 0 ? "-" : "+") + s;
}

export function formatDateTime(iso, locale, timeZone) {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "-";
  return new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short", timeZone }).format(d);
}

/** A file size in words: "850 bytes", "12.4 KB", "3.1 MB". */
export function formatBytes(n) {
  const v = typeof n === "number" ? n : NaN;
  if (!Number.isFinite(v) || v < 0) return "unknown size";
  if (v < 1000) return `${Math.round(v)} bytes`;
  if (v < 1000 * 1000) return `${(v / 1000).toFixed(1)} KB`;
  return `${(v / 1000 / 1000).toFixed(1)} MB`;
}

export function formatDay(day, locale, timeZone) {
  const d = new Date(day + "T12:00:00Z");
  if (Number.isNaN(d.getTime())) return String(day);
  return new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeZone: timeZone || "UTC" }).format(d);
}

/** A short day for chart labels, without the year (the full date is in the text under the chart). */
export function formatDayShort(day, locale, timeZone) {
  const d = new Date(day + "T12:00:00Z");
  if (Number.isNaN(d.getTime())) return String(day);
  return new Intl.DateTimeFormat(locale, { day: "numeric", month: "short", timeZone: timeZone || "UTC" }).format(d);
}

// ------------------------------------------------------------------------------------------------ the gauge

/** The gauge is a half circle: index 0 is the left end (angle 180 degrees), index 100 the right end (angle 0). */
export function indexToAngle(index) {
  return Math.PI * (1 - clamp(index, 0, 100) / 100);
}

export function polar(cx, cy, r, angle) {
  return { x: round(cx + r * Math.cos(angle)), y: round(cy - r * Math.sin(angle)) };
}

function round(x) {
  return Math.round(x * 100) / 100;
}

/** SVG path of an arc on the gauge between two index values. */
export function arcPath(cx, cy, r, fromIndex, toIndex) {
  const a0 = polar(cx, cy, r, indexToAngle(fromIndex));
  const a1 = polar(cx, cy, r, indexToAngle(toIndex));
  // the arc always runs left to right over the top: sweep flag 1, never longer than a half circle
  return `M ${a0.x} ${a0.y} A ${r} ${r} 0 0 1 ${a1.x} ${a1.y}`;
}

export const GAUGE = { cx: 130, cy: 128, r: 96, low: 33, high: 66 };

/** Everything the view needs to draw the gauge for one index. */
export function gaugeGeometry(index) {
  const { cx, cy, r, low, high } = GAUGE;
  const bands = [
    { tone: "low", d: arcPath(cx, cy, r, 0, low) },
    { tone: "moderate", d: arcPath(cx, cy, r, low, high) },
    { tone: "high", d: arcPath(cx, cy, r, high, 100) },
  ];
  const angle = indexToAngle(index);
  const inner = polar(cx, cy, r - 24, angle);
  const outer = polar(cx, cy, r + 12, angle);
  const dot = polar(cx, cy, r, angle);
  return { bands, needle: { x1: inner.x, y1: inner.y, x2: outer.x, y2: outer.y }, dot, angle };
}

// ------------------------------------------------------------------------------------------------ the trend chart

/**
 * points: [{day, stressIndex}], forecast: {day, stressIndex, low, high} or null. Returns pixel positions inside a box
 * of width w and height h with a margin, the y axis is always 0 to 100 so two charts can be compared by eye.
 */
export function trendGeometry(points, forecast, w = 280, h = 150, margin = 16, gutter = 24) {
  const all = points.map((p) => ({ day: p.day, v: p.stressIndex, kind: "past" }));
  if (forecast) all.push({ day: forecast.day, v: forecast.stressIndex, kind: "forecast", low: forecast.low, high: forecast.high });
  const n = all.length;
  const right = w - gutter - margin; // the gutter at the right end holds the labels of the two level lines
  const x = (i) => (n <= 1 ? (margin + right) / 2 : margin + (i * (right - margin)) / (n - 1));
  const y = (v) => round(margin + (1 - clamp(v, 0, 100) / 100) * (h - 2 * margin));
  const items = all.map((p, i) => ({ ...p, x: round(x(i)), y: y(p.v), yLow: p.low == null ? null : y(p.low), yHigh: p.high == null ? null : y(p.high) }));
  const past = items.filter((p) => p.kind === "past");
  const line = past.map((p, i) => `${i === 0 ? "M" : "L"} ${p.x} ${p.y}`).join(" ");
  const fc = items.find((p) => p.kind === "forecast") || null;
  const dash = fc && past.length ? `M ${past[past.length - 1].x} ${past[past.length - 1].y} L ${fc.x} ${fc.y}` : "";
  return { items, line, dash, forecast: fc, w, h, margin, gutter, yLevels: [{ value: 66, y: y(66) }, { value: 33, y: y(33) }] };
}

export function trendWords(direction, slope) {
  if (direction === "RISING") return `rising (about ${Math.abs(slope).toFixed(1)} points a day)`;
  if (direction === "FALLING") return `falling (about ${Math.abs(slope).toFixed(1)} points a day)`;
  if (direction === "STABLE") return "about the same from day to day";
  return "no direction can be given";
}

// ------------------------------------------------------------------------------------------------ the diverging bar

/** Where the bar of one signal starts and how wide it is, in percent of the full width. Centre = the usual value. */
export function divergingBar(zDir, maxZ = 4) {
  const z = clamp(Number.isFinite(zDir) ? zDir : 0, -maxZ, maxZ);
  const half = (Math.abs(z) / maxZ) * 50;
  return { left: z >= 0 ? 50 : 50 - half, width: half, towards: z > 0 ? "arousal" : z < 0 ? "calm" : "usual" };
}

// ------------------------------------------------------------------------------------------------ the Home dashboard (phase U3)
// Pure maths for the ring, the little line charts and the bars. Every number drawn comes from stored summaries or saved
// results; a missing value is left out and a gap stays a gap (nothing is filled in or smoothed over).

/** The ring of a result: a full circle drawn with one dash. value 0 to 100. */
export function ringGeometry(index, r = 52) {
  const circumference = 2 * Math.PI * r;
  const value = Number.isFinite(index) ? clamp(index, 0, 100) : 0;
  const filled = (circumference * value) / 100;
  return { r, circumference: round(circumference), value, filled: round(filled), rest: round(circumference - filled) };
}

/**
 * The points of one metric from stored summaries (the API sends the newest first), oldest first. A summary that has no value
 * for the metric is skipped, never replaced by a guess. windowMs keeps only the summaries at most that long before the newest.
 */
export function seriesPoints(items, key, windowMs = Infinity) {
  const pts = [];
  for (const item of Array.isArray(items) ? items : []) {
    if (!item) continue;
    const raw = item[key];
    if (raw === null || raw === undefined || raw === "") continue;
    const v = Number(raw);
    const t = Date.parse(item.recordedAt);
    if (Number.isFinite(v) && Number.isFinite(t)) pts.push({ t, v });
  }
  pts.sort((a, b) => a.t - b.t);
  if (!pts.length || !Number.isFinite(windowMs)) return pts;
  const from = pts[pts.length - 1].t - windowMs;
  return pts.filter((p) => p.t >= from);
}

/**
 * A line chart of points [{t, v}] (oldest first) in a box w by h. The line is BROKEN wherever two summaries are further apart
 * than gapMs, so a gap in the data is drawn as a gap. Without a gapMs the data's own rhythm decides: more than 2.5 times the
 * usual (median) spacing, and at least 90 seconds. So a band that stores one summary a minute breaks after two missing
 * minutes, and the demo data (one every 5 minutes) after 12.5 minutes. Returns null for no points.
 */
export function sparkGeometry(points, { w = 240, h = 56, pad = 5, gapMs = null } = {}) {
  if (!Array.isArray(points) || points.length === 0) return null;
  if (!Number.isFinite(gapMs)) {
    const deltas = points.slice(1).map((p, i) => p.t - points[i].t).sort((a, b) => a - b);
    const median = deltas.length ? deltas[Math.floor(deltas.length / 2)] : 0;
    gapMs = Math.max(2.5 * median, 90 * 1000);
  }
  let vmin = Infinity;
  let vmax = -Infinity;
  for (const p of points) {
    vmin = Math.min(vmin, p.v);
    vmax = Math.max(vmax, p.v);
  }
  const t0 = points[0].t;
  const t1 = points[points.length - 1].t;
  const x = (t) => (t1 === t0 ? w / 2 : pad + ((t - t0) / (t1 - t0)) * (w - 2 * pad));
  const y = (v) => (vmax === vmin ? h / 2 : pad + (1 - (v - vmin) / (vmax - vmin)) * (h - 2 * pad));
  const segments = [];
  let current = [];
  points.forEach((p, i) => {
    if (i > 0 && p.t - points[i - 1].t > gapMs) {
      segments.push(current);
      current = [];
    }
    current.push({ x: round(x(p.t)), y: round(y(p.v)) });
  });
  segments.push(current);
  const line = segments.map((seg) => seg.map((p, i) => `${i ? "L" : "M"} ${p.x} ${p.y}`).join(" ")).join(" ");
  const area = segments.filter((seg) => seg.length > 1)
    .map((seg) => `M ${seg[0].x} ${h - pad} ` + seg.map((p) => `L ${p.x} ${p.y}`).join(" ") + ` L ${seg[seg.length - 1].x} ${h - pad} Z`).join(" ");
  const last = segments[segments.length - 1];
  return { w, h, line, area, last: last[last.length - 1], min: vmin, max: vmax, count: points.length, segments: segments.length, spanMs: t1 - t0 };
}

/**
 * The average of the newest recentMs against the average of the summaries before them (all inside the same view). Plain
 * averages of stored values, nothing else. null when either side has fewer than minEach summaries. "flat" means the two
 * averages differ by at most flatShare of the earlier one.
 */
export function seriesChange(points, { recentMs = 15 * 60 * 1000, minEach = 5, flatShare = 0.02 } = {}) {
  if (!Array.isArray(points) || points.length < 2 * minEach) return null;
  const split = points[points.length - 1].t - recentMs;
  const recent = points.filter((p) => p.t > split);
  const earlier = points.filter((p) => p.t <= split);
  if (recent.length < minEach || earlier.length < minEach) return null;
  const mean = (a) => a.reduce((sum, p) => sum + p.v, 0) / a.length;
  const recentMean = mean(recent);
  const earlierMean = mean(earlier);
  const delta = recentMean - earlierMean;
  const direction = Math.abs(delta) <= Math.abs(earlierMean) * flatShare ? "flat" : delta > 0 ? "up" : "down";
  return { recentMean, earlierMean, delta, direction, recentCount: recent.length, earlierCount: earlier.length };
}

/** Bars for saved results [{stressIndex, level}] (oldest first). Only the last maxBars are drawn. The scale is always 0 to 100. */
export function barGeometry(items, { w = 260, h = 124, pad = 6, labelH = 20, valueH = 18, maxBars = 10 } = {}) {
  const list = (Array.isArray(items) ? items : []).slice(-maxBars);
  if (!list.length) return { w, h, bars: [], baseline: h - labelH };
  const slot = (w - 2 * pad) / list.length;
  const barW = Math.min(slot * 0.62, 30);
  const chartH = h - labelH - valueH;
  const bars = list.map((item, i) => {
    const value = clamp(Number(item.stressIndex), 0, 100);
    const barH = Math.max(3, (chartH * value) / 100);
    const cx = pad + i * slot + slot / 2;
    return { x: round(cx - barW / 2), y: round(h - labelH - barH), w: round(barW), h: round(barH), cx: round(cx), value, level: item.level, when: item.createdAt };
  });
  return { w, h, bars, baseline: h - labelH };
}

/** "27 Dec" for a date and time; the day is read in the viewer's time zone. */
export function formatDateShort(iso, locale = "en-GB", timeZone) {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "";
  return d.toLocaleDateString(locale, { day: "numeric", month: "short", ...(timeZone ? { timeZone } : {}) });
}

/** Good morning, afternoon or evening for the clock of the device. */
export function greetingWord(date = new Date()) {
  const hour = date.getHours();
  if (hour < 5) return "Hello";
  if (hour < 12) return "Good morning";
  if (hour < 18) return "Good afternoon";
  return "Good evening";
}

/** The five signals the overview can draw, as the API names them in a stored summary. */
export const DASH_SIGNALS = [
  { key: "heartRateBpm", metric: "HEART_RATE", unit: "bpm", label: "Heart rate" },
  { key: "hrvRmssdMs", metric: "HRV_RMSSD", unit: "ms", label: "Heart-rate variability (HRV)" },
  { key: "respirationRateBpm", metric: "RESPIRATION_RATE", unit: "breaths/min", label: "Breathing rate" },
  { key: "skinTemperatureC", metric: "SKIN_TEMPERATURE", unit: "\u00b0C", label: "Skin temperature" },
  { key: "edaMicrosiemens", metric: "EDA", unit: "\u00b5S", label: "Skin conductance (EDA)" },
];

/** A length of time in plain words: "under 1 min", "42 min", "1 h 40 min", "3 days". */
export function spanWords(ms) {
  if (!Number.isFinite(ms) || ms < 0) return "";
  const minutes = Math.round(ms / 60000);
  if (minutes < 1) return "under 1 min";
  if (minutes < 60) return `${minutes} min`;
  if (minutes < 48 * 60) {
    const hours = Math.floor(minutes / 60);
    const rest = minutes % 60;
    return rest ? `${hours} h ${rest} min` : `${hours} h`;
  }
  const days = Math.round(minutes / (24 * 60));
  return `${days} days`;
}

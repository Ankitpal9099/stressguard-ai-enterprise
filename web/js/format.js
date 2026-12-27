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

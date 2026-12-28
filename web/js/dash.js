// The overview at the top of the Home screen (phase U3): a ring for the latest saved result, bars for the last saved
// results, and one small card per signal with a line chart of the newest stored summaries.
// Rules of this file: every number drawn comes from a stored summary or a saved result of this person; a value that was
// never stored is left out (a gap stays a gap); nothing is smoothed, filled in or guessed; every picture also has its
// numbers in words (aria-label and the line under it); the basis (SIMULATED, MEASURED, USER_ENTERED) is shown on every card.
// Pure drawing: it builds elements with h() and never touches the page by itself (js/app.js puts the result in place).

import { h } from "./dom.js";
import { basisBadge } from "./views.js";
import {
  DASH_SIGNALS, barGeometry, basisInfo, formatDateShort, formatDateTime, formatIndex, formatSigned, formatValue, greetingWord,
  levelInfo, ringGeometry, seriesChange, seriesPoints, sparkGeometry, spanWords,
} from "./format.js";

const MAX_BARS = 10;
const MIN = 60 * 1000;
export const CHART_WINDOW_MS = 3 * 60 * MIN; // a signal card draws the newest 3 hours of what is stored ...
export const MIN_CHART_POINTS = 8; // ... unless that leaves too few points to draw a line; then it draws everything that was loaded
export const COMPARE_RECENT_MS = 5 * MIN; // and compares the newest 5 minutes with the rest of what the chart shows

function clock(t) {
  return formatDateTime(new Date(t).toISOString());
}

/** The ring: the latest saved result as a share of a full circle (0 to 100). */
export function ringTile(latest) {
  const g = ringGeometry(latest ? latest.stressIndex : 0);
  const lv = latest ? levelInfo(latest.level) : null;
  const label = latest
    ? `Latest saved result: index ${formatIndex(latest.stressIndex)} out of 100, level ${lv.label}.`
    : "No saved result yet.";
  const svg = h("svg", { class: "ring", viewBox: "0 0 120 120", role: "img", "aria-label": label },
    h("circle", { class: "ring-track", cx: 60, cy: 60, r: g.r, fill: "none" }),
    latest && g.filled > 0
      ? h("circle", { class: `ring-fill ring-${lv.tone}`, cx: 60, cy: 60, r: g.r, fill: "none", "stroke-dasharray": `${g.filled} ${g.rest}`, transform: "rotate(-90 60 60)" })
      : null,
    h("text", { class: "ring-num", x: 60, y: 67, "text-anchor": "middle" }, latest ? formatIndex(latest.stressIndex) : "-"),
    h("text", { class: "ring-sub", x: 60, y: 85, "text-anchor": "middle" }, "out of 100"));
  return h("article", { class: "tile tile-ring" },
    h("header", { class: "tile-head" }, h("h3", null, "Latest result"), latest ? basisBadge(latest.dataBasis) : null),
    svg,
    latest
      ? [h("p", { class: `tile-level tone-${lv.tone}` }, `Level: ${lv.label}`),
        h("p", { class: "tile-foot" }, `Saved ${formatDateTime(latest.createdAt)}. Your signals were ${lv.text}.`)]
      : h("p", { class: "tile-foot" }, "No result yet. Press Analyse my data below to make one."));
}

/** Bars for the last saved results, oldest on the left. The scale is always 0 to 100. results: oldest first. */
export function barsTile(results) {
  const list = (Array.isArray(results) ? results : []).slice(-MAX_BARS);
  const g = barGeometry(list, { maxBars: MAX_BARS });
  const last = g.bars.length - 1;
  const words = g.bars.map((b) => `${formatIndex(b.value)} (${levelInfo(b.level).label})`).join(", ");
  const svg = h("svg", { class: "bars", viewBox: `0 0 ${g.w} ${g.h}`, role: "img", "aria-label": `Your last ${g.bars.length} saved results, oldest to newest: ${words}.` },
    h("line", { class: "bars-base", x1: 0, y1: g.baseline, x2: g.w, y2: g.baseline }),
    g.bars.map((b, i) => h("g", null,
      h("rect", { class: `bar bar-${levelInfo(b.level).tone}`, x: b.x, y: b.y, width: b.w, height: b.h, rx: 3 }),
      h("text", { class: "bar-val", x: b.cx, y: b.y - 4, "text-anchor": "middle" }, formatIndex(b.value)),
      i === 0 || i === last
        ? h("text", { class: "bar-day", x: i === 0 && last > 0 ? Math.max(b.cx - b.w / 2, 0) : b.cx, y: g.h - 3, "text-anchor": i === 0 && last > 0 ? "start" : last === 0 ? "middle" : "end" }, formatDateShort(b.when))
        : null)));
  return h("article", { class: "tile tile-bars" },
    h("header", { class: "tile-head" }, h("h3", null, "Saved results over time")),
    svg,
    h("p", { class: "tile-foot" }, `Your last ${g.bars.length} saved results, oldest on the left. Each bar is one analysis, 0 to 100. Bars are coloured by level.`));
}

/** The points a signal card draws: the newest 3 hours, or all loaded summaries when the 3 hours hold fewer than 8 values. */
export function chartPoints(items, key) {
  const recent = seriesPoints(items, key, CHART_WINDOW_MS);
  return recent.length >= MIN_CHART_POINTS ? recent : seriesPoints(items, key);
}

/** One signal: the newest stored value, a line of the newest summaries and how the last 15 minutes compare with the rest. */
export function signalTile(sig, items, basis) {
  const points = chartPoints(items, sig.key);
  const head = h("header", { class: "tile-head" }, h("h3", null, sig.label), basisBadge(basis));
  if (!points.length) {
    return h("article", { class: "tile tile-empty" }, head,
      h("p", { class: "tile-foot" }, `No ${sig.label.toLowerCase()} values are stored in your ${basisInfo(basis).short} summaries. Nothing is shown instead of a guess.`));
  }
  const geo = sparkGeometry(points);
  const latest = points[points.length - 1];
  const change = seriesChange(points, { recentMs: COMPARE_RECENT_MS, minEach: 5 });
  const span = spanWords(geo.spanMs);
  const digitsOf = (v) => formatValue(sig.metric, v);
  const label = `${sig.label}: newest ${digitsOf(latest.v)} ${sig.unit}. The ${geo.count} newest summaries cover ${span}; lowest ${digitsOf(geo.min)}, highest ${digitsOf(geo.max)}.`;
  const svg = h("svg", { class: "spark", viewBox: `0 0 ${geo.w} ${geo.h}`, role: "img", "aria-label": label },
    geo.area ? h("path", { class: "spark-area", d: geo.area }) : null,
    h("path", { class: "spark-line", d: geo.line, fill: "none" }),
    h("circle", { class: "spark-dot", cx: geo.last.x, cy: geo.last.y, r: 3.5 }));
  let compare = null;
  if (change) {
    const word = change.direction === "up" ? "Higher than earlier" : change.direction === "down" ? "Lower than earlier" : "About the same as earlier";
    compare = h("p", { class: "tile-compare" },
      h("strong", null, word),
      ` (${formatSigned(change.delta, sig.metric === "EDA" ? 2 : 1)} ${sig.unit}). Average of the last 5 min: ${digitsOf(change.recentMean)}; of the ${change.earlierCount} summaries before them on this chart: ${digitsOf(change.earlierMean)}.`);
  }
  return h("article", { class: "tile tile-signal" }, head,
    h("p", { class: "tile-value" }, h("span", { class: "tile-num" }, digitsOf(latest.v)), h("span", { class: "tile-unit" }, ` ${sig.unit}`)),
    svg,
    h("p", { class: "tile-foot" }, `Newest ${geo.count} stored summaries, covering ${span}. Newest at ${clock(latest.t)}.`),
    compare);
}

/**
 * The whole overview. results: saved results, oldest first (or []), items: stored summaries, newest first (or []),
 * total: how many summaries of any basis are stored. Returns the nodes for #dash-body.
 */
export function dashView({ results, items, basis, total, note = null, choice = true }) {
  const saved = Array.isArray(results) ? results : [];
  const stored = Array.isArray(items) ? items : [];
  if (!saved.length && !stored.length) {
    return h("div", { class: "tile tile-empty" },
      h("h3", null, "Nothing to show yet"),
      h("p", { class: "hint" }, total > 0
        ? (choice
          ? `You have summaries stored, but none labelled ${basisInfo(basis).short}. Choose another kind of data in Analyse below, or add data on the `
          : `You have real summaries stored, but none labelled ${basisInfo(basis).short} (readings from your band), so there is nothing to draw. Add data on the `)
        : (choice
          ? "Once you have stored summaries and a saved result, they are drawn here as charts. Add data on the "
          : "Once you have stored real summaries and a saved result, they are drawn here as charts. Connect your band on the "),
      h("a", { href: "#/devices" }, "Devices and data"), " page."),
      note);
  }
  const tiles = [ringTile(saved.length ? saved[saved.length - 1] : null)];
  if (saved.length >= 2) tiles.push(barsTile(saved));
  const signals = stored.length
    ? DASH_SIGNALS.map((sig) => signalTile(sig, stored, basis))
    : [h("article", { class: "tile tile-empty tile-wide" },
      h("header", { class: "tile-head" }, h("h3", null, "Signals"), basisBadge(basis)),
      h("p", { class: "tile-foot" }, `No ${basisInfo(basis).short} summaries are stored, so there are no signal charts. ${choice ? "Choose another kind of data in Analyse below." : "Connect your band on Devices and data."}`))];
  return h("div", null,
    h("div", { class: "dash-grid" }, tiles),
    choice
      ? h("p", { class: "dash-basis" }, "The signal cards below use your ", basisBadge(basis), " summaries (the choice in Analyse). The two kinds of data are never mixed.")
      : h("p", { class: "dash-basis" }, "The signal cards below use your real summaries only (", basisBadge(basis), ": readings from your band)."),
    h("div", { class: "dash-grid dash-signals" }, signals),
    note);
}

/** The greeting above the overview, read from the clock of the device. */
export function greeting(name, date = new Date()) {
  return name ? `${greetingWord(date)}, ${name}` : greetingWord(date);
}

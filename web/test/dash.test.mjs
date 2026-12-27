// The overview on the Home screen (js/dash.js), drawn into a tiny fake page so that plain Node can read what it built.
// What is checked: an empty person gets one honest card (not seven empty ones), a signal that was never stored is NOT drawn,
// a gap in the data is a gap in the line, every picture has its numbers in words, every card names its basis, and the ring and
// bars carry the saved results exactly as they were stored.
import test from "node:test";
import assert from "node:assert/strict";

class FakeNode {}
class FakeText extends FakeNode {
  constructor(text) { super(); this.text = String(text); }
}
class FakeElement extends FakeNode {
  constructor(tag) { super(); this.tag = tag; this.attrs = {}; this.children = []; }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  addEventListener() {}
  append(...nodes) { this.children.push(...nodes); }
}
globalThis.Node = FakeNode;
globalThis.document = {
  createElement: (tag) => new FakeElement(tag),
  createElementNS: (ns, tag) => new FakeElement(tag),
  createTextNode: (t) => new FakeText(t),
};

const { dashView, ringTile, barsTile, signalTile, greeting, chartPoints, CHART_WINDOW_MS } = await import("../js/dash.js");

const textOf = (n) => (n instanceof FakeText ? n.text : (n.children || []).map(textOf).join(""));
const all = (n, out = []) => {
  if (n instanceof FakeElement) { out.push(n); n.children.forEach((c) => all(c, out)); }
  return out;
};
const withClass = (n, cls) => all(n).filter((e) => (e.attrs.class || "").split(" ").includes(cls));
const MIN = 60 * 1000;
const T0 = Date.parse("2026-12-27T10:00:00Z");

/** n summaries one minute apart, newest first, heart rate only unless more is given. */
function summaries(n, extra = () => ({})) {
  return Array.from({ length: n }, (_, k) => {
    const i = n - 1 - k;
    return { recordedAt: new Date(T0 + i * MIN).toISOString(), heartRateBpm: 60 + (i % 20), hrvRmssdMs: null, respirationRateBpm: null, skinTemperatureC: null, edaMicrosiemens: null, ...extra(i) };
  });
}
const result = (index, level, day) => ({ stressIndex: index, level, createdAt: `2026-12-${String(day).padStart(2, "0")}T10:00:00Z`, dataBasis: "SIMULATED" });

test("nothing stored and nothing saved: one honest card, no empty charts, a link to where data is added", () => {
  const v = dashView({ results: [], items: [], basis: "SIMULATED", total: 0 });
  const text = textOf(v);
  assert.match(text, /Nothing to show yet/);
  assert.equal(all(v).filter((e) => e.tag === "svg").length, 0, "no picture is drawn from nothing");
  const link = all(v).find((e) => e.tag === "a");
  assert.equal(link.attrs.href, "#/devices");
});

test("data of another kind is stored but none of the chosen kind: it says so and does not mix the two", () => {
  const text = textOf(dashView({ results: [], items: [], basis: "MEASURED", total: 40 }));
  assert.match(text, /none labelled MEASURED/);
  assert.match(text, /another kind of data/);
});

test("summaries but no saved result: the ring is empty with no fill, there are no bars, the signal cards are drawn", () => {
  const v = dashView({ results: [], items: summaries(40), basis: "SIMULATED", total: 40 });
  assert.equal(withClass(v, "ring-fill").length, 0);
  assert.match(textOf(v), /No result yet/);
  assert.equal(withClass(v, "tile-bars").length, 0);
  assert.equal(withClass(v, "tile-signal").length, 1, "only the heart rate was stored");
  assert.equal(withClass(v, "tile-empty").length, 4, "the four signals that were never stored say so");
});

test("a signal that was never stored is not drawn: no line, no number, an honest sentence", () => {
  const tile = signalTile({ key: "hrvRmssdMs", metric: "HRV_RMSSD", unit: "ms", label: "Heart-rate variability (HRV)" }, summaries(40), "SIMULATED");
  assert.equal(withClass(tile, "spark-line").length, 0);
  assert.equal(withClass(tile, "tile-num").length, 0);
  assert.match(textOf(tile), /Nothing is shown instead of a guess/);
  assert.match(textOf(tile), /SIMULATED/);
});

test("a stored signal: newest value, a line, the words for the picture, the basis, and a comparison only when it can be made", () => {
  const sig = { key: "heartRateBpm", metric: "HEART_RATE", unit: "bpm", label: "Heart rate" };
  const items = summaries(60, (i) => ({ heartRateBpm: i >= 55 ? 80 : 70 }));
  const tile = signalTile(sig, items, "SIMULATED");
  assert.equal(textOf(withClass(tile, "tile-num")[0]), "80.0");
  const svg = all(tile).find((e) => e.tag === "svg");
  assert.equal(svg.attrs.role, "img");
  assert.match(svg.attrs["aria-label"], /Heart rate: newest 80\.0 bpm/);
  assert.match(svg.attrs["aria-label"], /60 newest summaries cover 59 min/);
  assert.match(svg.attrs["aria-label"], /lowest 70\.0, highest 80\.0/);
  assert.match(textOf(tile), /Higher than earlier/);
  assert.match(textOf(tile), /\+10\.0 bpm/);
  assert.match(textOf(tile), /Average of the last 5 min: 80\.0; of the 55 summaries before them on this chart: 70\.0/);
  assert.equal(withClass(tile, "badge").length, 1);
  const few = signalTile(sig, summaries(6), "SIMULATED");
  assert.equal(withClass(few, "tile-compare").length, 0, "six summaries are too few to compare");
  const nine = signalTile(sig, summaries(9), "SIMULATED");
  assert.equal(withClass(nine, "tile-compare").length, 0, "nine summaries: fewer than 5 before the newest 5 minutes");
});

test("a gap in the stored summaries is a gap in the drawn line", () => {
  const sig = { key: "heartRateBpm", metric: "HEART_RATE", unit: "bpm", label: "Heart rate" };
  const items = summaries(60).filter((s) => { const m = (Date.parse(s.recordedAt) - T0) / MIN; return m < 20 || m > 35; });
  const line = withClass(signalTile(sig, items, "SIMULATED"), "spark-line")[0];
  assert.equal((line.attrs.d.match(/M/g) || []).length, 2);
});

test("the ring shows the latest saved result as stored: value, level tone, words, basis", () => {
  const tile = ringTile(result(45, "MODERATE", 27));
  const svg = all(tile).find((e) => e.tag === "svg");
  assert.match(svg.attrs["aria-label"], /index 45 out of 100, level Moderate/);
  const fill = withClass(tile, "ring-fill")[0];
  assert.ok((fill.attrs.class || "").includes("ring-moderate"));
  assert.match(fill.attrs["stroke-dasharray"], /^\d+(\.\d+)? \d+(\.\d+)?$/);
  assert.equal(textOf(withClass(tile, "ring-num")[0]), "45");
  assert.match(textOf(tile), /Level: Moderate/);
  assert.match(textOf(tile), /SIMULATED/);
  const none = ringTile(null);
  assert.equal(textOf(withClass(none, "ring-num")[0]), "-", "no result is a dash, never a number");
  assert.match(all(none).find((e) => e.tag === "svg").attrs["aria-label"], /No saved result yet/);
});

test("the bars list the saved results oldest to newest and need at least two of them", () => {
  const list = [result(30, "LOW", 20), result(50, "MODERATE", 22), result(70, "HIGH", 27)];
  const tile = barsTile(list);
  assert.equal(withClass(tile, "bar").length, 3);
  assert.match(all(tile).find((e) => e.tag === "svg").attrs["aria-label"], /oldest to newest: 30 \(Low\), 50 \(Moderate\), 70 \(High\)/);
  assert.ok(withClass(tile, "bar-high").length === 1 && withClass(tile, "bar-low").length === 1);
  const v1 = dashView({ results: [result(40, "MODERATE", 27)], items: summaries(40), basis: "SIMULATED", total: 40 });
  assert.equal(withClass(v1, "tile-bars").length, 0, "one result is not a chart");
  const v2 = dashView({ results: [result(40, "MODERATE", 26), result(45, "MODERATE", 27)], items: summaries(40), basis: "SIMULATED", total: 40 });
  assert.equal(withClass(v2, "tile-bars").length, 1);
});

test("every picture has role img and a non-empty aria-label, and the page text names the basis", () => {
  const v = dashView({
    results: [result(40, "MODERATE", 26), result(45, "MODERATE", 27)],
    items: summaries(60, (i) => ({ hrvRmssdMs: 40 + (i % 5), respirationRateBpm: 14, skinTemperatureC: 33.2, edaMicrosiemens: 2.1 })),
    basis: "SIMULATED", total: 60,
  });
  const pictures = all(v).filter((e) => e.tag === "svg");
  assert.equal(pictures.length, 2 + 5, "ring, bars and five signal lines");
  for (const p of pictures) {
    assert.equal(p.attrs.role, "img");
    assert.ok((p.attrs["aria-label"] || "").length > 10);
  }
  assert.match(textOf(v), /never mixed/);
  assert.equal(withClass(v, "tile-signal").length, 5);
  assert.ok(withClass(v, "badge").length >= 7, "ring, five signals and the line under the grid name their basis");
});

test("the greeting uses the clock and the name, and no name still gives a greeting", () => {
  assert.equal(greeting("Asha", new Date(2026, 11, 27, 9)), "Good morning, Asha");
  assert.equal(greeting("", new Date(2026, 11, 27, 20)), "Good evening");
});

test("the chart draws the newest 3 hours, and everything loaded only when those hold too few values", () => {
  // a 20-hour hole between old 5-minute windows and the last 15 minutes (like the demo data)
  const old = Array.from({ length: 85 }, (_, i) => ({ recordedAt: new Date(T0 - 20 * 60 * MIN - i * 5 * MIN).toISOString(), heartRateBpm: 66 }));
  const now = summaries(15).map((s) => ({ ...s, recordedAt: new Date(Date.parse(s.recordedAt) + 0).toISOString() }));
  const items = [...now, ...old]; // newest first
  const pts = chartPoints(items, "heartRateBpm");
  assert.equal(pts.length, 15, "only the last 15 minutes are in the newest 3 hours");
  assert.ok(pts[pts.length - 1].t - pts[0].t < CHART_WINDOW_MS);
  // only 3 values in the last 3 hours: everything loaded is drawn instead
  const sparse = [...summaries(3), ...old];
  assert.equal(chartPoints(sparse, "heartRateBpm").length, 88);
  assert.equal(chartPoints([], "heartRateBpm").length, 0);
  const tile = signalTile({ key: "heartRateBpm", metric: "HEART_RATE", unit: "bpm", label: "Heart rate" }, items, "SIMULATED");
  assert.match(textOf(tile), /Newest 15 stored summaries, covering 14 min/);
});

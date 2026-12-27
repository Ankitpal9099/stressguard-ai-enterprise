import test from "node:test";
import assert from "node:assert/strict";
import {
  arcPath, basisInfo, clamp, divergingBar, formatDateTime, formatDay, formatDayShort, formatIndex, formatPercent, formatSigned, formatValue,
  gaugeGeometry, GAUGE, indexToAngle, levelInfo, metricLabel, polar, trendGeometry, trendWords,
} from "../js/format.js";

test("levels have a label, a tone and plain words; unknown levels are not made up", () => {
  assert.equal(levelInfo("LOW").label, "Low");
  assert.equal(levelInfo("MODERATE").tone, "moderate");
  assert.equal(levelInfo("HIGH").label, "High");
  assert.equal(levelInfo("SOMETHING").label, "Unknown");
  assert.equal(levelInfo(undefined).tone, "none");
});

test("every signal the engine can name has a readable label", () => {
  for (const m of ["HEART_RATE", "HRV_RMSSD", "RESPIRATION_RATE", "SKIN_TEMPERATURE", "EDA"]) assert.notEqual(metricLabel(m), m);
  assert.equal(metricLabel("NEW_ONE"), "NEW_ONE");
});

test("basis labels keep the four data labels apart", () => {
  const tones = ["SIMULATED", "MEASURED", "USER_ENTERED", "UNAVAILABLE"].map((b) => basisInfo(b).tone);
  assert.equal(new Set(tones.slice(0, 3)).size, 3);
  assert.equal(basisInfo("SIMULATED").short, "SIMULATED");
});

test("numbers: the index is a whole number between 0 and 100, never out of range", () => {
  assert.equal(formatIndex(97.46), "97");
  assert.equal(formatIndex(99.6), "100");
  assert.equal(formatIndex(-3), "0");
  assert.equal(formatIndex(250), "100");
  assert.equal(formatIndex(NaN), "-");
  assert.equal(formatPercent(0.73), "73 %");
  assert.equal(formatPercent(1.4), "100 %");
  assert.equal(formatSigned(3.456), "+3.5");
  assert.equal(formatSigned(-0.04), "-0.0");
  assert.equal(formatValue("HEART_RATE", 84.123, "bpm"), "84.1 bpm");
  assert.equal(formatValue("EDA", 2.5, "µS"), "2.50 µS");
  assert.equal(formatValue("HEART_RATE", Infinity), "-");
  assert.equal(clamp(5, 0, 3), 3);
});

test("dates are formatted for the person's own locale and never throw", () => {
  assert.match(formatDateTime("2026-12-27T10:00:00Z", "en-GB", "UTC"), /27 Dec 2026/);
  assert.equal(formatDateTime("not a date"), "-");
  assert.match(formatDay("2026-12-09", "en-GB"), /9 Dec 2026/);
  assert.equal(formatDay("nope"), "nope");
  assert.equal(formatDayShort("2026-12-09", "en-GB"), "9 Dec");
  assert.doesNotMatch(formatDayShort("2026-12-09", "en-US"), /2026/);
  assert.equal(formatDayShort("nope"), "nope");
});

test("gauge: index 0 is the left end, 50 the top, 100 the right end", () => {
  assert.ok(Math.abs(indexToAngle(0) - Math.PI) < 1e-9);
  assert.ok(Math.abs(indexToAngle(50) - Math.PI / 2) < 1e-9);
  assert.ok(Math.abs(indexToAngle(100)) < 1e-9);
  assert.equal(indexToAngle(-20), indexToAngle(0));
  assert.equal(indexToAngle(400), indexToAngle(100));
  const left = polar(GAUGE.cx, GAUGE.cy, GAUGE.r, indexToAngle(0));
  const top = polar(GAUGE.cx, GAUGE.cy, GAUGE.r, indexToAngle(50));
  const right = polar(GAUGE.cx, GAUGE.cy, GAUGE.r, indexToAngle(100));
  assert.equal(left.x, GAUGE.cx - GAUGE.r);
  assert.equal(right.x, GAUGE.cx + GAUGE.r);
  assert.equal(top.y, GAUGE.cy - GAUGE.r);
  assert.ok(Math.abs(left.y - GAUGE.cy) < 0.01 && Math.abs(right.y - GAUGE.cy) < 0.01);
});

test("gauge: three bands meet end to end and the needle points at the index", () => {
  const g = gaugeGeometry(80);
  assert.deepEqual(g.bands.map((b) => b.tone), ["low", "moderate", "high"]);
  const start = (d) => d.match(/^M (\S+ \S+) /)[1];
  const end = (d) => d.match(/(\S+ \S+)$/)[1];
  // the end of one band is the start of the next
  assert.equal(end(g.bands[0].d), start(g.bands[1].d));
  assert.equal(end(g.bands[1].d), start(g.bands[2].d));
  assert.equal(start(g.bands[0].d), `${GAUGE.cx - GAUGE.r} ${GAUGE.cy}`);
  assert.equal(end(g.bands[2].d), `${GAUGE.cx + GAUGE.r} ${GAUGE.cy}`);
  assert.match(arcPath(100, 100, 50, 0, 50), /^M 50 100 A 50 50 0 0 1 100 50$/);
  // index 80 is right of the middle and above the centre line
  assert.ok(g.dot.x > GAUGE.cx && g.dot.y < GAUGE.cy);
  assert.ok(g.needle.x2 > g.needle.x1);
});

test("diverging bar: the centre is the usual value, positive grows right, the width is capped", () => {
  assert.deepEqual(divergingBar(0), { left: 50, width: 0, towards: "usual" });
  assert.deepEqual(divergingBar(2), { left: 50, width: 25, towards: "arousal" });
  assert.deepEqual(divergingBar(-2), { left: 25, width: 25, towards: "calm" });
  assert.equal(divergingBar(99).width, 50);
  assert.equal(divergingBar(-99).left, 0);
  assert.equal(divergingBar(NaN).towards, "usual");
});

test("trend chart: higher index is higher on the chart, the forecast comes last, the scale is always 0 to 100", () => {
  const pts = [{ day: "2026-12-01", stressIndex: 10 }, { day: "2026-12-02", stressIndex: 50 }, { day: "2026-12-03", stressIndex: 90 }];
  const g = trendGeometry(pts, { day: "2026-12-04", stressIndex: 60, low: 40, high: 80 });
  assert.equal(g.items.length, 4);
  assert.ok(g.items[2].y < g.items[1].y && g.items[1].y < g.items[0].y);
  assert.equal(g.forecast.kind, "forecast");
  assert.ok(g.forecast.yHigh < g.forecast.yLow);
  assert.match(g.line, /^M .* L .* L /);
  assert.match(g.dash, /^M .* L /);
  assert.ok(g.items.every((p) => p.x >= g.margin && p.x <= g.w - g.gutter - g.margin), "all points stay left of the label gutter");
  assert.deepEqual(g.yLevels.map((l) => l.value), [66, 33]);
  assert.ok(g.yLevels[0].y < g.yLevels[1].y, "66 is drawn above 33");
  const none = trendGeometry(pts, null);
  assert.equal(none.forecast, null);
  assert.equal(none.dash, "");
});

test("trend words say what the numbers say", () => {
  assert.match(trendWords("RISING", 2.04), /rising .*2\.0 points a day/);
  assert.match(trendWords("FALLING", -1.17), /falling .*1\.2 points a day/);
  assert.match(trendWords("STABLE", 0), /same/);
  assert.match(trendWords(null, null), /no direction/);
});

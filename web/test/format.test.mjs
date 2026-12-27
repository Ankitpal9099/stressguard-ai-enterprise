import test from "node:test";
import assert from "node:assert/strict";
import {
  arcPath, basisInfo, clamp, divergingBar, formatDateTime, formatDay, formatDayShort, formatIndex, formatPercent, formatSigned, formatValue,
  gaugeGeometry, GAUGE, indexToAngle, levelInfo, metricLabel, polar, trendGeometry, trendWords,
  barGeometry, DASH_SIGNALS, formatDateShort, greetingWord, ringGeometry, seriesChange, seriesPoints, sparkGeometry, spanWords,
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

// ------------------------------------------------------------------------------------------------ the Home overview (U3)

const MIN = 60 * 1000;
const T0 = Date.parse("2026-12-27T10:00:00Z");
/** n summaries one minute apart, newest first (as the API sends them); hr gives the value of minute i (0 = oldest). */
const minutes = (n, hr = (i) => 60 + i) => Array.from({ length: n }, (_, k) => {
  const i = n - 1 - k;
  return { recordedAt: new Date(T0 + i * MIN).toISOString(), heartRateBpm: hr(i), hrvRmssdMs: null };
});

test("ring: the filled part is the share of the circle, clamped to 0 to 100", () => {
  const g = ringGeometry(25, 50);
  assert.equal(g.value, 25);
  assert.ok(Math.abs(g.filled - g.circumference / 4) < 0.02);
  assert.ok(Math.abs(g.filled + g.rest - g.circumference) < 0.02);
  assert.equal(ringGeometry(250).value, 100);
  assert.equal(ringGeometry(-5).value, 0);
  assert.equal(ringGeometry(NaN).filled, 0, "no number draws no fill");
  assert.equal(ringGeometry(undefined).filled, 0);
});

test("seriesPoints: oldest first, a missing value is skipped and never replaced, a window keeps only the newest part", () => {
  const items = minutes(10);
  items[3].heartRateBpm = null; // one summary without a heart rate
  items[4].heartRateBpm = undefined;
  const pts = seriesPoints(items, "heartRateBpm");
  assert.equal(pts.length, 8, "two summaries had no value and are left out");
  assert.ok(pts.every((p, i) => i === 0 || p.t > pts[i - 1].t), "oldest first");
  assert.equal(seriesPoints(items, "hrvRmssdMs").length, 0, "a signal that was never stored gives no points");
  assert.equal(seriesPoints(items, "heartRateBpm", 3 * MIN).length, 3, "the newest 3 minutes hold minutes 9, 8, 7 and 6; minute 6 has no value and is not invented");
  assert.equal(seriesPoints(items, "heartRateBpm", 5 * MIN).length, 4, "minutes 9 to 4: minutes 6 and 5 have no value, so 9, 8, 7 and 4 are kept");
  assert.deepEqual(seriesPoints(null, "heartRateBpm"), []);
  assert.deepEqual(seriesPoints([null, { recordedAt: "nonsense", heartRateBpm: 70 }, { recordedAt: new Date(T0).toISOString(), heartRateBpm: "abc" }], "heartRateBpm"), []);
  assert.equal(seriesPoints([{ recordedAt: new Date(T0).toISOString(), heartRateBpm: 0 }], "heartRateBpm").length, 1, "zero is a real value");
});

test("sparkGeometry: the line is broken where the data has a gap, and stays inside the box", () => {
  const pts = seriesPoints(minutes(30), "heartRateBpm");
  const whole = sparkGeometry(pts);
  assert.equal(whole.segments, 1);
  assert.equal((whole.line.match(/M/g) || []).length, 1);
  assert.equal(whole.count, 30);
  assert.equal(whole.min, 60);
  assert.equal(whole.max, 89);
  // cut 10 minutes out of the middle
  const cut = pts.filter((p) => p.t < T0 + 10 * MIN || p.t > T0 + 20 * MIN);
  const broken = sparkGeometry(cut);
  assert.equal(broken.segments, 2);
  assert.equal((broken.line.match(/M/g) || []).length, 2, "a gap in the data is a gap in the line");
  for (const m of whole.line.matchAll(/[ML] ([\d.]+) ([\d.]+)/g)) {
    assert.ok(Number(m[1]) >= 0 && Number(m[1]) <= whole.w && Number(m[2]) >= 0 && Number(m[2]) <= whole.h);
  }
  assert.ok(whole.last.x > whole.w / 2, "the last point is the newest, on the right");
  assert.equal(sparkGeometry([]), null);
  assert.equal(sparkGeometry(null), null);
});

test("sparkGeometry: the gap rule follows the data's own spacing", () => {
  // 5-minute data stays one line (a step of exactly 5 minutes is not a gap), a 20-hour hole breaks it
  const every5 = Array.from({ length: 30 }, (_, i) => ({ t: T0 + i * 5 * MIN, v: 70 + (i % 3) }));
  assert.equal(sparkGeometry(every5).segments, 1);
  const withHole = [...every5, ...Array.from({ length: 15 }, (_, i) => ({ t: T0 + 20 * 60 * MIN + i * MIN, v: 75 }))];
  const g = sparkGeometry(withHole);
  assert.equal(g.segments, 2, "the hole between the two runs is a gap");
  // one-minute data: one missing minute is still a line, three missing minutes are a gap
  const base = Array.from({ length: 20 }, (_, i) => ({ t: T0 + i * MIN, v: 70 }));
  assert.equal(sparkGeometry(base.filter((p) => p.t !== T0 + 7 * MIN)).segments, 1);
  assert.equal(sparkGeometry(base.filter((p) => ![7, 8, 9].some((m) => p.t === T0 + m * MIN))).segments, 2);
  // an explicit gapMs still wins
  assert.equal(sparkGeometry(every5, { gapMs: 4 * MIN }).segments, 30, "every point alone when the limit is below the spacing");
});

test("sparkGeometry: one point and a flat series do not divide by zero", () => {
  const one = sparkGeometry([{ t: T0, v: 70 }]);
  assert.equal(one.count, 1);
  assert.ok(Number.isFinite(one.last.x) && Number.isFinite(one.last.y));
  assert.equal(one.area, "", "no area under a single point");
  const flat = sparkGeometry(seriesPoints(minutes(12, () => 70), "heartRateBpm"));
  assert.ok(!/NaN|Infinity/.test(flat.line + flat.area));
  assert.equal(flat.min, flat.max);
});

test("seriesChange: plain averages of the newest 15 minutes against the summaries before them, never guessed", () => {
  const rising = seriesPoints(minutes(60, (i) => (i >= 45 ? 80 : 70)), "heartRateBpm");
  const c = seriesChange(rising);
  assert.equal(c.direction, "up");
  assert.equal(c.recentMean, 80);
  assert.equal(c.earlierMean, 70);
  assert.equal(c.delta, 10);
  assert.equal(c.recentCount + c.earlierCount, 60);
  assert.equal(seriesChange(seriesPoints(minutes(60, (i) => (i >= 45 ? 60 : 70)), "heartRateBpm")).direction, "down");
  assert.equal(seriesChange(seriesPoints(minutes(60, () => 70), "heartRateBpm")).direction, "flat");
  assert.equal(seriesChange(seriesPoints(minutes(60, (i) => (i >= 45 ? 70.5 : 70)), "heartRateBpm")).direction, "flat", "within 2 percent is the same");
  assert.equal(seriesChange(seriesPoints(minutes(8), "heartRateBpm")), null, "too few summaries: no comparison");
  assert.equal(seriesChange(seriesPoints(minutes(14), "heartRateBpm")), null, "fewer than 5 on one side: no comparison");
  assert.equal(seriesChange(null), null);
});

test("barGeometry: bars start at 0, the scale is 0 to 100, only the newest are drawn", () => {
  const items = Array.from({ length: 20 }, (_, i) => ({ stressIndex: i * 5, level: "LOW", createdAt: "2026-12-27T10:00:00Z" }));
  const g = barGeometry(items);
  assert.equal(g.bars.length, 14, "at most 14 bars");
  assert.equal(g.bars[g.bars.length - 1].value, 95, "the newest is kept");
  for (const b of g.bars) assert.ok(b.y + b.h <= g.baseline + 0.01 && b.y >= 0, "inside the chart");
  assert.ok(g.bars[1].h > g.bars[0].h, "a higher index is a taller bar");
  assert.equal(g.bars[0].when, "2026-12-27T10:00:00Z");
  const hundred = barGeometry([{ stressIndex: 100, level: "HIGH" }, { stressIndex: 0, level: "LOW" }]);
  assert.ok(hundred.bars[0].h > hundred.bars[1].h);
  assert.ok(hundred.bars[1].h >= 3, "a zero stays visible as a thin bar");
  assert.deepEqual(barGeometry([]).bars, []);
  assert.deepEqual(barGeometry(null).bars, []);
});

test("spanWords, formatDateShort, greetingWord and the signal list", () => {
  assert.equal(spanWords(10 * 1000), "under 1 min");
  assert.equal(spanWords(42 * MIN), "42 min");
  assert.equal(spanWords(60 * MIN), "1 h");
  assert.equal(spanWords(100 * MIN), "1 h 40 min");
  assert.equal(spanWords(72 * 60 * MIN), "3 days");
  assert.equal(spanWords(NaN), "");
  assert.equal(spanWords(-1), "");
  assert.equal(formatDateShort("2026-12-27T10:00:00Z", "en-GB", "UTC"), "27 Dec");
  assert.equal(formatDateShort("nonsense"), "");
  assert.equal(greetingWord(new Date(2026, 11, 27, 3)), "Hello");
  assert.equal(greetingWord(new Date(2026, 11, 27, 8)), "Good morning");
  assert.equal(greetingWord(new Date(2026, 11, 27, 13)), "Good afternoon");
  assert.equal(greetingWord(new Date(2026, 11, 27, 21)), "Good evening");
  assert.deepEqual(DASH_SIGNALS.map((s) => s.key), ["heartRateBpm", "hrvRmssdMs", "respirationRateBpm", "skinTemperatureC", "edaMicrosiemens"]);
  for (const sig of DASH_SIGNALS) assert.ok(sig.metric && sig.unit && sig.label);
});

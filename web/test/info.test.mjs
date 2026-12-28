// The info panel (js/info.js). What is checked: each screen has its own honest text; every number comes from what the page
// loaded and says "Loading..." until it has; nothing is invented when nothing is stored; the scale words are the same as the
// ones next to the gauge; the limits are stated.
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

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

const { ABOUT, infoView, newestOverall, SCALE_TEXT } = await import("../js/info.js");
const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");

const textOf = (n) => (n instanceof FakeText ? n.text : (n.children || []).map(textOf).join(" "));
const all = (n, out = []) => {
  if (n instanceof FakeElement) { out.push(n); n.children.forEach((c) => all(c, out)); }
  return out;
};
/** the rows of "Your data right now" as { label: value } */
const rows = (v) => Object.fromEntries(all(v).filter((e) => (e.attrs.class || "") === "info-row").map((r) => [textOf(r.children[0]).trim(), textOf(r.children[1]).trim()]));
const loaded = {
  route: "home", consents: { storing: true, analysing: false, checkin: true }, checkinDays: 9, counts: { SIMULATED: 1065, MEASURED: 7, USER_ENTERED: 3 },
  newest: { SIMULATED: "2026-12-27T10:00:00Z", MEASURED: "2026-12-27T11:30:00Z", USER_ENTERED: null }, basis: "SIMULATED", history: { totalItems: 4 },
};

test("each of the five screens has its own text, an unknown one falls back to Home", () => {
  assert.deepEqual(Object.keys(ABOUT), ["home", "devices", "history", "checkin", "account"]);
  assert.equal(new Set(Object.values(ABOUT).map((a) => a.text)).size, 5);
  for (const route of Object.keys(ABOUT)) assert.match(textOf(infoView({ ...loaded, route })), new RegExp(ABOUT[route].title));
  assert.match(textOf(infoView({ ...loaded, route: "nope" })), /About Home/);
  assert.match(ABOUT.devices.text, /no watch is connected/, "same limits as the footer");
  assert.match(ABOUT.account.text, /security log/);
  for (const word of [/USER_ENTERED/, /Nothing measures them/, /not a diagnosis/, /stress analysis does not use them/, /own consent/, /replaces that day/, /delete any day/]) {
    assert.match(ABOUT.checkin.text, word, "the check-in text says " + word);
  }
});

test("nothing loaded yet: every number says Loading, none is guessed", () => {
  const r = rows(infoView({ route: "home", consents: null, counts: { SIMULATED: null, MEASURED: null, USER_ENTERED: null }, newest: {}, basis: "SIMULATED", history: null }));
  for (const label of ["Keep my summaries (consent)", "Analyse and keep result (consent)", "Sleep and mood notes (consent)", "Made-up summaries", "Real readings and typed values", "Newest stored summary", "Saved results", "Days with a sleep or mood note (last 28)"]) {
    assert.equal(r[label], "Loading...", label);
  }
  const bare = rows(infoView({ route: "home" })); // even with no data object at all
  assert.equal(bare["Made-up summaries"], "Loading...");
});

test("loaded: the numbers are the ones that were stored, real readings add MEASURED and typed values, the newest time is the latest of all kinds", () => {
  const r = rows(infoView(loaded));
  assert.equal(r["Keep my summaries (consent)"], "On");
  assert.equal(r["Analyse and keep result (consent)"], "Off");
  assert.equal(r["Sleep and mood notes (consent)"], "On");
  assert.equal(r["Days with a sleep or mood note (last 28)"], "9");
  assert.equal(r["Made-up summaries"], "1065");
  assert.equal(r["Real readings and typed values"], "10");
  assert.equal(r["Saved results"], "4");
  assert.notEqual(r["Newest stored summary"], "Loading...");
  assert.equal(newestOverall(loaded.newest), "2026-12-27T11:30:00Z");
  assert.equal(newestOverall({ A: null, B: "not a date" }), null);
  assert.equal(newestOverall(undefined), null);
});

test("an empty person: zero is shown as zero and the newest summary says None stored", () => {
  const r = rows(infoView({ ...loaded, counts: { SIMULATED: 0, MEASURED: 0, USER_ENTERED: 0 }, newest: { SIMULATED: null, MEASURED: null, USER_ENTERED: null }, history: { totalItems: 0 } }));
  assert.equal(r["Made-up summaries"], "0");
  assert.equal(r["Real readings and typed values"], "0");
  assert.equal(r["Newest stored summary"], "None stored");
  assert.equal(r["Saved results"], "0");
  assert.equal(rows(infoView({ ...loaded, checkinDays: 0, consents: { storing: true, analysing: true, checkin: false } }))["Days with a sleep or mood note (last 28)"], "0", "zero is shown as zero");
  assert.equal(rows(infoView({ ...loaded, consents: { storing: true, analysing: true, checkin: false } }))["Sleep and mood notes (consent)"], "Off");
});

test("the panel names the kind of data the analysis uses with the same badge as the rest of the page", () => {
  const v = infoView({ ...loaded, basis: "MEASURED" });
  const badge = all(v).find((e) => (e.attrs.class || "").startsWith("badge "));
  assert.ok(badge, "a basis badge");
  assert.match(textOf(badge), /MEASURED|REAL|Real/i);
});

test("the scale words are the same as the ones next to the gauge, and the limits are stated", () => {
  const views = fs.readFileSync(path.join(web, "js", "views.js"), "utf8");
  assert.ok(views.includes(SCALE_TEXT), "views.js shows the same scale words");
  const text = textOf(infoView(loaded));
  assert.match(text, /0 to 100/);
  assert.match(text, /not with other people/);
  assert.match(text, /Not a medical device/);
  assert.match(text, /fixed formula, not a trained model/);
  assert.match(text, /accuracy on people has not been measured/);
  assert.match(text, /work, pay or discipline/);
});

test("the panel makes no request and keeps nothing (it only draws what it is given)", () => {
  const src = fs.readFileSync(path.join(web, "js", "info.js"), "utf8").replace(/\/\/.*$/gm, "");
  assert.doesNotMatch(src, /fetch\(|Storage|api\./);
});

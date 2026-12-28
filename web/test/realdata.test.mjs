// "Real data only" (js/realdata.js and the places that use it). What is checked: only MEASURED and USER_ENTERED count as real;
// while made-up data is hidden nothing made up is counted, offered, drawn or analysed, and what is left out is said in words
// (never silently); the choice starts as "real data only", lives in memory only and comes back after a sign-out.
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
  constructor(tag) { super(); this.tag = tag; this.attrs = {}; this.children = []; this.listeners = {}; }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  addEventListener(type, fn) { this.listeners[type] = fn; }
  append(...nodes) { this.children.push(...nodes); }
}
globalThis.Node = FakeNode;
globalThis.document = {
  createElement: (tag) => new FakeElement(tag),
  createElementNS: (ns, tag) => new FakeElement(tag),
  createTextNode: (t) => new FakeText(t),
};

const R = await import("../js/realdata.js");
const { dashView } = await import("../js/dash.js");
const { infoView } = await import("../js/info.js");
const { reasonText } = await import("../js/messages.js");
const { analyseView, dataView, historyView, insufficientView } = await import("../js/views.js");
const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (f) => fs.readFileSync(path.join(web, f), "utf8");

const textOf = (n) => (n instanceof FakeText ? n.text : (n.children || []).map(textOf).join(""));
const all = (n, out = []) => {
  if (n instanceof FakeElement) { out.push(n); n.children.forEach((c) => all(c, out)); }
  return out;
};
const byId = (n, id) => all(n).find((e) => e.attrs.id === id);
const COUNTS = { SIMULATED: 1065, MEASURED: 7, USER_ENTERED: 3 };

test("only what a band measured and what a person typed in is real; made-up, mixed, gap and unknown are not", () => {
  assert.deepEqual([...R.REAL_BASES], ["MEASURED", "USER_ENTERED"]);
  for (const b of ["MEASURED", "USER_ENTERED"]) assert.equal(R.isRealBasis(b), true, b);
  for (const b of ["SIMULATED", "MIXED", "UNAVAILABLE", "", "measured", null, undefined, 7]) assert.equal(R.isRealBasis(b), false, String(b));
});

test("counting: made-up summaries are not counted while they are hidden, and missing numbers count as zero", () => {
  assert.equal(R.realCount(COUNTS), 10);
  assert.equal(R.totalShown(COUNTS, false), 10);
  assert.equal(R.totalShown(COUNTS, true), 1075);
  assert.equal(R.totalShown({ SIMULATED: 5, MEASURED: null, USER_ENTERED: null }, false), 0, "only made-up data is stored: nothing is shown");
  assert.equal(R.totalShown({ SIMULATED: null, MEASURED: null, USER_ENTERED: null }, true), 0);
  assert.equal(R.realCount(undefined), 0);
  assert.equal(R.realCount({ MEASURED: "7", USER_ENTERED: NaN }), 0, "only real numbers count");
});

test("the analysis and the charts can only use real data while made-up data is hidden, whatever was chosen before", () => {
  for (const b of ["SIMULATED", "MEASURED", "MIXED", undefined, "x"]) assert.equal(R.chosenBasis(b, false), "MEASURED", String(b));
  assert.equal(R.chosenBasis("SIMULATED", true), "SIMULATED");
  assert.equal(R.chosenBasis("MEASURED", true), "MEASURED");
});

test("saved results: made-up and mixed ones are left out, real ones keep their order, bad input gives an empty list", () => {
  const list = [{ dataBasis: "SIMULATED", id: 1 }, { dataBasis: "MEASURED", id: 2 }, { dataBasis: "MIXED", id: 3 }, { dataBasis: "USER_ENTERED", id: 4 }, null, { id: 6 }];
  assert.deepEqual(R.keepShown(list, false).map((r) => r.id), [2, 4]);
  assert.equal(R.keepShown(list, true).length, 6, "with made-up data on screen nothing is left out");
  for (const bad of [null, undefined, "x", 5, {}]) assert.deepEqual(R.keepShown(bad, false), []);
});

test("paging a list that was loaded whole: the page number stays inside the list and the totals are exact", () => {
  const items = Array.from({ length: 12 }, (_, i) => i);
  assert.deepEqual(R.pageOf(items, 0, 5), { items: [0, 1, 2, 3, 4], page: 0, size: 5, totalItems: 12, totalPages: 3 });
  assert.deepEqual(R.pageOf(items, 2, 5).items, [10, 11]);
  assert.equal(R.pageOf(items, 9, 5).page, 2, "too far: the last page");
  assert.equal(R.pageOf(items, -3, 5).page, 0);
  assert.equal(R.pageOf(items, 1.5, 5).page, 0, "not a whole number: the first page");
  assert.deepEqual(R.pageOf([], 0, 5), { items: [], page: 0, size: 5, totalItems: 0, totalPages: 0 });
  assert.deepEqual(R.pageOf(null, 3, 5).items, []);
});

test("the note about what is left out: silent when nothing is, exact numbers and words when something is, and never says anything was deleted", () => {
  assert.equal(R.hiddenNote({}), null);
  assert.equal(R.hiddenNote({ summaries: 0, results: 0, unchecked: 0 }), null);
  const one = textOf(R.hiddenNote({ summaries: 1, results: 1 }));
  assert.match(one, /Real data only/);
  assert.match(one, /1 made-up summary and 1 saved result made from demo data/);
  assert.match(one, /It is not deleted/);
  const many = textOf(R.hiddenNote({ summaries: 1065, results: 3 }));
  assert.match(many, /1065 made-up summaries and 3 saved results made from demo data/);
  const older = textOf(R.hiddenNote({ unchecked: 12 }));
  assert.match(older, /newest 100 saved results were looked at; 12 older ones were not checked/);
  assert.doesNotMatch(older, /Made-up demo data is hidden/, "nothing made up was found, so it does not claim to hide any");
  assert.match(textOf(R.hiddenNote({ unchecked: 1 })), /1 older one was not checked/);
  const withLink = all(R.hiddenNote({ summaries: 2 })).find((e) => e.tag === "a");
  assert.equal(withLink.attrs.href, "#/devices");
  assert.equal(all(R.hiddenNote({ summaries: 2, linkToDevices: false })).some((e) => e.tag === "a"), false);
  assert.equal(R.hiddenNote({ summaries: 2 }).attrs["data-real-note"], "true");
  assert.equal(R.hiddenNote({ summaries: 2 }).attrs.id, undefined, "the note is drawn on two screens, so it has no id");
});

test("the Devices box in real-data mode lists only real kinds, says how many made-up ones are hidden, and its button asks for them", () => {
  let asked = 0;
  const v = R.realDataView({ counts: COUNTS, newest: { SIMULATED: "2026-12-27T10:00:00Z", MEASURED: "2026-12-27T11:30:00Z", USER_ENTERED: null }, onShowDemo: () => { asked += 1; } });
  const text = textOf(v);
  assert.match(text, /Real data only/);
  assert.match(text, /MEASURED/);
  assert.match(text, /USER_ENTERED/);
  assert.match(text, /7 summaries, newest/);
  assert.match(text, /3 summaries/);
  assert.match(text, /1065 made-up demo summaries are stored in your account but hidden/);
  assert.doesNotMatch(text, /Create demo data|SIMULATED \(|Demo data \(SIMULATED\)/, "no way to make demo data, and no made-up row, while it is hidden");
  const btn = byId(v, "show-demo");
  assert.equal(btn.tag, "button");
  assert.equal(btn.attrs.type, "button");
  btn.listeners.click();
  assert.equal(asked, 1);
  const none = textOf(R.realDataView({ counts: { SIMULATED: 0, MEASURED: 0, USER_ENTERED: 0 }, newest: {}, onShowDemo() {} }));
  assert.doesNotMatch(none, /hidden/, "nothing is hidden, so nothing is said about hidden data");
  assert.match(textOf(R.realDataView({ counts: { SIMULATED: null, MEASURED: null, USER_ENTERED: null }, newest: null, onShowDemo() {} })), /\.\.\./, "not loaded yet: dots, no guessed number");
  assert.match(textOf(R.realDataView({ counts: { SIMULATED: 1 }, newest: {}, onShowDemo() {} })), /1 made-up demo summary is stored/);
});

test("the way back: one button that takes made-up data off the screen again", () => {
  let hidden = 0;
  const v = R.backToRealView({ onHide: () => { hidden += 1; } });
  const btn = byId(v, "hide-demo");
  assert.match(textOf(btn), /Back to real data only/);
  btn.listeners.click();
  assert.equal(hidden, 1);
});

test("Analyse offers made-up data only while it is shown, and says only real data is used otherwise", () => {
  const radios = (v) => all(v).filter((e) => e.tag === "input" && e.attrs.name === "basis").map((e) => e.attrs.value);
  const args = { counts: COUNTS, canRun: true, basis: "MEASURED", busy: false, onBasis() {}, onRun() {} };
  assert.deepEqual(radios(analyseView({ ...args, showDemo: false })), ["MEASURED"]);
  assert.deepEqual(radios(analyseView({ ...args, showDemo: true })), ["SIMULATED", "MEASURED"]);
  assert.deepEqual(radios(analyseView(args)), ["SIMULATED", "MEASURED"], "the old call keeps its old behaviour");
  assert.match(textOf(analyseView({ ...args, showDemo: false })), /Only real data is used/);
  assert.doesNotMatch(textOf(analyseView({ ...args, showDemo: false })), /Demo data|SIMULATED|never mixed/);
});

test("the Devices data box can carry the way back at its top, and shows nothing extra without it", () => {
  const args = { counts: COUNTS, newest: {}, canCreate: true, scenario: "above", busy: false, progress: null, message: null, onScenario() {}, onCreate() {} };
  const withBack = dataView({ ...args, backNode: R.backToRealView({ onHide() {} }) });
  assert.ok(byId(withBack, "hide-demo"));
  assert.equal(withBack.children[0].attrs.class, "row-actions", "the way back is the first thing in the box");
  assert.equal(byId(dataView(args), "hide-demo"), undefined);
});

test("History: the note about what is left out shows above the list and also when the list is empty", () => {
  const note = R.hiddenNote({ summaries: 3, results: 2 });
  const page = { items: [{ createdAt: "2026-12-27T10:00:00Z", stressIndex: 40, level: "MODERATE", dataBasis: "MEASURED", inputRecordCount: 9 }], page: 0, size: 5, totalItems: 1, totalPages: 1 };
  const withList = historyView({ page, onOpen() {}, onDelete() {}, onPage() {}, deleting: false, note });
  assert.match(textOf(withList), /2 saved results made from demo data/);
  const empty = historyView({ page: R.pageOf([], 0, 5), onOpen() {}, onDelete() {}, onPage() {}, deleting: false, note });
  assert.match(textOf(empty), /Nothing saved yet/);
  assert.match(textOf(empty), /2 saved results made from demo data/);
  assert.doesNotMatch(textOf(historyView({ page: null, onOpen() {}, onDelete() {}, onPage() {}, deleting: false })), /hidden/);
});

test("Home overview: without the choice the texts do not point at a choice that is not there, and the note comes last", () => {
  const empty = textOf(dashView({ results: [], items: [], basis: "MEASURED", total: 0, choice: false, note: R.hiddenNote({ summaries: 4 }) }));
  assert.match(empty, /Nothing to show yet/);
  assert.match(empty, /Connect your band/);
  assert.match(empty, /4 made-up summaries/);
  assert.doesNotMatch(empty, /Choose another kind/);
  const typedOnly = textOf(dashView({ results: [], items: [], basis: "MEASURED", total: 3, choice: false }));
  assert.match(typedOnly, /none labelled MEASURED/);
  assert.doesNotMatch(typedOnly, /Choose another kind/);
  const items = [{ recordedAt: "2026-12-27T10:00:00Z", heartRateBpm: 70, hrvRmssdMs: null, respirationRateBpm: null, skinTemperatureC: null, edaMicrosiemens: null }];
  const drawn = dashView({ results: [], items, basis: "MEASURED", total: 1, choice: false, note: R.hiddenNote({ summaries: 4 }) });
  const text = textOf(drawn);
  assert.match(text, /real summaries only/);
  assert.doesNotMatch(text, /\(the choice in Analyse\)/);
  assert.match(textOf(drawn.children[drawn.children.length - 1]), /4 made-up summaries/);
  assert.match(textOf(dashView({ results: [], items, basis: "MEASURED", total: 1 })), /the choice in Analyse/, "the old call keeps its old text");
});

test("info panel: the made-up count is shown as hidden while it is hidden, and the old numbers stay when it is shown", () => {
  const rows = (v) => Object.fromEntries(all(v).filter((e) => (e.attrs.class || "") === "info-row").map((r) => [textOf(r.children[0]).trim(), textOf(r.children[1]).trim()]));
  const base = { route: "home", consents: { storing: true, analysing: true, checkin: false }, counts: COUNTS, newest: {}, basis: "MEASURED", history: { totalItems: 2 }, checkinDays: 0 };
  assert.equal(rows(infoView({ ...base, showDemo: false }))["Made-up summaries"], "1065 (hidden)");
  assert.equal(rows(infoView({ ...base, showDemo: true }))["Made-up summaries"], "1065");
  assert.equal(rows(infoView(base))["Made-up summaries"], "1065", "the old call keeps its old behaviour");
  assert.equal(rows(infoView({ ...base, showDemo: false, newest: {} }))["Newest stored summary"], "No real summary stored");
  assert.equal(rows(infoView({ ...base, showDemo: true, newest: {} }))["Newest stored summary"], "None stored");
  assert.equal(rows(infoView({ ...base, showDemo: false, counts: { SIMULATED: null, MEASURED: null, USER_ENTERED: null } }))["Made-up summaries"], "Loading...");
});

test("the 'not enough data' text points at demo data only while demo data is on", () => {
  assert.match(reasonText("NO_CURRENT_DATA"), /demo data/);
  assert.match(reasonText("NO_CURRENT_DATA", true), /demo data/);
  assert.doesNotMatch(reasonText("NO_CURRENT_DATA", false), /demo/i);
  assert.match(reasonText("NO_CURRENT_DATA", false), /band/);
  assert.equal(reasonText("NO_RECORDS", false), reasonText("NO_RECORDS", true), "other reasons do not change");
  const resp = { reasons: [{ code: "NO_CURRENT_DATA" }] };
  assert.doesNotMatch(textOf(insufficientView(resp, false)), /demo/i);
  assert.match(textOf(insufficientView(resp)), /demo data/);
});

test("the page starts with made-up data hidden, hides it again for the next person, and keeps the choice in memory only", () => {
  const app = read("js/app.js");
  assert.match(app, /showDemo: false, \/\/ made-up demo data is hidden until the person switches it on/, "the first state");
  assert.equal((app.match(/showDemo: false, basis: "MEASURED"/g) || []).length, 2, "after sign-out and when the app is entered, the next person starts with real data only");
  assert.doesNotMatch(app, /(?:local|session)Storage\.\w+\([^)]*[dD]emo/, "the choice is never written to storage");
  assert.match(app, /if \(!state\.showDemo \|\| state\.busy\.data\) return;/, "a forced click on a button that is not there makes nothing");
  assert.match(app, /api\.analyse\(chosenBasis\(state\.basis, state\.showDemo\)\)/, "the analysis can only ask for real data while made-up data is hidden");
  const rd = read("js/realdata.js");
  assert.doesNotMatch(rd, /fetch\(|XMLHttpRequest|localStorage|sessionStorage|innerHTML|console\./, "pure: no request, no storage");
  const idx = read("index.html");
  assert.match(idx, /real data only/i, "the start page says that real data is what is shown");
  assert.doesNotMatch(idx, /You can try the whole path with <strong>made-up demo data/, "the start page no longer offers demo data as the first thing");
});

test("while made-up data is hidden, the page never fetches made-up summaries for its charts", () => {
  const app = read("js/app.js");
  // loadSeries asks for the chosen basis, and the chosen basis is MEASURED unless made-up data is on
  assert.match(app, /const basis = chosenBasis\(state\.basis, state\.showDemo\);\s*try \{\s*const page = await api\.summaries\(\{ source: basis, size: 100 \}\)/);
  // the made-up count and newest time are still read (size 1): they only feed the words "n hidden"
  assert.match(app, /api\.summaries\(\{ source, size: 1 \}\)/);
});

test("signing out empties every box that held the last person's data, so nothing of it stays in the page (hidden or not)", () => {
  const app = read("js/app.js");
  const fn = app.slice(app.indexOf("function showSignedOut"), app.indexOf("function showSignedIn") > 0 ? app.indexOf("function showSignedIn") : app.indexOf("async function enterApp"));
  for (const id of ["path-body", "band-body", "data-body", "analyse-body", "history-body", "result-body", "consent-body", "dash-body", "info-body", "bell-body"]) {
    assert.ok(fn.includes(`"${id}"`), id + " is emptied at sign-out");
  }
});

test("a late answer after sign-out cannot draw the last person's data into the page again", () => {
  const app = read("js/app.js");
  for (const name of ["renderDash()", "renderSteps()", "renderHistory()", "renderInfo(route)", "renderCheckin()"]) {
    const at = app.indexOf(`function ${name} {`);
    assert.ok(at > 0, name + " exists");
    assert.match(app.slice(at, at + 200), /if \(!state\.user\) return;/, name + " stops when nobody is signed in");
  }
});

test("switching made-up data off while an analysis or the making of demo data is running does not bring made-up data back onto the screen", () => {
  const app = read("js/app.js");
  const run = app.slice(app.indexOf("async function runAnalysis"), app.indexOf("function openStored"));
  assert.match(run, /!state\.showDemo && !isRealBasis\(resp\.prediction\.dataBasis\)/, "a made-up result is not drawn while made-up data is hidden");
  assert.match(run, /showResult\(emptyResult\(\)\)/);
  assert.match(app, /if \(state\.showDemo\) state\.basis = "SIMULATED";/, "making demo data only picks the made-up kind while made-up data is shown");
});

// The sleep and mood check-in (js/checkin.js and the three calls in js/api.js). What is checked: the form is read without any
// guessing (an empty answer is left out, a wrong one is an error, nothing is rounded or filled in); the days and the grid are
// right at month ends and in leap years; the average is plain arithmetic that says how many days it covers; every cell of the
// grid has a name in words, so colour is never the only carrier; with the consent off nothing can be saved but a saved day can
// still be looked at and deleted; the texts say that the notes are typed in and are not measurements; the class names belong
// to this screen only and each has a style rule.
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
  addEventListener(type, fn) { (this.listeners[type] ||= []).push(fn); }
  append(...nodes) { this.children.push(...nodes); }
}
globalThis.Node = FakeNode;
globalThis.document = {
  createElement: (tag) => new FakeElement(tag),
  createElementNS: (ns, tag) => new FakeElement(tag),
  createTextNode: (t) => new FakeText(t),
};

const C = await import("../js/checkin.js");
const { ApiError, createApi, memoryStorage } = await import("../js/api.js");
const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (...p) => fs.readFileSync(path.join(web, ...p), "utf8");

const textOf = (n) => (n instanceof FakeText ? n.text : (n.children || []).map(textOf).join(" ")).replace(/\s+/g, " ").trim();
const all = (n, out = []) => {
  if (n instanceof FakeElement) { out.push(n); n.children.forEach((c) => all(c, out)); }
  return out;
};
const byId = (v, id) => all(v).find((e) => e.attrs.id === id);
const byClass = (v, cls) => all(v).filter((e) => (e.attrs.class || "").split(/\s+/).includes(cls));

// ------------------------------------------------------------------------------------------------ days

test("a day is a real calendar date written as YYYY-MM-DD, and nothing else", () => {
  for (const ok of ["2026-12-27", "2024-02-29", "2026-01-01", "2026-12-31"]) assert.equal(C.isDay(ok), true, ok);
  for (const bad of ["2026-02-30", "2025-02-29", "2026-13-01", "2026-00-10", "2026-1-5", "27-12-2026", "2026-12-27T10:00", "", "today", null, undefined, 20261227, "2026-12-27 "]) {
    assert.equal(C.isDay(bad), false, String(bad));
  }
});

test("adding days is right across month ends, year ends and a leap day", () => {
  assert.equal(C.addDays("2026-12-31", 1), "2027-01-01");
  assert.equal(C.addDays("2027-01-01", -1), "2026-12-31");
  assert.equal(C.addDays("2024-02-28", 1), "2024-02-29");
  assert.equal(C.addDays("2024-02-29", 1), "2024-03-01");
  assert.equal(C.addDays("2025-02-28", 1), "2025-03-01");
  assert.equal(C.addDays("2026-03-01", -1), "2026-02-28");
  assert.equal(C.addDays("2026-12-27", 0), "2026-12-27");
});

test("the person's own day is taken from the clock of the device, not from UTC", () => {
  assert.equal(C.localDay(new Date(2026, 11, 27, 0, 5)), "2026-12-27");
  assert.equal(C.localDay(new Date(2026, 11, 27, 23, 55)), "2026-12-27");
  assert.equal(C.localDay(new Date(2026, 0, 1, 12)), "2026-01-01");
});

test("the grid shows exactly 28 days, oldest first, ending today", () => {
  const days = C.gridDays("2026-12-27");
  assert.equal(days.length, 28);
  assert.equal(days[27], "2026-12-27");
  assert.equal(days[0], "2026-11-30");
  assert.equal(new Set(days).size, 28);
  for (let i = 1; i < days.length; i++) assert.equal(days[i], C.addDays(days[i - 1], 1));
  assert.equal(C.gridDays("2024-03-10", 7)[0], "2024-03-04");
});

test("a day may be chosen from the last 366 days up to today, nothing else", () => {
  const today = "2026-12-27";
  assert.equal(C.dayAllowed(today, today), true);
  assert.equal(C.dayAllowed(C.addDays(today, -366), today), true);
  assert.equal(C.dayAllowed(C.addDays(today, -367), today), false);
  assert.equal(C.dayAllowed(C.addDays(today, 1), today), false, "the future is not noted");
  assert.equal(C.dayAllowed("", today), false);
  assert.equal(C.dayAllowed("2026-02-30", today), false);
  assert.equal(C.dayAllowed(today, "not a day"), false);
});

// ------------------------------------------------------------------------------------------------ reading the form

test("the form is read as typed: an empty answer is left out and nothing is filled in", () => {
  assert.deepEqual(C.readCheckin({ hours: "7.5", quality: "4", mood: "3" }), { ok: true, request: { sleepHours: 7.5, sleepQuality: 4, mood: 3 } });
  assert.deepEqual(C.readCheckin({ hours: "", quality: "", mood: "5" }), { ok: true, request: { mood: 5 } });
  assert.deepEqual(C.readCheckin({ hours: " 8 ", quality: "", mood: "" }), { ok: true, request: { sleepHours: 8 } });
  assert.deepEqual(C.readCheckin({ hours: "7,25", quality: "", mood: "" }), { ok: true, request: { sleepHours: 7.25 } }, "a decimal comma is read as a point");
  assert.deepEqual(C.readCheckin({ hours: "0", quality: "1", mood: "" }), { ok: true, request: { sleepHours: 0, sleepQuality: 1 } }, "zero hours is a real answer");
  assert.deepEqual(C.readCheckin({ hours: "24", quality: "", mood: "" }), { ok: true, request: { sleepHours: 24 } });
  assert.deepEqual(C.readCheckin({ hours: undefined, quality: null, mood: 2 }), { ok: true, request: { mood: 2 } });
});

test("hours that are not a number from 0 to 24 with at most two decimals are refused, and the field is named", () => {
  for (const bad of ["abc", "7.123", "24.01", "25", "-1", ".5", "7.", "1e1", "7 5", "0x10", "7.5h", "100", "NaN", "Infinity"]) {
    const r = C.readCheckin({ hours: bad, quality: "3", mood: "3" });
    assert.equal(r.ok, false, bad);
    assert.equal(r.field, "hours", bad);
    assert.match(r.message, /0 to 24/, bad);
  }
});

test("the two answers must be one of 1 to 5, and a half is not an answer", () => {
  for (const bad of ["0", "6", "2.5", "-1", "a", "10", "1 ", "٣"]) {
    if (bad === "1 ") continue; // trailing space is trimmed away: it is a 1
    const q = C.readCheckin({ hours: "", quality: bad, mood: "" });
    assert.equal(q.ok, false, "quality " + bad);
    assert.equal(q.field, "quality");
    const m = C.readCheckin({ hours: "", quality: "", mood: bad });
    assert.equal(m.ok, false, "mood " + bad);
    assert.equal(m.field, "mood");
  }
  assert.equal(C.readCheckin({ hours: "", quality: "1 ", mood: "" }).ok, true);
});

test("an empty form is refused with a sentence that says what to do", () => {
  const r = C.readCheckin({ hours: "", quality: "", mood: "" });
  assert.equal(r.ok, false);
  assert.match(r.message, /at least one of the three/);
  assert.equal(C.readCheckin({ hours: "  ", quality: " ", mood: " " }).ok, false);
});

// ------------------------------------------------------------------------------------------------ words

test("the scales have five words each and nothing is made up for a missing answer", () => {
  assert.deepEqual([...C.MOOD_WORDS], ["Very low", "Low", "Okay", "Good", "Very good"]);
  assert.deepEqual([...C.SLEEP_WORDS], ["Very poor", "Poor", "Fair", "Good", "Very good"]);
  assert.equal(C.moodWord(1), "Very low");
  assert.equal(C.moodWord(5), "Very good");
  assert.equal(C.sleepWord(3), "Fair");
  for (const bad of [0, 6, 2.5, null, undefined, "3", NaN]) {
    assert.equal(C.moodWord(bad), null, String(bad));
    assert.equal(C.sleepWord(bad), null, String(bad));
  }
});

test("hours are written as a person would say them", () => {
  assert.equal(C.hoursText(7.5), "7.5 hours");
  assert.equal(C.hoursText(1), "1 hour");
  assert.equal(C.hoursText(0), "0 hours");
  assert.equal(C.hoursText("8.00"), "8 hours");
  assert.equal(C.hoursText(6.25), "6.25 hours");
  assert.equal(C.hoursText("x"), "");
});

test("a day is described in words, only with what was typed", () => {
  assert.equal(C.entryWords(null), "Nothing noted.");
  assert.equal(C.entryWords({}), "Nothing noted.");
  assert.equal(C.entryWords({ sleepHours: 7.5, sleepQuality: 4, mood: 2 }), "slept 7.5 hours, sleep good, mood low.");
  assert.equal(C.entryWords({ mood: 5 }), "mood very good.");
  assert.equal(C.entryWords({ sleepHours: 0 }), "slept 0 hours.", "zero is not 'nothing'");
  assert.equal(C.entryWords({ sleepQuality: 1, mood: null }), "sleep very poor.");
});

// ------------------------------------------------------------------------------------------------ the summary

const entry = (day, o = {}) => [day, { day, source: "USER_ENTERED", ...o }];

test("the weekly summary is plain arithmetic over the typed values and says how many days it covers", () => {
  const today = "2026-12-27";
  const byDay = new Map([
    entry("2026-12-27", { sleepHours: 8, mood: 4 }),
    entry("2026-12-26", { sleepHours: 6, mood: 2 }),
    entry("2026-12-25", { mood: 3 }),
    entry("2026-12-24", { sleepHours: 7.5 }),
    entry("2026-12-10", { sleepHours: 3, mood: 1 }), // outside the last 7 days: not counted
  ]);
  const s = C.weekSummary(byDay, today);
  assert.deepEqual(s, { days: 7, noted: 4, nights: 3, avgHours: 7.2, moodDays: 3, avgMood: 3 });
  assert.equal(C.summaryText(s), "You noted 4 of the last 7 days. Average sleep: 7.2 hours (over 3 nights). Average mood: 3 out of 5 (over 3 days).");
});

test("with nothing noted there is no average and no invented zero", () => {
  const s = C.weekSummary(new Map(), "2026-12-27");
  assert.deepEqual(s, { days: 7, noted: 0, nights: 0, avgHours: null, moodDays: 0, avgMood: null });
  assert.equal(C.summaryText(s), "Nothing noted in the last 7 days.");
  const one = C.weekSummary(new Map([entry("2026-12-27", { mood: 5 })]), "2026-12-27");
  assert.equal(one.avgHours, null, "no hours were typed: no average of hours");
  assert.equal(C.summaryText(one), "You noted 1 of the last 7 days. Average mood: 5 out of 5 (over 1 day).");
  const zero = C.weekSummary(new Map([entry("2026-12-27", { sleepHours: 0 })]), "2026-12-27");
  assert.equal(zero.avgHours, 0, "0 hours typed in is a real value");
  assert.equal(zero.nights, 1);
});

// ------------------------------------------------------------------------------------------------ the views

test("the intro says what these notes are and are not", () => {
  const t = textOf(C.checkinIntroView());
  for (const need of [/You type these in/, /Nothing measures them/, /not used in the stress calculation/, /not a diagnosis/, /Only you can see them/, /until you delete a day or erase your account/]) assert.match(t, need);
});

test("with the consent off the form cannot be saved, but the saved day can still be deleted", () => {
  const today = "2026-12-27";
  const saved = { day: today, sleepHours: 7, sleepQuality: 3, mood: 3, source: "USER_ENTERED" };
  const off = C.checkinFormView({ day: today, today, entry: saved, canSave: false, busy: false, message: null, onDayChange() {}, onSave() {}, onDelete() {} });
  assert.equal(byId(off, "checkin-save"), undefined, "no save button");
  assert.ok(byId(off, "checkin-delete"), "a saved day can be deleted without the consent");
  for (const id of ["checkin-hours", "checkin-quality", "checkin-mood"]) assert.equal(byId(off, id).attrs.disabled, "", id + " is greyed out");
  assert.equal(byId(off, "checkin-day").attrs.disabled, undefined, "the day can still be chosen");
  const on = C.checkinFormView({ day: today, today, entry: saved, canSave: true, busy: false, message: null, onDayChange() {}, onSave() {}, onDelete() {} });
  assert.ok(byId(on, "checkin-save"));
  for (const id of ["checkin-hours", "checkin-quality", "checkin-mood"]) assert.equal(byId(on, id).attrs.disabled, undefined, id);
});

test("the form shows exactly what is stored for the day, and says that saving replaces the day", () => {
  const today = "2026-12-27";
  const saved = { day: today, sleepHours: 7.5, sleepQuality: 4, mood: null, source: "USER_ENTERED" };
  const v = C.checkinFormView({ day: today, today, entry: saved, canSave: true, busy: false, message: null, onDayChange() {}, onSave() {}, onDelete() {} });
  assert.equal(byId(v, "checkin-hours").attrs.value, "7.5");
  const selected = (id) => all(byId(v, id)).filter((e) => e.tag === "option" && e.attrs.selected === "").map((e) => e.attrs.value);
  assert.deepEqual(selected("checkin-quality"), ["4"]);
  assert.deepEqual(selected("checkin-mood"), [""], "an answer that was not given stays on 'Not noted'");
  assert.match(textOf(v), /Saving again replaces the whole day/);
  assert.match(textOf(v), /USER_ENTERED|typed in/i);
  assert.equal(textOf(byId(v, "checkin-save")), "Replace this day");
  const fresh = C.checkinFormView({ day: today, today, entry: null, canSave: true, busy: false, message: null, onDayChange() {}, onSave() {}, onDelete() {} });
  assert.equal(textOf(byId(fresh, "checkin-save")), "Save this day");
  assert.equal(byId(fresh, "checkin-delete"), undefined, "nothing to delete on an empty day");
  assert.equal(byId(fresh, "checkin-hours").attrs.value, "", "no pre-filled number");
  assert.doesNotMatch(textOf(fresh), /Saving again replaces/);
});

test("the date field cannot go past today or further back than the server allows, and is handed to the page when it changes", () => {
  const today = "2026-12-27";
  const seen = [];
  const v = C.checkinFormView({ day: "2026-12-20", today, entry: null, canSave: true, busy: false, message: null, onDayChange: (d) => seen.push(d), onSave() {}, onDelete() {} });
  const field = byId(v, "checkin-day");
  assert.equal(field.attrs.type, "date");
  assert.equal(field.attrs.max, today);
  assert.equal(field.attrs.min, C.addDays(today, -366));
  assert.equal(field.attrs.value, "2026-12-20");
  field.listeners.change[0]({ target: { value: "2026-12-19" } });
  assert.deepEqual(seen, ["2026-12-19"]);
});

test("the form hands the page the submit and the delete press", () => {
  const today = "2026-12-27";
  let saved = 0, deleted = 0;
  const v = C.checkinFormView({ day: today, today, entry: { day: today, mood: 3 }, canSave: true, busy: false, message: null, onDayChange() {}, onSave: () => { saved++; }, onDelete: () => { deleted++; } });
  byId(v, "checkin-form").listeners.submit[0]({});
  byId(v, "checkin-delete").listeners.click[0]({});
  assert.deepEqual([saved, deleted], [1, 1]);
  assert.equal(byId(v, "checkin-form").attrs.novalidate, "", "the page checks the answers itself and says what is wrong in words");
  const busy = C.checkinFormView({ day: today, today, entry: { day: today, mood: 3 }, canSave: true, busy: true, message: null, onDayChange() {}, onSave() {}, onDelete() {} });
  assert.equal(byId(busy, "checkin-save").attrs.disabled, "");
  assert.equal(byId(busy, "checkin-delete").attrs.disabled, "");
  assert.equal(textOf(byId(busy, "checkin-save")), "Saving...");
});

test("the locked view says that saving is off, why, and how to turn it on", () => {
  let pressed = 0;
  const v = C.checkinLockedView({ busy: false, message: null, onTurnOn: () => { pressed++; } });
  assert.match(textOf(v), /Saving is switched off/);
  assert.match(textOf(v), /own consent/);
  assert.match(textOf(v), /You can still look at and delete saved days/);
  byId(v, "checkin-consent-on").listeners.click[0]({});
  assert.equal(pressed, 1);
  assert.equal(byId(C.checkinLockedView({ busy: true, onTurnOn() {} }), "checkin-consent-on").attrs.disabled, "");
});

test("the grid has the 28 days in weekday columns, and every cell has a full name in words", () => {
  const today = "2026-12-27"; // a Sunday
  const byDay = new Map([
    entry("2026-12-27", { sleepHours: 8, sleepQuality: 5, mood: 4 }),
    entry("2026-12-20", { mood: 2 }),
    entry("2026-12-13", { sleepHours: 6.5 }),
  ]);
  const picked = [];
  const v = C.checkinGridView({ today, byDay, selected: "2026-12-20", onPick: (d) => picked.push(d) });
  const cells = byClass(v, "ci-cell");
  assert.equal(cells.length, 28);
  assert.equal(byClass(v, "ci-wd").length, 7);
  assert.deepEqual(byClass(v, "ci-wd").map(textOf), ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]);
  assert.equal(C.weekdayIndex("2026-12-27"), 6, "Sunday is the last column");
  assert.equal(C.weekdayIndex("2026-12-21"), 0, "Monday is the first");
  assert.equal(byClass(v, "ci-pad").length, C.weekdayIndex("2026-11-30"), "empty places so that each column is one weekday (30 Nov 2026 is a Monday: none)");
  assert.equal(byClass(C.checkinGridView({ today: "2026-12-30", byDay: new Map(), selected: null, onPick() {} }), "ci-pad").length, C.weekdayIndex("2026-12-03"));
  // names
  const name = (day) => textOf(cells.find((c) => c.attrs["data-day"] === day).children.find((k) => (k.attrs.class || "") === "visually-hidden"));
  assert.match(name("2026-12-27"), /slept 8 hours, sleep very good, mood good\./);
  assert.match(name("2026-12-20"), /mood low\./);
  assert.match(name("2026-12-13"), /slept 6\.5 hours\./);
  assert.match(name("2026-12-26"), /nothing noted\./);
  for (const c of cells) assert.match(name(c.attrs["data-day"]), /\d/, "every cell is named with its date");
  // what is drawn
  const mood = (day) => textOf(byClass(cells.find((c) => c.attrs["data-day"] === day), "ci-mood")[0]);
  assert.equal(mood("2026-12-27"), "4");
  assert.equal(mood("2026-12-13"), "·", "a note without a mood is a dot");
  assert.equal(mood("2026-12-26"), "-", "no note is a dash");
  const bar = (day) => byClass(cells.find((c) => c.attrs["data-day"] === day), "ci-bar")[0].attrs.class;
  assert.equal(bar("2026-12-27"), "ci-bar lvl-4");
  assert.equal(bar("2026-12-20"), "ci-bar lvl-2");
  assert.equal(bar("2026-12-26"), "ci-bar", "no bar length without a mood");
  // state
  assert.equal(cells.find((c) => c.attrs["data-day"] === "2026-12-20").attrs["aria-pressed"], "true");
  assert.equal(cells.filter((c) => c.attrs["aria-pressed"] === "true").length, 1);
  assert.equal(cells.filter((c) => c.attrs["aria-current"] === "date").length, 1);
  assert.equal(cells.find((c) => c.attrs["aria-current"] === "date").attrs["data-day"], today);
  cells[3].listeners.click[0]({});
  assert.deepEqual(picked, [cells[3].attrs["data-day"]]);
  // honesty
  const t = textOf(v);
  assert.match(t, /not measurements/);
  assert.match(t, /not a score/);
  assert.match(t, /You noted 1 of the last 7 days/, "the summary covers the last 7 days only; the other two notes are older");
  assert.match(t, /a dash means nothing was noted/i);
});

test("the grid draws nothing for days without a note: no zero, no average of nothing", () => {
  const v = C.checkinGridView({ today: "2026-12-27", byDay: new Map(), selected: null, onPick() {} });
  assert.match(textOf(v), /Nothing noted in the last 7 days\./);
  assert.equal(byClass(v, "has-note").length, 0);
  assert.equal(byClass(v, "ci-mood").filter((m) => textOf(m) !== "-").length, 0);
  assert.doesNotMatch(textOf(v), /Average/);
});

// ------------------------------------------------------------------------------------------------ the three calls

const json = (status, body) => new Response(body === undefined ? null : JSON.stringify(body), { status, headers: body === undefined ? {} : { "Content-Type": "application/json" } });
function makeApi(routes) {
  const calls = [];
  const storage = memoryStorage();
  storage.setItem("stressguard.session", JSON.stringify({ accessToken: "a", refreshToken: "r" }));
  const api = createApi({
    apiBase: "https://api.example.test/api/v1", healthUrl: "https://api.example.test/h", storage,
    fetchImpl: async (url, init) => {
      const u = new URL(url);
      calls.push({ key: `${init.method} ${u.pathname}`, search: u.search, body: init.body ? JSON.parse(init.body) : undefined, auth: init.headers.Authorization });
      const r = routes[`${init.method} ${u.pathname}`];
      if (!r) throw new Error("unexpected call " + init.method + " " + u.pathname);
      return r;
    },
  });
  return { api, calls };
}

test("saving a day sends only what was typed, says whether the day was new, and puts nothing about the person in the address or body", async () => {
  const day = "2026-12-27";
  const created = makeApi({ [`PUT /api/v1/checkins/${day}`]: json(201, { day, sleepHours: 7.5, mood: 3, source: "USER_ENTERED" }) });
  const r1 = await created.api.saveCheckin(day, { sleepHours: 7.5, mood: 3 });
  assert.equal(r1.created, true);
  assert.equal(r1.checkin.sleepHours, 7.5);
  assert.deepEqual(created.calls[0].body, { sleepHours: 7.5, mood: 3 });
  assert.equal(created.calls[0].auth, "Bearer a");
  assert.equal(created.calls[0].search, "");
  const replaced = makeApi({ [`PUT /api/v1/checkins/${day}`]: json(200, { day, mood: 5, source: "USER_ENTERED" }) });
  assert.equal((await replaced.api.saveCheckin(day, { mood: 5 })).created, false, "200 means an earlier note was replaced");
});

test("the day in the address is encoded, so a strange value cannot change the path", async () => {
  const { api, calls } = makeApi({ "PUT /api/v1/checkins/..%2F..%2Fme%2Fexport": json(400, { status: 400, code: "VALIDATION_FAILED" }) });
  await assert.rejects(api.saveCheckin("../../me/export", { mood: 3 }), (e) => e instanceof ApiError && e.status === 400);
  assert.equal(calls[0].key, "PUT /api/v1/checkins/..%2F..%2Fme%2Fexport");
});

test("listing sends the range as query values and returns the page as the server made it", async () => {
  const page = { items: [{ day: "2026-12-27", mood: 4 }], page: 0, size: 100, totalItems: 1, totalPages: 1 };
  const { api, calls } = makeApi({ "GET /api/v1/checkins": json(200, page) });
  assert.deepEqual(await api.checkins({ from: "2026-11-30", to: "2026-12-27", size: 100 }), page);
  const q = new URLSearchParams(calls[0].search);
  assert.equal(q.get("from"), "2026-11-30");
  assert.equal(q.get("to"), "2026-12-27");
  assert.equal(q.get("size"), "100");
});

test("deleting a day answers with nothing, and a day that is gone is an error the page can show", async () => {
  const ok = makeApi({ "DELETE /api/v1/checkins/2026-12-27": json(204) });
  assert.equal(await ok.api.deleteCheckin("2026-12-27"), null);
  const gone = makeApi({ "DELETE /api/v1/checkins/2026-12-26": json(404, { status: 404, code: "NOT_FOUND" }) });
  await assert.rejects(gone.api.deleteCheckin("2026-12-26"), (e) => e instanceof ApiError && e.status === 404 && e.code === "NOT_FOUND");
});

// ------------------------------------------------------------------------------------------------ the page around it

test("the class names of this screen belong to it alone, and each has a style rule", () => {
  const src = read("js", "checkin.js");
  const css = read("styles.css").replace(/\/\*[\s\S]*?\*\//g, "");
  const inCss = new Set([...css.matchAll(/\.([A-Za-z_][\w-]*)/g)].map((m) => m[1]));
  const own = new Set();
  for (const m of src.matchAll(/class:\s*(?:"([^"]*)"|`([^`]*)`)/g)) {
    for (const tok of (m[1] ?? m[2]).split(/\s+/)) if (tok && !tok.includes("${")) own.add(tok);
  }
  const shared = new Set(["form", "field", "hint", "form-msg", "row-actions", "btn", "btn-primary", "btn-danger", "small", "muted", "visually-hidden"]);
  const mine = [...own].filter((c) => !shared.has(c));
  assert.ok(mine.length >= 12, "found the class names: " + mine.join(" "));
  for (const c of mine) assert.ok(inCss.has(c), `a style rule for .${c}`);
  for (let level = 1; level <= 5; level++) assert.ok(inCss.has("lvl-" + level), `a style rule for the bar of level ${level}`);
  const html = read("index.html");
  const others = fs.readdirSync(path.join(web, "js")).filter((f) => f.endsWith(".js") && f !== "checkin.js").map((f) => read("js", f)).join("\n");
  for (const c of mine) {
    assert.ok(!new RegExp(`class="[^"]*\\b${c}\\b`).test(html), `.${c} is not used in the page's own markup`);
    assert.ok(!new RegExp(`class:\\s*["\`][^"\`]*\\b${c}\\b`).test(others), `.${c} is not used by another script`);
  }
});

test("the screen is in the menu, the page, the cache list and the consent list, and never touches storage, cookies or the console", () => {
  const html = read("index.html");
  assert.match(html, /id="nav-checkin" href="#\/checkin"/);
  assert.match(html, /id="panel-checkin"/);
  assert.match(read("sw.js"), /"js\/checkin\.js"/);
  assert.match(read("js", "views.js"), /CONSENT_ORDER = \["BIOMETRIC_PROCESSING", "STRESS_ANALYSIS", "WELLNESS_CHECKIN"\]/);
  const src = read("js", "checkin.js");
  for (const banned of [/localStorage/, /sessionStorage/, /document\.cookie/, /console\./, /innerHTML/, /outerHTML/, /insertAdjacentHTML/, /eval\(/, /new Function/, /fetch\(/, /XMLHttpRequest/, /style:/]) {
    assert.doesNotMatch(src, banned, String(banned));
  }
});

test("the screen's words never claim a measurement, a diagnosis or a score", () => {
  const src = read("js", "checkin.js") + read("index.html").slice(read("index.html").indexOf('id="panel-checkin"'), read("index.html").indexOf('id="panel-account"'));
  for (const banned of [/recovery score/i, /readiness/i, /sleep score/i, /diagnos(e|is) (you|your)/i, /clinically/i, /accurate/i, /medical advice/i]) {
    assert.doesNotMatch(src, banned, String(banned));
  }
  assert.match(src, /typed in/i);
  assert.match(src, /not measurements|Nothing measures them/);
});

test("a save that is forced while saving is switched off does nothing: it is stopped before anything is marked busy", () => {
  // Found by a break-it run in the browser: with the consent off the form has no save button; a submit made by hand reached
  // setBusy(null) and left the screen busy for good. The guard must come before the busy flag is set and before any request.
  const src = read("js", "app.js");
  const start = src.indexOf("async function saveCheckin");
  const body = src.slice(start, src.indexOf("async function askDeleteDay"));
  const guard = body.indexOf("consentState().checkin");
  assert.ok(start > 0 && guard > 0, "the consent guard is in saveCheckin");
  assert.ok(guard < body.indexOf("c.busy = true"), "the guard comes before the busy flag");
  assert.ok(guard < body.indexOf("api.saveCheckin"), "the guard comes before the request");
  assert.match(body, /!\$\("checkin-save"\)/, "a missing save button also stops the save");
  assert.match(body, /Saving is switched off/, "the person is told, not left with silence");
});

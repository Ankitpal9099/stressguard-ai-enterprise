// The notification centre (js/notices.js): a small in-memory list of real events of this visit. What is checked: the log
// keeps the newest first and never grows past its limit, counts what is unread, cuts long words, ignores an entry without
// words; the bell says its count in words; the panel says plainly what it is not (no storage, no push) and shows each kind
// of entry with a WORD as well as a colour.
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

const { bellCount, bellLabel, createNotices, kindWord, MAX_NOTICES, noticesView } = await import("../js/notices.js");

const textOf = (n) => (n instanceof FakeText ? n.text : (n.children || []).map(textOf).join(" "));
const all = (n, out = []) => {
  if (n instanceof FakeElement) { out.push(n); n.children.forEach((c) => all(c, out)); }
  return out;
};
const withClass = (n, cls) => all(n).filter((e) => (e.attrs.class || "").split(" ").includes(cls));
const T = new Date("2026-12-27T10:00:00Z");
const log = (opts = {}) => createNotices({ now: () => T, ...opts });

test("the newest entry comes first, each one is unread until the panel is opened", () => {
  const n = log();
  n.add("ok", "First");
  n.add("bad", "Second", "with words");
  assert.deepEqual(n.list().map((x) => x.title), ["Second", "First"]);
  assert.equal(n.unread(), 2);
  assert.equal(n.list()[0].text, "with words");
  assert.equal(n.list()[0].at, T);
  n.markRead();
  assert.equal(n.unread(), 0);
  n.add("info", "Third");
  assert.equal(n.unread(), 1);
  assert.equal(n.list().length, 3, "reading does not remove anything");
});

test("the list never grows past its limit and keeps the newest entries", () => {
  assert.equal(MAX_NOTICES, 30);
  const n = log({ max: 3 });
  for (let i = 1; i <= 5; i += 1) n.add("ok", "Event " + i);
  assert.deepEqual(n.list().map((x) => x.title), ["Event 5", "Event 4", "Event 3"]);
  assert.equal(n.unread(), 3, "the unread count cannot be higher than what is listed");
});

test("an unknown kind becomes a plain note, an entry without words is not made, long words are cut", () => {
  const n = log();
  n.add("whatever", "A note");
  n.add("ok", "   ");
  n.add("ok", "");
  n.add("ok", undefined);
  assert.equal(n.list().length, 1);
  assert.equal(n.list()[0].kind, "info");
  n.add("ok", "x".repeat(500), "y".repeat(900));
  const first = n.list()[0];
  assert.ok(first.title.length <= 120 && first.title.endsWith("…"));
  assert.ok(first.text.length <= 300 && first.text.endsWith("…"));
  n.add("ok", "Two\n lines   and   spaces");
  assert.equal(n.list()[0].title, "Two lines and spaces");
});

test("clearing empties the list and the count; listeners hear about real changes only", () => {
  const n = log();
  let heard = 0;
  const off = n.subscribe(() => { heard += 1; });
  n.markRead(); // nothing unread: no change
  n.clear(); // nothing listed: no change
  assert.equal(heard, 0);
  n.add("ok", "One");
  n.markRead();
  n.clear();
  assert.equal(heard, 3);
  assert.deepEqual(n.list(), []);
  assert.equal(n.unread(), 0);
  off();
  n.add("ok", "Two");
  assert.equal(heard, 3, "after unsubscribing nothing is heard");
});

test("the returned list is a copy: changing it does not change the log", () => {
  const n = log();
  n.add("ok", "One");
  n.list().length = 0;
  assert.equal(n.list().length, 1);
});

test("the bell says its count in words for a screen reader and caps the number it draws", () => {
  assert.equal(bellLabel(0), "Notifications");
  assert.equal(bellLabel(3), "Notifications, 3 new");
  assert.equal(bellCount(0), "");
  assert.equal(bellCount(4), "4");
  assert.equal(bellCount(9), "9");
  assert.equal(bellCount(10), "9+");
  assert.equal(bellCount(-1), "");
  assert.equal(bellCount(NaN), "");
});

test("an empty panel says so, says what the list is not, and has no clear button", () => {
  const v = noticesView([], { onClear: () => {} });
  const text = textOf(v);
  assert.match(text, /Nothing yet/);
  assert.match(text, /Nothing is stored on this device or sent anywhere/);
  assert.match(text, /no push messages/);
  assert.equal(all(v).filter((e) => e.tag === "ol").length, 0);
  assert.equal(all(v).filter((e) => e.tag === "button").length, 0);
});

test("each entry shows a word for its kind, its title, its text and its time; Clear is there only with entries", () => {
  const n = log();
  n.add("ok", "Analysis saved", "Index 54, level Moderate.");
  n.add("bad", "The analysis failed", "");
  n.add("info", "Not enough data");
  let cleared = 0;
  const v = noticesView(n.list(), { onClear: () => { cleared += 1; } });
  const items = all(v).filter((e) => e.tag === "li");
  assert.equal(items.length, 3);
  assert.deepEqual(items.map((li) => withClass(li, "log-kind")[0].children[0].text), ["Note", "Problem", "Done"], "newest first, a word per kind (colour is never the only cue)");
  assert.ok(items[0].attrs.class.includes("log-info") && items[1].attrs.class.includes("log-bad") && items[2].attrs.class.includes("log-ok"));
  assert.match(textOf(items[2]), /Analysis saved/);
  assert.match(textOf(items[2]), /Index 54, level Moderate\./);
  assert.equal(withClass(items[1], "log-text").length, 0, "no empty text line");
  const time = all(items[2]).find((e) => e.tag === "time");
  assert.equal(time.attrs.datetime, T.toISOString());
  const clear = all(v).find((e) => e.tag === "button");
  assert.equal(clear.attrs.id, "bell-clear");
  clear.listeners.click();
  assert.equal(cleared, 1);
});

test("the three kinds have three different words", () => {
  assert.deepEqual(["ok", "info", "bad", "other"].map(kindWord), ["Done", "Note", "Problem", "Note"]);
});

test("the log keeps nothing on the device and uses no network (the page-wide rules in security.test.mjs also cover this file)", () => {
  const src = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "..", "js", "notices.js"), "utf8").replace(/\/\/.*$/gm, "");
  assert.doesNotMatch(src, /Storage|fetch\(|indexedDB|cookie|navigator\.|Notification\b/);
});

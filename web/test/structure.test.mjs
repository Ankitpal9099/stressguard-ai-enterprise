import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const html = fs.readFileSync(path.join(web, "index.html"), "utf8");
const ids = [...html.matchAll(/\sid="([^"]+)"/g)].map((m) => m[1]);

test("every id on the page is unique", () => {
  assert.equal(new Set(ids).size, ids.length, ids.filter((x, i) => ids.indexOf(x) !== i).join(", "));
});

test("every label, description and landmark name points at something that exists", () => {
  for (const m of html.matchAll(/\sfor="([^"]+)"/g)) assert.ok(ids.includes(m[1]), "label for " + m[1]);
  for (const m of html.matchAll(/aria-(?:labelledby|describedby)="([^"]+)"/g)) for (const id of m[1].split(/\s+/)) assert.ok(ids.includes(id), "aria reference " + id);
  // "#/home" style links are routes (js/nav.js), checked in nav.test.mjs; every other "#name" link must point at an id on the page
  for (const m of html.matchAll(/href="#([^"/][^"]*)"/g)) assert.ok(ids.includes(m[1]), "link to #" + m[1]);
});

test("every field has a visible label and every button has a type and a name", () => {
  for (const m of html.matchAll(/<input\b[^>]*>/g)) {
    const id = (m[0].match(/\sid="([^"]+)"/) || [])[1];
    assert.ok(id && new RegExp(`for="${id}"`).test(html), "input without a label: " + m[0].slice(0, 60));
  }
  for (const m of html.matchAll(/<button\b([^>]*)>([\s\S]*?)<\/button>/g)) {
    assert.match(m[1], /\stype="(button|submit)"/, "button without type");
    assert.ok(m[2].replace(/<[^>]+>/g, "").trim().length > 0, "button without text");
  }
});

test("the page has a language, a title, a viewport, one skip link, one main area and a sensible heading order", () => {
  assert.match(html, /<html lang="en">/);
  assert.match(html, /<title>[^<]+<\/title>/);
  assert.match(html, /name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover"/);
  assert.equal((html.match(/class="skip"/g) || []).length, 1);
  assert.equal((html.match(/<main\b/g) || []).length, 1);
  assert.equal((html.match(/<h1\b/g) || []).length, 5, "one h1 for the signed-out view and one for each of the four signed-in screens; only one is shown at a time");
  const levels = [...html.matchAll(/<h([1-6])\b/g)].map((m) => Number(m[1]));
  for (let i = 1; i < levels.length; i += 1) assert.ok(levels[i] - levels[i - 1] <= 1, "heading levels jump at " + i);
});

test("the viewport is not locked (people may zoom)", () => {
  assert.doesNotMatch(html, /user-scalable\s*=\s*no|maximum-scale\s*=\s*1\b/);
});

test("signing out clears every field of the sign-in and create-account forms (shared computers)", () => {
  const app = fs.readFileSync(path.join(web, "js", "app.js"), "utf8");
  const body = app.slice(app.indexOf("function showSignedOut"), app.indexOf("function setBusy"));
  const formFields = [...html.matchAll(/<input\b[^>]*\sid="((?:login|reg)-[a-z]+)"[^>]*>/g)].map((m) => ({ id: m[1], checkbox: /type="checkbox"/.test(m[0]) }));
  assert.ok(formFields.length >= 6, "found the form fields");
  for (const f of formFields) {
    if (f.checkbox) assert.match(body, new RegExp(`\\$\\("${f.id}"\\)\\.checked = false`), f.id);
    else assert.ok(body.includes(`"${f.id}"`), `${f.id} is not cleared when someone signs out`);
  }
});

test("signing out empties the notification list and the info panel, and the list only takes events while someone is signed in", () => {
  const app = fs.readFileSync(path.join(web, "js", "app.js"), "utf8");
  const body = app.slice(app.indexOf("function showSignedOut"), app.indexOf("function setBusy"));
  for (const needle of ['replace($("info-body"))', "closeBell()", "notices.clear()", 'replace($("bell-body"))']) assert.ok(body.includes(needle), `showSignedOut does not do ${needle}`);
  const note = app.slice(app.indexOf("function note("), app.indexOf("function renderBell"));
  assert.match(note, /if \(state\.user\) notices\.add\(/, "an event is listed only while a person is signed in");
  // a new visit starts with an empty list
  const enter = app.slice(app.indexOf("async function enterApp"), app.indexOf("async function loadConsents"));
  assert.ok(enter.includes("notices.clear()"), "enterApp starts a visit with an empty list");
});

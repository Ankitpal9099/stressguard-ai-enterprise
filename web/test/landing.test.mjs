// The start page (signed out) on a phone: the heading and one short paragraph, then the sign-in card, then the longer
// explanation. Before this the card sat about 1300 px down the page on a phone; a person had to scroll past a long text
// to sign in. What is checked: the order of the parts in the page (so keyboard and screen-reader order match what a phone
// shows), the layout rules (one column on a phone, two columns from 940 px with the card on the right), that the honesty
// text is still on the page, and that the new class name is used once (class names are unique per module).
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => fs.readFileSync(path.join(web, p), "utf8");
const html = read("index.html");
const css = read("styles.css");
const landing = html.slice(html.indexOf('<div id="signed-out"'), html.indexOf("<!-- ====", html.indexOf('<div id="signed-out"')));

test("in the page the order is: intro, then the sign-in card, then the longer explanation", () => {
  const intro = landing.indexOf('<section class="intro"');
  const auth = landing.indexOf('<section class="auth card"');
  const more = landing.indexOf('<section class="landing-more"');
  assert.ok(intro >= 0 && auth > intro && more > auth, `positions ${intro}, ${auth}, ${more}`);
});

test("the intro keeps only the heading and one short paragraph", () => {
  const intro = landing.slice(landing.indexOf('<section class="intro"'), landing.indexOf("</section>"));
  assert.match(intro, /<h1 id="intro-h">/);
  assert.match(intro, /<p class="lead">/);
  assert.doesNotMatch(intro, /<ol|<ul|class="honest"/);
});

test("the honesty text is still on the start page, after the card, and is not hidden", () => {
  const more = landing.slice(landing.indexOf('<section class="landing-more"'));
  assert.match(more, /class="honest"/);
  assert.match(more, /fixed formula, not a trained model/);
  assert.match(more, /real data only/);
  assert.match(more, /Your data is private to you/);
  assert.match(more, /<section class="landing-more" aria-label="[^"]+"/, "the section has its own name for a screen reader");
  const opening = more.slice(0, more.indexOf(">") + 1);
  assert.doesNotMatch(opening, /\bhidden\b/, "the section itself is not hidden");
});

test("the layout: one column on a phone with named areas, two columns from 940 px with the card spanning both rows", () => {
  assert.match(css, /\.landing \{[^}]*grid-template-areas: "intro" "auth" "more";/);
  assert.match(css, /\.landing > \.landing-more \{ grid-area: more; \}/);
  assert.match(css, /\.landing > \.intro \{ grid-area: intro; \}/);
  assert.match(css, /\.landing > \.auth \{ grid-area: auth; \}/);
  const wide = css.slice(css.indexOf("@media (min-width: 940px)"));
  assert.match(wide.slice(0, wide.indexOf("\n}")), /\.landing \{[^}]*grid-template-areas: "intro auth" "more auth";/);
});

test("the new class name is used for this one section only", () => {
  assert.equal((html.match(/landing-more/g) || []).length, 1);
  const js = fs.readdirSync(path.join(web, "js")).map((f) => read("js/" + f)).join("\n");
  assert.equal((js.match(/landing-more/g) || []).length, 0);
  assert.equal((css.match(/\.landing-more\b/g) || []).length, 1);
});

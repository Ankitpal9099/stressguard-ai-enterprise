// The theme switch: what it reads, what it writes, what it puts on the page, and how the page is wired to it.
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { applyTheme, BAR_COLOURS, initThemeButton, nextTheme, readTheme, saveTheme, THEME_KEY, THEMES, themeWords } from "../js/theme.js";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => fs.readFileSync(path.join(web, p), "utf8");
const html = read("index.html");

function memory(initial = {}) {
  const data = new Map(Object.entries(initial));
  return { data, getItem: (k) => (data.has(k) ? data.get(k) : null), setItem: (k, v) => data.set(k, String(v)), removeItem: (k) => data.delete(k) };
}
const blocked = () => ({ getItem() { throw new Error("blocked"); }, setItem() { throw new Error("blocked"); }, removeItem() { throw new Error("blocked"); } });

function fakeDoc() {
  const attrs = new Map();
  const tags = [{ content: "#0b0f17", setAttribute(n, v) { if (n === "content") this.content = v; } }, { content: "#f3f5f9", setAttribute(n, v) { if (n === "content") this.content = v; } }];
  return {
    attrs, tags,
    documentElement: { setAttribute: (n, v) => attrs.set(n, v), removeAttribute: (n) => attrs.delete(n), getAttribute: (n) => attrs.get(n) ?? null },
    querySelectorAll: (sel) => (sel === 'meta[name="theme-color"]' ? tags : []),
  };
}
function fakeButton() {
  const listeners = {};
  return { attrs: {}, dataset: {}, setAttribute(n, v) { this.attrs[n] = v; }, addEventListener(type, fn) { listeners[type] = fn; }, click() { listeners.click(); } };
}

test("the stored word is read safely: only dark or light count, anything else means auto", () => {
  assert.equal(readTheme(memory()), "auto");
  assert.equal(readTheme(memory({ [THEME_KEY]: "dark" })), "dark");
  assert.equal(readTheme(memory({ [THEME_KEY]: "light" })), "light");
  for (const junk of ["auto", "", "DARK", "blue", "<script>", "null"]) assert.equal(readTheme(memory({ [THEME_KEY]: junk })), "auto", junk);
  assert.equal(readTheme(blocked()), "auto", "blocked storage follows the device");
});

test("saving writes dark or light and removes the key for auto; blocked storage does not break the page", () => {
  const s = memory();
  assert.equal(saveTheme(s, "dark"), true);
  assert.equal(s.data.get(THEME_KEY), "dark");
  saveTheme(s, "light");
  assert.equal(s.data.get(THEME_KEY), "light");
  saveTheme(s, "auto");
  assert.equal(s.data.has(THEME_KEY), false);
  saveTheme(s, "something else");
  assert.equal(s.data.has(THEME_KEY), false, "nothing but dark or light is ever stored");
  assert.equal(saveTheme(blocked(), "dark"), false);
  assert.deepEqual([...s.data.keys()], [], "no other key was written");
});

test("the button cycles auto, dark, light, auto", () => {
  assert.deepEqual(THEMES, ["auto", "dark", "light"]);
  assert.equal(nextTheme("auto"), "dark");
  assert.equal(nextTheme("dark"), "light");
  assert.equal(nextTheme("light"), "auto");
  assert.equal(nextTheme("unknown"), "auto", "an unknown value starts the cycle again at auto (the page never passes one: readTheme turns anything unexpected into auto)");
});

test("a chosen theme is put on the page and on both theme-colour tags; auto leaves the device in charge", () => {
  const d = fakeDoc();
  applyTheme(d, "light");
  assert.equal(d.attrs.get("data-theme"), "light");
  assert.deepEqual(d.tags.map((t) => t.content), [BAR_COLOURS.light, BAR_COLOURS.light]);
  applyTheme(d, "dark");
  assert.equal(d.attrs.get("data-theme"), "dark");
  assert.deepEqual(d.tags.map((t) => t.content), [BAR_COLOURS.dark, BAR_COLOURS.dark]);
  applyTheme(d, "auto");
  assert.equal(d.attrs.has("data-theme"), false);
  assert.deepEqual(d.tags.map((t) => t.content), [BAR_COLOURS.dark, BAR_COLOURS.light], "first tag dark, the light-device tag light");
});

test("the browser-bar colours are the page colours of the two themes in the style sheet", () => {
  const css = read("styles.css");
  const first = (from) => css.slice(css.indexOf(from)).match(/--bg:\s*(#[0-9a-f]{6})/i)[1].toLowerCase();
  assert.equal(BAR_COLOURS.dark, first(':root, :root[data-theme="dark"] {'));
  assert.equal(BAR_COLOURS.light, first(':root[data-theme="light"] {'));
});

test("the words for the button name the theme and say how to change it", () => {
  assert.deepEqual(themeWords("auto"), { label: "Auto", name: "Theme: Auto. Press to change.", announce: "Theme: Auto, following your device." });
  assert.equal(themeWords("dark").announce, "Theme: Dark, chosen by you.");
  assert.ok(themeWords("light").name.toLowerCase().includes(themeWords("light").label.toLowerCase()), "the spoken name contains the visible word");
});

test("pressing the button changes the page, remembers the choice and tells screen-reader users", () => {
  const d = fakeDoc();
  const s = memory();
  const button = fakeButton();
  const label = { textContent: "" };
  const live = { textContent: "" };
  const current = initThemeButton({ doc: d, storage: s, button, label, live });
  assert.equal(current(), "auto");
  assert.equal(label.textContent, "Auto");
  assert.equal(live.textContent, "", "nothing is announced when the page opens");
  button.click();
  assert.equal(current(), "dark");
  assert.equal(d.attrs.get("data-theme"), "dark");
  assert.equal(s.data.get(THEME_KEY), "dark");
  assert.equal(label.textContent, "Dark");
  assert.equal(button.attrs["aria-label"], "Theme: Dark. Press to change.");
  assert.equal(live.textContent, "Theme: Dark, chosen by you.");
  button.click();
  assert.equal(s.data.get(THEME_KEY), "light");
  button.click();
  assert.equal(s.data.has(THEME_KEY), false, "back to auto removes the key");
  assert.equal(d.attrs.has("data-theme"), false);
});

test("a theme chosen earlier is applied when the page opens", () => {
  const d = fakeDoc();
  const button = fakeButton();
  initThemeButton({ doc: d, storage: memory({ [THEME_KEY]: "light" }), button, label: { textContent: "" }, live: { textContent: "" } });
  assert.equal(d.attrs.get("data-theme"), "light");
  assert.equal(button.dataset.theme, "light");
});

test("the page has the theme button with a visible word and an accessible name, and a polite live region", () => {
  assert.match(html, /<button type="button" class="btn btn-quiet theme-btn" id="theme-btn" aria-label="Theme: Auto\. Press to change\.">/);
  assert.match(html, /<span class="theme-label" id="theme-label">Auto<\/span>/);
  assert.match(html, /id="theme-live" role="status" aria-live="polite"/);
  assert.match(html, /<meta name="color-scheme" content="dark light">/);
  assert.equal((html.match(/<meta name="theme-color"/g) || []).length, 2);
});

test("the app connects the button when it starts and does not touch storage itself", () => {
  const app = read("js/app.js");
  assert.match(app, /import \{ initThemeButton \} from "\.\/theme\.js";/);
  assert.match(app, /initThemeButton\(\{ button: \$\("theme-btn"\), label: \$\("theme-label"\), live: \$\("theme-live"\) \}\);/);
  assert.doesNotMatch(app, /localStorage/);
});

test("the loading placeholder exists in the views, is hidden from screen readers and is used where something loads", () => {
  const views = read("js/views.js");
  assert.match(views, /export function skeleton\(\)/);
  assert.match(views, /class: "skeleton", "aria-hidden": "true"/);
  const app = read("js/app.js");
  assert.equal((app.match(/skeleton\(\)/g) || []).length, 7, "the consent, path, overview, saved-results and analysis loading states, and the two of the check-in screen");
  assert.match(read("styles.css"), /\.skeleton-line/);
});

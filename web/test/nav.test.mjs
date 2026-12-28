// The app shell (phase U2): the screens that exist, the address fragment that names them, the router that shows one at a
// time, the menu width, and how the page is wired to all of it. The router runs here against small fakes of the page
// and the window, so what it does is tested, not only what it says.
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { classifyHash, createRouter, DEFAULT_ROUTE, defaultNavMode, hashFor, initNavToggle, isRoute, navWords, nextNavMode, ROUTES, titleOf } from "../js/nav.js";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (...p) => fs.readFileSync(path.join(web, ...p), "utf8");
const html = read("index.html");
const app = read("js", "app.js");
const ids = ROUTES.map((r) => r.id);

// ------------------------------------------------------------------------------------------------ fakes

function fakeElement(name) {
  const attrs = new Map();
  const classes = new Set();
  const el = {
    name, hidden: false, focused: 0,
    setAttribute: (k, v) => attrs.set(k, String(v)),
    removeAttribute: (k) => attrs.delete(k),
    getAttribute: (k) => (attrs.has(k) ? attrs.get(k) : null),
    classList: { toggle: (c, on) => { if (on) classes.add(c); else classes.delete(c); }, contains: (c) => classes.has(c) },
    focus() { el.focused += 1; },
    textContent: "",
    listeners: {},
    addEventListener(type, fn) { el.listeners[type] = fn; },
  };
  return el;
}

function rig({ hash = "", onChange } = {}) {
  const panels = {};
  const links = {};
  for (const id of ids) {
    panels[id] = Object.assign(fakeElement("panel-" + id), { hidden: true });
    const h1 = fakeElement("h1-" + id);
    panels[id].querySelector = (sel) => (sel === "h1" ? h1 : null);
    panels[id].h1 = h1;
    links[id] = fakeElement("link-" + id);
  }
  const events = [];
  const handlers = {};
  const win = {
    location: { hash, pathname: "/app/", search: "" },
    history: {
      pushState: (_s, _t, url) => { events.push("push " + url); win.location.hash = url; },
      replaceState: (_s, _t, url) => { events.push("replace " + url); win.location.hash = url.startsWith("#") ? url : ""; },
    },
    addEventListener: (type, fn) => { handlers[type] = fn; },
    scrollTo: (x, y) => events.push(`scroll ${x},${y}`),
  };
  const doc = { title: "Start title" };
  const shell = fakeElement("shell");
  const nav = Object.assign(fakeElement("nav"), { hidden: true });
  const router = createRouter({ doc, win, shell, nav, panels, links, suffix: "StressGuard (test copy)", baseTitle: "Start title", onChange });
  const visible = () => ids.filter((id) => !panels[id].hidden);
  const current = () => ids.filter((id) => links[id].getAttribute("aria-current") === "page");
  const navigate = (newHash) => { win.location.hash = newHash; handlers.hashchange(); };
  return { router, panels, links, win, doc, shell, nav, events, visible, current, navigate };
}

// ------------------------------------------------------------------------------------------------ the info panel follows the screen

test("the router tells the page each time a screen is shown, and never while nobody is signed in", () => {
  const seen = [];
  const r = rig({ onChange: (id) => seen.push(id) });
  r.router.setSignedIn(true);
  r.navigate("#/history");
  r.router.go("account");
  r.navigate("#/nothing"); // an unknown screen goes home
  assert.deepEqual(seen, ["home", "history", "account", "home"]);
  r.router.setSignedIn(false);
  assert.deepEqual(seen, ["home", "history", "account", "home"], "signing out shows no screen");
});

test("the page hands the router its callback and the info panel is redrawn from it", () => {
  assert.match(app, /onChange: \(id\) => renderInfo\(id\)/);
});

// ------------------------------------------------------------------------------------------------ the list of screens

test("the menu lists exactly the screens that exist, and every one has a link, a screen and a heading in the page", () => {
  assert.deepEqual(ids, ["home", "devices", "history", "checkin", "account"]);
  assert.equal(new Set(ids).size, ids.length);
  assert.equal(DEFAULT_ROUTE, "home");
  for (const r of ROUTES) {
    assert.match(html, new RegExp(`<a class="nav-link" id="nav-${r.id}" href="#/${r.id}">`), `a link for ${r.id}`);
    assert.ok(html.includes(`<span class="nav-label">${r.label}</span>`), `the label ${r.label}`);
    const panel = html.slice(html.indexOf(`id="panel-${r.id}"`));
    assert.ok(html.includes(`id="panel-${r.id}"`), `a screen for ${r.id}`);
    assert.match(panel.slice(0, 400), /<h1 id="[^"]+" tabindex="-1">/, `${r.id} has a heading that can take the focus`);
    assert.ok(panel.slice(0, 600).includes(titleOf(r.id) === "Home" ? ">Home<" : `>${titleOf(r.id)}<`), `the heading of ${r.id} is its title`);
  }
  assert.equal((html.match(/class="nav-link"/g) || []).length, ROUTES.length, "no menu link without a route");
  assert.equal((html.match(/class="panel[ "]/g) || []).length, ROUTES.length, "no screen without a route");
});

test("every screen has the places the page code writes into, so no menu entry leads to an empty screen", () => {
  const must = { home: ["path-body", "analyse-body", "result-body"], devices: ["band-body", "data-body"], history: ["history-body"], checkin: ["checkin-body", "checkin-grid-body"], account: ["consent-body", "export-body", "erase-body"] };
  for (const [id, wanted] of Object.entries(must)) {
    const start = html.indexOf(`id="panel-${id}"`);
    const rest = html.slice(start + 10);
    const end = rest.search(/<section class="panel[ "]|<\/div>\s*\n\s*<\/main>/);
    const block = html.slice(start, end === -1 ? undefined : start + 10 + end);
    for (const w of wanted) assert.ok(block.includes(`id="${w}"`), `${w} is on the ${id} screen`);
  }
});

test("every element the page code looks up exists in the page or is made by the views (nothing was lost in the restructure)", () => {
  const used = new Set([...app.matchAll(/\$\("([a-z0-9-]+)"\)/g)].map((m) => m[1]));
  const inPage = new Set([...html.matchAll(/\sid="([^"]+)"/g)].map((m) => m[1]));
  const views = read("js", "views.js") + read("js", "app.js") + read("js", "checkin.js");
  const made = new Set([...views.matchAll(/\bid:\s*"([a-z0-9-]+)"/g)].map((m) => m[1]));
  const missing = [...used].filter((id) => !inPage.has(id) && !made.has(id));
  assert.deepEqual(missing, []);
});

// ------------------------------------------------------------------------------------------------ the address

test("an address fragment is a route, an unknown route, or none of our business", () => {
  assert.deepEqual(classifyHash("#/home"), { type: "route", id: "home" });
  assert.deepEqual(classifyHash("#/devices/"), { type: "route", id: "devices" });
  for (const bad of ["#/nothing", "#/devices?x=1", "#/", "#/home/extra", "#/__proto__", "#/constructor", "#/HOME", "#/<script>", "#//evil.example"]) {
    assert.deepEqual(classifyHash(bad), { type: "unknown" }, bad);
  }
  for (const other of ["#main", "", "#", "history", null, undefined, 42]) assert.deepEqual(classifyHash(other), { type: "other" }, String(other));
  assert.equal(hashFor("history"), "#/history");
  assert.equal(isRoute("home"), true);
  assert.equal(isRoute("toString"), false);
  assert.equal(titleOf("account"), "Privacy and account");
  assert.equal(titleOf("nothing"), "");
});

test("whatever is in the address, the router can only show one of the five known screens", () => {
  const r = rig();
  r.router.setSignedIn(true);
  for (const hash of ["#/<img src=x onerror=alert(1)>", "#/../../etc", "#/home%00", "#/devices#x", "javascript:alert(1)"]) {
    r.navigate(hash);
    assert.equal(r.visible().length, 1, hash);
    assert.ok(ids.includes(r.visible()[0]), hash);
  }
});

// ------------------------------------------------------------------------------------------------ the router

test("signing in shows Home by default, writes it into the address and puts the menu on screen", () => {
  const r = rig();
  r.router.setSignedIn(true);
  assert.deepEqual(r.visible(), ["home"]);
  assert.deepEqual(r.current(), ["home"]);
  assert.equal(r.nav.hidden, false);
  assert.equal(r.shell.classList.contains("has-nav"), true);
  assert.equal(r.doc.title, "Home - StressGuard (test copy)");
  assert.deepEqual(r.events, ["replace #/home"]);
  assert.equal(r.panels.home.h1.focused, 0, "signing in does not steal the focus from the page");
});

test("signing in with a screen in the address goes there", () => {
  const r = rig({ hash: "#/history" });
  r.router.setSignedIn(true);
  assert.deepEqual(r.visible(), ["history"]);
  assert.equal(r.doc.title, "History - StressGuard (test copy)");
  assert.deepEqual(r.events, [], "the address was already right");
});

test("following a link shows that screen, marks it as current, moves the focus to its heading and scrolls to the top", () => {
  const r = rig();
  r.router.setSignedIn(true);
  r.events.length = 0;
  r.navigate("#/devices");
  assert.deepEqual(r.visible(), ["devices"]);
  assert.deepEqual(r.current(), ["devices"]);
  assert.equal(r.panels.devices.h1.focused, 1);
  assert.deepEqual(r.events, ["scroll 0,0"]);
  assert.equal(r.doc.title, "Devices and data - StressGuard (test copy)");
});

test("the back button works: going back to an earlier fragment shows the earlier screen", () => {
  const r = rig();
  r.router.setSignedIn(true);
  r.router.go("history");
  r.router.go("account");
  assert.deepEqual(r.visible(), ["account"]);
  r.navigate("#/history"); // back
  assert.deepEqual(r.visible(), ["history"]);
  r.navigate("#/home"); // back again
  assert.deepEqual(r.visible(), ["home"]);
});

test("the skip link and other in-page anchors leave the screen alone", () => {
  const r = rig();
  r.router.setSignedIn(true);
  r.navigate("#/account");
  r.events.length = 0;
  r.navigate("#main");
  assert.deepEqual(r.visible(), ["account"]);
  assert.deepEqual(r.events, []);
});

test("an unknown screen goes Home without stealing the focus", () => {
  const r = rig();
  r.router.setSignedIn(true);
  r.navigate("#/devices");
  r.events.length = 0;
  r.navigate("#/bogus");
  assert.deepEqual(r.visible(), ["home"]);
  assert.deepEqual(r.events, ["replace #/home"]);
});

test("going from code pushes one history entry, does not repeat itself, and ignores names that are not screens or a signed-out state", () => {
  const r = rig();
  r.router.go("devices");
  assert.deepEqual(r.visible(), [], "signed out: nothing is shown");
  r.router.setSignedIn(true);
  r.events.length = 0;
  r.router.go("history");
  r.router.go("history");
  r.router.go("nothing");
  r.router.go("toString");
  assert.deepEqual(r.events, ["push #/history"]);
  assert.deepEqual(r.visible(), ["history"]);
  assert.equal(r.panels.history.h1.focused, 0, "the caller decides where the focus goes");
  assert.equal(r.router.current(), "history");
});

test("while nobody is signed in the address is ignored", () => {
  const r = rig();
  r.navigate("#/devices");
  assert.deepEqual(r.visible(), []);
  assert.equal(r.nav.hidden, true);
});

test("signing out hides the menu and every screen, restores the tab title and clears the screen from the address", () => {
  const r = rig();
  r.router.setSignedIn(true);
  r.router.go("account");
  r.events.length = 0;
  r.router.setSignedIn(false);
  assert.deepEqual(r.visible(), []);
  assert.deepEqual(r.current(), []);
  assert.equal(r.nav.hidden, true);
  assert.equal(r.shell.classList.contains("has-nav"), false);
  assert.equal(r.doc.title, "Start title");
  assert.deepEqual(r.events, ["replace /app/"]);
  assert.equal(r.router.current(), null);
  // a second sign-in starts from the address again, not from the old screen
  r.router.setSignedIn(true);
  assert.deepEqual(r.visible(), ["home"]);
});

// ------------------------------------------------------------------------------------------------ the menu width

test("the menu is wide on a wide screen and narrow otherwise; the button flips it and says what it will do", () => {
  assert.equal(defaultNavMode(true), "full");
  assert.equal(defaultNavMode(false), "rail");
  assert.equal(nextNavMode("full"), "rail");
  assert.equal(nextNavMode("rail"), "full");
  assert.deepEqual(navWords("full"), { label: "Collapse menu", text: "Collapse" });
  assert.deepEqual(navWords("rail"), { label: "Expand menu", text: "Expand" });
  const shell = fakeElement("shell");
  const button = fakeElement("button");
  const text = fakeElement("text");
  const mode = initNavToggle({ shell, button, text, wide: false });
  assert.equal(mode(), "rail");
  assert.equal(shell.getAttribute("data-nav"), "rail");
  assert.equal(button.getAttribute("aria-label"), "Expand menu");
  button.listeners.click();
  assert.equal(mode(), "full");
  assert.equal(shell.getAttribute("data-nav"), "full");
  assert.equal(button.getAttribute("aria-label"), "Collapse menu");
  assert.equal(text.textContent, "Collapse");
  button.listeners.click();
  assert.equal(shell.getAttribute("data-nav"), "rail");
});

// ------------------------------------------------------------------------------------------------ how the page is wired

test("the page code switches the router on sign-in and off in every signed-out path, and views a stored result on Home", () => {
  assert.match(app, /import \{ createRouter, initNavToggle, ROUTES \} from "\.\/nav\.js";/);
  const enter = app.slice(app.indexOf("async function enterApp"), app.indexOf("// ---", app.indexOf("async function enterApp")));
  assert.ok(enter.includes("router.setSignedIn(true)"));
  const out = app.slice(app.indexOf("function showSignedOut"), app.indexOf("function setBusy"));
  assert.ok(out.includes("router.setSignedIn(false)"), "every way of ending up signed out (sign-out, ended session, erasure) goes through showSignedOut");
  const open = app.slice(app.indexOf("function openStored"), app.indexOf("function askDelete"));
  assert.ok(open.indexOf('router.go("home")') !== -1 && open.indexOf('router.go("home")') < open.indexOf("showResult("), "the result card is on Home, so go there first");
});

test("the start-up splash is shown only while a stored session is restored and is hidden in every outcome", () => {
  assert.match(html, /<div id="splash" class="splash" role="status" aria-live="polite" hidden>/);
  const start = app.slice(app.indexOf("async function start"));
  const guard = start.indexOf("if (api.hasSession())");
  assert.ok(guard !== -1 && start.indexOf("showSplash()") > guard, "the splash is shown inside the stored-session branch");
  assert.equal((start.match(/showSplash\(\)/g) || []).length, 1, "and nowhere else");
  assert.ok(app.slice(app.indexOf("function showSignedOut"), app.indexOf("function setBusy")).includes("hideSplash()"));
  assert.ok(app.slice(app.indexOf("async function enterApp"), app.indexOf("async function loadConsents")).includes("hideSplash()"));
  assert.match(html, /id="splash-server"/);
  assert.match(html, /id="splash-session"/);
});

test("the demo-data message links to the analysis instead of moving the focus to a button on another screen", () => {
  assert.ok(app.includes("analyseNextLink()"));
  assert.ok(!app.includes('$("run-analysis")'), "run-analysis is on Home; the page no longer reaches for it from the Devices screen");
  const views = read("js", "views.js");
  assert.match(views, /href: "#\/home" \}, "Go to Home to analyse"/);
});

test("texts that used to say step 1, step 2 or above now name the screen", () => {
  for (const f of [["js", "views.js"], ["js", "app.js"], ["js", "messages.js"]]) {
    const text = read(...f);
    assert.doesNotMatch(text, /in step [12]\b|Add some in step|\\"Your own band\\" above/, f.join("/"));
  }
});

test("the menu styles: a 44 px target, a bar on phones with room for the home indicator, a side menu from 720 px, and a visible current screen", () => {
  const css = read("styles.css");
  assert.match(css, /\.nav-link \{[^}]*min-height: 3\.75rem/);
  assert.match(css, /\.nav \{[^}]*position: fixed;[^}]*bottom: 0/);
  assert.match(css, /env\(safe-area-inset-bottom\)/);
  assert.match(css, /@media \(min-width: 720px\) \{\s*\.shell\[data-nav="rail"\]/);
  assert.match(css, /\.nav-link\[aria-current="page"\]/);
  assert.match(css, /\.has-nav \.shell-body \{ padding-bottom: calc\(3\.75rem/, "the last line of a page is not hidden behind the bar");
});

test("the result layout depends on the width of the result card (the side menu takes room from it), and its rules come after the base rules so they win", () => {
  const css = read("styles.css");
  assert.match(css, /\.result-card \{ container-type: inline-size; \}/);
  const base = css.indexOf(".result-top { display: grid;");
  const baseCards = css.indexOf(".cards { display: grid;");
  const q1 = css.indexOf("@container (min-width: 38rem) { .result-top");
  const q2 = css.indexOf("@container (min-width: 32rem) { .cards");
  assert.ok(base !== -1 && baseCards !== -1 && q1 > base && q2 > baseCards, "an equal-strength rule that comes later wins, so the container rules must come after the base rules");
  const wide = css.slice(css.indexOf("/* ================================================================ 5. wider screens"));
  assert.doesNotMatch(wide, /\.result-top|\.cards \{/, "no window-width rule decides the result layout any more");
});

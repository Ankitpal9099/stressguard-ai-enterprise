import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { config } from "../config.js";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => fs.readFileSync(path.join(web, p), "utf8");
// the code without its comments (a comment may talk about innerHTML or show an example address)
const code = (p) => read(p).replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*\/\/.*$/gm, "");
const jsFiles = ["config.js", "sw.js", ...fs.readdirSync(path.join(web, "js")).map((f) => "js/" + f)];
const html = read("index.html");
const csp = Object.fromEntries(
  JSON.parse(read("vercel.json")).headers[0].headers.map((h) => [h.key, h.value]),
)["Content-Security-Policy"].split(";").map((d) => d.trim().split(/\s+/)).reduce((acc, [name, ...values]) => ({ ...acc, [name]: values }), {});

test("no script turns text into HTML or runs text as code", () => {
  const banned = [/\binnerHTML\b/, /\bouterHTML\b/, /\binsertAdjacentHTML\b/, /\bdocument\.write\b/, /\beval\s*\(/, /\bnew Function\b/, /setTimeout\(\s*["'`]/, /setInterval\(\s*["'`]/, /\bimportScripts\b/, /javascript:/i];
  for (const f of jsFiles) for (const re of banned) assert.doesNotMatch(code(f), re, `${f} uses ${re}`);
});

// The one display preference the page keeps on the device: the theme word. Nothing else may use localStorage.
const THEME_FILES = ["js/theme.js", "js/theme-init.js"];

test("tokens live in sessionStorage only (gone with the tab); nothing is written to localStorage (except the theme word), cookies or the console", () => {
  for (const f of jsFiles) {
    const src = code(f);
    if (!THEME_FILES.includes(f)) assert.doesNotMatch(src, /\blocalStorage\b/, f);
    assert.doesNotMatch(src, /document\.cookie/, f);
    assert.doesNotMatch(src, /\bconsole\./, f);
    assert.doesNotMatch(src, /\bXMLHttpRequest\b|\bWebSocket\b|\bsendBeacon\b/, f);
  }
  assert.match(read("js/app.js"), /window\.sessionStorage/);
});

test("the theme files keep exactly one thing on the device: the word dark or light under the key sg-theme", () => {
  const theme = code("js/theme.js");
  const init = code("js/theme-init.js");
  assert.match(theme, /export const THEME_KEY = "sg-theme";/);
  for (const m of theme.matchAll(/\b(getItem|setItem|removeItem)\(([^)]*)\)/g)) assert.match(m[2].trim(), /^THEME_KEY(,\s*theme)?$/, "theme.js touches storage with " + m[0]);
  assert.match(theme, /if \(theme === "dark" \|\| theme === "light"\) storage\.setItem\(THEME_KEY, theme\)/, "only dark or light is ever written");
  assert.deepEqual([...init.matchAll(/\b(getItem|setItem|removeItem)\(([^)]*)\)/g)].map((m) => m[1] + " " + m[2].trim()), ['getItem "sg-theme"'], "the early script only reads the key");
  // the page asks for the early script in the head, as a classic script (a module would run too late)
  assert.match(html, /<script src="js\/theme-init\.js"><\/script>/);
  assert.ok(html.indexOf("js/theme-init.js") < html.indexOf('href="styles.css"'), "the theme is set before the style sheet is applied");
});

test("the only web addresses in the code are the configured ones and the SVG name space", () => {
  for (const f of jsFiles) {
    if (f === "config.js") continue;
    const urls = [...code(f).matchAll(/https?:\/\/[^\s"'`)]+/g)].map((m) => m[0]);
    for (const u of urls) assert.equal(u, "http://www.w3.org/2000/svg", `${f} contains ${u}`);
  }
});

test("the page loads nothing from anywhere else and has no inline script, inline style or event attribute", () => {
  assert.doesNotMatch(html, /<script(?![^>]*\bsrc=)/i, "inline script");
  assert.doesNotMatch(html, /\sstyle\s*=/i, "inline style attribute");
  assert.doesNotMatch(html, /\son[a-z]+\s*=/i, "event attribute");
  for (const m of html.matchAll(/(?:src|href)="([^"]+)"/g)) {
    if (m[1].startsWith("#") || m[1] === "./" ) continue;
    assert.doesNotMatch(m[1], /^(https?:)?\/\//, `outside address ${m[1]} must be set by config.js (links) and not be a script or style`);
  }
  assert.doesNotMatch(read("styles.css"), /@import|url\(\s*["']?https?:/i);
  assert.doesNotMatch(read("styles.css"), /url\(/i, "no images or fonts are loaded from the style sheet");
});

test("links that open another site cannot reach back to this page", () => {
  for (const m of html.matchAll(/<a\b[^>]*target="_blank"[^>]*>/g)) assert.match(m[0], /rel="[^"]*noopener[^"]*noreferrer[^"]*"/);
});

test("the content security policy blocks everything except this page's own files and the one backend", () => {
  assert.deepEqual(csp["default-src"], ["'none'"]);
  assert.deepEqual(csp["script-src"], ["'self'"]);
  assert.deepEqual(csp["style-src"], ["'self'"]);
  assert.deepEqual(csp["frame-ancestors"], ["'none'"]);
  assert.deepEqual(csp["object-src"], ["'none'"]);
  assert.deepEqual(csp["base-uri"], ["'none'"]);
  assert.deepEqual(csp["form-action"], ["'none'"]);
  for (const [name, values] of Object.entries(csp)) for (const v of values) assert.doesNotMatch(v, /unsafe-|\*|^https?:\/\/\*|^data:$/, `${name} allows ${v}`);
  assert.deepEqual(csp["connect-src"], [new URL(config.apiBase).origin], "the backend is the only place the page may talk to");
  assert.equal(new URL(config.healthUrl).origin, new URL(config.apiBase).origin);
});

test("the other security headers are set", () => {
  const headers = Object.fromEntries(JSON.parse(read("vercel.json")).headers[0].headers.map((h) => [h.key, h.value]));
  assert.equal(headers["X-Content-Type-Options"], "nosniff");
  assert.equal(headers["Referrer-Policy"], "no-referrer");
  assert.equal(headers["X-Frame-Options"], "DENY");
  assert.equal(headers["Cross-Origin-Opener-Policy"], "same-origin");
  assert.match(headers["Permissions-Policy"], /camera=\(\)/);
  assert.match(headers["Permissions-Policy"], /bluetooth=\(self\)/, "only this page may use Bluetooth (the band step needs it)");
  assert.doesNotMatch(headers["Permissions-Policy"], /bluetooth=\(\*\)/);
});

test("the backend address is a secure one (plain HTTP only for this computer) and is not read from the page address", () => {
  const api = new URL(config.apiBase);
  assert.ok(api.protocol === "https:" || ["localhost", "127.0.0.1"].includes(api.hostname));
  assert.equal(api.username + api.password, "");
  // js/nav.js is the one deliberate exception: the router reads the address fragment ("#/devices") to choose WHICH SCREEN to show.
  // Its answer can only be one of four fixed ids (see nav.test.mjs), it never reaches the backend address, a request or the page text,
  // and it still must not read the query string.
  for (const f of jsFiles.filter((x) => x !== "js/nav.js")) assert.doesNotMatch(code(f), /location\.(search|hash)|URLSearchParams\(\s*(window\.)?location/, `${f} reads the page address`);
  const nav = code("js/nav.js");
  assert.doesNotMatch(nav, /location\.search|URLSearchParams/, "the router does not read the query string");
  assert.doesNotMatch(nav, /\bfetch\s*\(|XMLHttpRequest|sendBeacon|innerHTML|eval\(|import\s.*(api|config)/, "the router does not talk to the network, build HTML or import the backend client");
});

test("the files that must not be published stay out of the deployment", () => {
  const ignore = read(".vercelignore").split(/\r?\n/);
  for (const name of ["test", "scripts", "package.json"]) assert.ok(ignore.includes(name), name);
});

test("no secret-looking value is in the shipped files", () => {
  for (const f of [...jsFiles, "index.html", "styles.css", "vercel.json"]) {
    const src = read(f);
    assert.doesNotMatch(src, /\b[0-9a-f]{64}\b/i, f);
    assert.doesNotMatch(src, /eyJ[A-Za-z0-9_-]{10,}\./, f + " looks like it holds a token");
    assert.doesNotMatch(src, /\b(api[_-]?key|secret|passwd|token)\s*[:=]\s*["'][^"'\s]{12,}["']/i, f);
  }
});

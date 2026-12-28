import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import net from "node:net";
import { spawn } from "node:child_process";
import { fileURLToPath } from "node:url";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => fs.readFileSync(path.join(web, p), "utf8");
const exists = (p) => fs.existsSync(path.join(web, p));
const code = (p) => read(p).replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*\/\/.*$/gm, "");
const manifest = JSON.parse(read("manifest.webmanifest"));
const html = read("index.html");
const sw = read("sw.js");

function pngSize(file) {
  const b = fs.readFileSync(path.join(web, file));
  assert.equal(b.subarray(0, 8).toString("hex"), "89504e470d0a1a0a", file + " is not a PNG");
  return { width: b.readUInt32BE(16), height: b.readUInt32BE(20) };
}

test("the manifest has what a phone needs to install the page as an app", () => {
  assert.ok(manifest.name && manifest.short_name);
  assert.ok(manifest.short_name.length <= 12, "short_name is cut on a home screen");
  assert.equal(manifest.display, "standalone");
  assert.equal(manifest.lang, "en");
  assert.match(manifest.name, /test copy/i, "the name must say it is a test copy");
  assert.doesNotMatch(JSON.stringify(manifest), /medical-grade|diagnos(is|e)s? (stress|illness)|clinically validated/i);
  // start page and scope stay inside this site
  const origin = "https://example.test";
  const base = new URL("manifest.webmanifest", origin + "/");
  assert.equal(new URL(manifest.start_url, base).origin, origin);
  assert.ok(new URL(manifest.start_url, base).pathname.startsWith(new URL(manifest.scope, base).pathname));
  assert.match(manifest.theme_color, /^#[0-9a-f]{6}$/i);
  assert.match(manifest.background_color, /^#[0-9a-f]{6}$/i);
});

test("the manifest colours are the page colour of the dark theme, and the light bar colour is the page colour of the light theme", () => {
  const css = read("styles.css");
  const colour = (from, name) => (css.slice(css.indexOf(from)).match(new RegExp(`--${name}:\\s*(#[0-9a-fA-F]{6})`)) || [])[1].toLowerCase();
  const dark = colour(":root, :root[data-theme=\"dark\"]", "bg");
  const light = colour(":root[data-theme=\"light\"]", "bg");
  assert.equal(manifest.theme_color.toLowerCase(), dark);
  assert.equal(manifest.background_color.toLowerCase(), dark);
  assert.match(html, new RegExp(`<meta name="theme-color" content="${manifest.theme_color}">`, "i"));
  assert.match(html, new RegExp(`<meta name="theme-color" content="${light}" media="\\(prefers-color-scheme: light\\)">`, "i"));
});

test("every icon in the manifest exists, is a real PNG of the size it claims, and both kinds are there", () => {
  const purposes = new Set();
  for (const icon of manifest.icons) {
    assert.ok(exists(icon.src), icon.src + " is missing");
    const [w, h] = icon.sizes.split("x").map(Number);
    assert.deepEqual(pngSize(icon.src), { width: w, height: h }, icon.src);
    assert.equal(icon.type, "image/png");
    purposes.add(icon.purpose);
    if (icon.purpose === "any") assert.ok([192, 512].includes(w));
  }
  assert.ok(purposes.has("any") && purposes.has("maskable"));
  assert.ok(manifest.icons.some((i) => i.sizes === "192x192" && i.purpose === "any"));
  assert.ok(manifest.icons.some((i) => i.sizes === "512x512" && i.purpose === "any"));
  assert.ok(manifest.icons.some((i) => i.sizes === "512x512" && i.purpose === "maskable"));
});

test("the page links the manifest, the theme colour, the iPhone icon and the install script; the install button is hidden at first", () => {
  assert.match(html, /<link rel="manifest" href="manifest\.webmanifest">/);
  const apple = html.match(/<link rel="apple-touch-icon" href="([^"]+)"/);
  assert.ok(apple && exists(apple[1]));
  assert.deepEqual(pngSize(apple[1]), { width: 180, height: 180 });
  assert.match(html, /<script type="module" src="js\/pwa\.js"><\/script>/);
  assert.match(html, /<button type="button" class="btn btn-install" id="install-btn" hidden>Install app<\/button>/);
});

test("the content policy lets the page load its manifest and worker from itself and nothing more", () => {
  const csp = Object.fromEntries(JSON.parse(read("vercel.json")).headers[0].headers.map((h) => [h.key, h.value]))["Content-Security-Policy"];
  const directive = (name) => (csp.split(";").map((d) => d.trim()).find((d) => d.startsWith(name + " ")) || "").split(/\s+/).slice(1);
  assert.deepEqual(directive("manifest-src"), ["'self'"]);
  assert.deepEqual(directive("worker-src"), ["'self'"]);
  assert.deepEqual(directive("img-src"), ["'self'"]);
});

// The service worker is run here in a small fake of its environment, so its rules are tested by what it does.
function runWorker({ origin = "https://app.example.test", fetchImpl }) {
  const listeners = {};
  const store = new Map();
  const cache = {
    async addAll(requests) { for (const r of requests) store.set(new URL(r.url, origin + "/").href, "stored:" + r.url); },
    async put(k, response) { store.set(k, response); },
    async match(k) { return store.get(k); },
  };
  const calls = [];
  const sandbox = {
    self: {
      location: { origin },
      registration: { scope: origin + "/" },
      addEventListener: (type, fn) => { listeners[type] = fn; },
      skipWaiting: async () => {},
      clients: { claim: async () => {} },
    },
    caches: { open: async () => cache, keys: async () => ["stressguard-shell-v0", "other-app", "stressguard-shell-v2", "stressguard-shell-v3", "stressguard-shell-v4", "stressguard-shell-v5", "stressguard-shell-v6", "stressguard-shell-v7", "stressguard-shell-v8"], delete: async (n) => { calls.push("delete " + n); return true; } },
    Request: class { constructor(url, init) { this.url = new URL(url, origin + "/").href; this.init = init; } },
    Response: { error: () => "network-error" },
    URL,
    fetch: async (request, init) => { calls.push("fetch " + (request.url || request)); return fetchImpl(request, init); },
  };
  vm.runInNewContext(sw, sandbox);
  async function ask(url, { method = "GET" } = {}) {
    let answer = null;
    listeners.fetch({ request: { url, method }, respondWith: (p) => { answer = p; } });
    return answer === null ? "not handled" : await answer;
  }
  return { listeners, store, calls, ask, origin };
}

test("the worker answers only GET requests for the page's own files; the backend and everything else is left alone", async () => {
  const w = runWorker({ fetchImpl: async () => ({ ok: true, redirected: false, clone() { return this; }, body: "fresh" }) });
  assert.equal(await w.ask("https://stressguard-api.vercel.app/api/v1/analyses"), "not handled", "the backend must never be touched");
  assert.equal(await w.ask("https://stressguard-api.vercel.app/api/v1/auth/login", { method: "POST" }), "not handled");
  assert.equal(await w.ask(w.origin + "/api/v1/anything"), "not handled");
  assert.equal(await w.ask(w.origin + "/styles.css", { method: "POST" }), "not handled");
  assert.equal(await w.ask(w.origin + "/js/app.js", { method: "GET" }).then((r) => r.body), "fresh");
  assert.equal(await w.ask(w.origin + "/?utm=1").then((r) => r.body), "fresh", "the start page counts with a query too");
});

test("the worker is network first: it uses and stores the fresh file, and uses the stored one only when the network fails", async () => {
  let online = true;
  const w = runWorker({ fetchImpl: async () => { if (!online) throw new TypeError("offline"); return { ok: true, redirected: false, clone() { return this; }, body: "v-" + w.calls.length }; } });
  let installed;
  w.listeners.install({ waitUntil: (p) => { installed = p; } });
  await installed; // the install step stores the whole list once
  assert.equal(w.store.size, 23, "all 23 files of the list are stored at install time");
  const first = await w.ask(w.origin + "/js/app.js");
  assert.ok(first.body.startsWith("v-"));
  assert.ok(w.store.has(w.origin + "/js/app.js"));
  online = false;
  const offline = await w.ask(w.origin + "/js/app.js");
  assert.equal(offline, w.store.get(w.origin + "/js/app.js"), "offline: the stored copy");
  assert.equal(await w.ask(w.origin + "/js/views.js"), "stored:" + w.origin + "/js/views.js", "a file stored at install time");
});

test("an error answer or a redirect is never stored, and with nothing stored an offline request fails honestly", async () => {
  let reply = { ok: false, redirected: false, clone() { return this; }, status: 500 };
  const w = runWorker({ fetchImpl: async () => reply });
  await w.ask(w.origin + "/config.js");
  assert.notEqual(w.store.get(w.origin + "/config.js"), reply, "a 500 page must not replace the stored file");
  reply = { ok: true, redirected: true, clone() { return this; } };
  await w.ask(w.origin + "/config.js");
  assert.notEqual(w.store.get(w.origin + "/config.js"), reply, "a redirected answer cannot be used for a page load");
  const empty = runWorker({ fetchImpl: async () => { throw new TypeError("offline"); } });
  empty.store.clear();
  assert.equal(await empty.ask(empty.origin + "/js/app.js"), "network-error");
});

test("on activation the worker removes only its own old caches", async () => {
  const w = runWorker({ fetchImpl: async () => ({}) });
  let done;
  w.listeners.activate({ waitUntil: (p) => { done = p; } });
  await done;
  assert.deepEqual(w.calls, ["delete stressguard-shell-v0", "delete stressguard-shell-v2", "delete stressguard-shell-v3", "delete stressguard-shell-v4", "delete stressguard-shell-v5", "delete stressguard-shell-v6", "delete stressguard-shell-v7"]);
});

test("every file the worker stores exists, and every file the page needs to start is stored", () => {
  const list = [...sw.match(/const SHELL = \[([\s\S]*?)\];/)[1].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
  for (const f of list) if (f !== "./") assert.ok(exists(f), f + " is listed but missing");
  assert.ok(list.includes("./"), "the start page");
  assert.ok(!list.includes("index.html"), "index.html is stored as ./ (the host redirects /index.html, and a redirected page cannot be shown)");
  // what index.html loads from this site
  const needed = [...html.matchAll(/(?:src|href)="([^"#]+)"/g)].map((m) => m[1]).filter((u) => !/^(https?:)?\/\//.test(u) && !u.startsWith("icons/") && u !== "./");
  for (const f of needed) assert.ok(list.includes(f), f + " is loaded by the page but not stored by the worker");
  // every module imported by another module
  for (const f of fs.readdirSync(path.join(web, "js"))) {
    for (const m of read("js/" + f).matchAll(/from\s+"(\.{1,2}\/[^"]+)"/g)) {
      const target = path.posix.normalize(path.posix.join("js", m[1]));
      assert.ok(list.includes(target), `js/${f} imports ${target}, which the worker does not store`);
    }
  }
  assert.ok(list.includes("js/pwa.js") && list.includes("manifest.webmanifest"));
});

test("the worker file holds no address, no backend path, no storage of tokens and no code from text", () => {
  const src = code("sw.js");
  assert.doesNotMatch(src, /https?:\/\//);
  assert.doesNotMatch(src, /\/api\/|stressguard-api|authorization|token|sessionStorage|localStorage|indexedDB/i);
  assert.doesNotMatch(src, /\bimportScripts\b|\beval\s*\(|\bnew Function\b|\binnerHTML\b/);
  assert.match(src, /request\.method !== "GET"/);
  assert.match(src, /url\.origin !== self\.location\.origin/);
});

test("the install script touches only its own button, the worker and the browser's install events", () => {
  const src = code("js/pwa.js");
  assert.doesNotMatch(src, /fetch\(|sessionStorage|localStorage|XMLHttpRequest|innerHTML|\bconsole\./);
  assert.match(src, /serviceWorker\.register\("sw\.js"/);
  assert.match(src, /beforeinstallprompt/);
  assert.match(src, /appinstalled/);
});

test("the local test server sends the same headers as vercel.json: the page's strict policy everywhere, the worker's own policy only for sw.js", async () => {
  const free = await new Promise((resolve) => { const s = net.createServer(); s.listen(0, "127.0.0.1", () => { const { port } = s.address(); s.close(() => resolve(port)); }); });
  const child = spawn(process.execPath, [path.join(web, "scripts", "serve.mjs"), "--port", String(free)], { stdio: "ignore" });
  try {
    const get = async (p) => {
      for (let i = 0; i < 50; i++) {
        try { return await fetch(`http://127.0.0.1:${free}${p}`); } catch { await new Promise((r) => setTimeout(r, 100)); }
      }
      throw new Error("the local server did not start");
    };
    const rules = JSON.parse(read("vercel.json")).headers;
    const pageCsp = rules[0].headers.find((h) => h.key === "Content-Security-Policy").value;
    const workerCsp = rules.find((r) => r.source === "/sw.js").headers.find((h) => h.key === "Content-Security-Policy").value;
    assert.notEqual(pageCsp, workerCsp);
    for (const p of ["/", "/index.html", "/styles.css", "/manifest.webmanifest", "/icons/icon-192.png"]) {
      const res = await get(p);
      assert.equal(res.status, 200, p);
      assert.equal(res.headers.get("content-security-policy"), pageCsp, p + " must get the page's policy");
      assert.equal(res.headers.get("x-frame-options"), "DENY", p);
      assert.equal(res.headers.get("x-content-type-options"), "nosniff", p);
    }
    const sw = await get("/sw.js");
    assert.equal(sw.headers.get("content-security-policy"), workerCsp, "the worker file gets the worker's policy");
    assert.equal(sw.headers.get("x-frame-options"), "DENY", "the worker file also keeps the other headers");
    assert.match((await get("/manifest.webmanifest")).headers.get("content-type"), /application\/manifest\+json/);
    assert.match((await get("/icons/icon-512.png")).headers.get("content-type"), /image\/png/);
    assert.equal((await get("/test/pwa.test.mjs")).status, 404);
    assert.equal((await get("/scripts/serve.mjs")).status, 404);
  } finally {
    child.kill();
  }
});

test("the worker's own policy allows it to fetch its own site and nothing else, and the page's policy still does not allow its own site", () => {
  const rules = JSON.parse(read("vercel.json")).headers;
  const worker = rules.find((r) => r.source === "/sw.js").headers.find((h) => h.key === "Content-Security-Policy").value;
  const d = (csp, name) => (csp.split(";").map((x) => x.trim()).find((x) => x.startsWith(name + " ")) || "").split(/\s+/).slice(1);
  assert.deepEqual(d(worker, "default-src"), ["'none'"]);
  assert.deepEqual(d(worker, "connect-src"), ["'self'"]);
  assert.deepEqual(d(worker, "script-src"), [], "the worker loads no scripts through the policy");
  const page = rules[0].headers.find((h) => h.key === "Content-Security-Policy").value;
  assert.ok(!d(page, "connect-src").includes("'self'"), "the page itself may talk to the backend only");
  const names = rules.find((r) => r.source === "/sw.js").headers.map((h) => h.key);
  assert.ok(names.includes("Cache-Control"), "a new worker must be found at once");
});

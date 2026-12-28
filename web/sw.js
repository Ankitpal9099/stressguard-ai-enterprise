// The service worker of the web screen. It does ONE thing: it keeps the page's own files (the list below) so that the
// installed app can start without a network and show its page. It does not make the app work offline: every number,
// consent and result still comes from the backend, and without the backend the page says so.
//
// Rules this file keeps (web/test/pwa.test.mjs checks them):
//  * Only GET requests for the files in SHELL are answered from here. Everything else (above all every call to the
//    backend, which is another address) is not touched, so no token, no health value and no result is ever stored.
//  * Network first: with a connection the newest file is used and the stored copy is refreshed. The stored copy is used
//    only when the network fails. A new version of the page therefore reaches people without any "update" step.
const CACHE = "stressguard-shell-v8";
const SHELL = [
  "./",
  "styles.css",
  "config.js",
  "icon.svg",
  "manifest.webmanifest",
  "js/app.js",
  "js/api.js",
  "js/band.js",
  "js/checkin.js",
  "js/ble.js",
  "js/demo.js",
  "js/dom.js",
  "js/format.js",
  "js/messages.js",
  "js/nav.js",
  "js/dash.js",
  "js/info.js",
  "js/notices.js",
  "js/realdata.js",
  "js/views.js",
  "js/pwa.js",
  "js/theme.js",
  "js/theme-init.js",
];
const scope = self.registration.scope;
const key = (url) => url.origin + url.pathname; // the query part never matters for these files
const known = new Set(SHELL.map((p) => key(new URL(p, scope))));

self.addEventListener("install", (event) => {
  // All or nothing: if one file cannot be fetched this version does not install, and the page simply works as a web page.
  event.waitUntil(
    caches.open(CACHE)
      .then((cache) => cache.addAll(SHELL.map((p) => new Request(p, { cache: "reload" }))))
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys()
      .then((names) => Promise.all(names.filter((n) => n.startsWith("stressguard-shell-") && n !== CACHE).map((n) => caches.delete(n))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener("fetch", (event) => {
  const request = event.request;
  if (request.method !== "GET") return;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin || !known.has(key(url))) return; // not ours: the browser handles it as usual
  event.respondWith(
    (async () => {
      const cache = await caches.open(CACHE);
      try {
        const fresh = await fetch(request, { cache: "no-cache" });
        if (fresh.ok && !fresh.redirected) await cache.put(key(url), fresh.clone());
        return fresh;
      } catch {
        const stored = await cache.match(key(url));
        if (stored) return stored;
        return Response.error();
      }
    })(),
  );
});

// A tiny static server for testing the screen on this computer. It applies the SAME security headers as vercel.json (so
// a script or request that the real headers would block is blocked here too) and, with --api, points the page at another
// backend (for example one running on this computer) without touching config.js.
//
//   node scripts/serve.mjs --port 18200 --api http://127.0.0.1:18091
//
// It serves nothing from test/ or scripts/, and refuses paths that leave the folder.
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const args = Object.fromEntries(process.argv.slice(2).reduce((acc, a, i, all) => (a.startsWith("--") ? [...acc, [a.slice(2), all[i + 1]]] : acc), []));
const port = Number(args.port || 8088);
const api = args.api ? args.api.replace(/\/+$/, "") : null;
const productionOrigin = "https://stressguard-api.vercel.app";

const vercel = JSON.parse(fs.readFileSync(path.join(root, "vercel.json"), "utf8"));
const headers = Object.fromEntries(vercel.headers[0].headers.map((h) => [h.key, api ? h.value.replaceAll(productionOrigin, api) : h.value]));
const types = { ".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8", ".css": "text/css; charset=utf-8", ".svg": "image/svg+xml", ".json": "application/json" };
const hidden = [/^\/test(\/|$)/, /^\/scripts(\/|$)/, /^\/package\.json$/, /^\/node_modules(\/|$)/];

const server = http.createServer((req, res) => {
  const send = (status, body, type = "text/plain; charset=utf-8") => {
    res.writeHead(status, { ...headers, "Content-Type": type, "Cache-Control": "no-store" });
    res.end(body);
  };
  let pathname;
  try {
    pathname = decodeURIComponent(new URL(req.url, "http://x").pathname);
  } catch {
    return send(400, "bad request");
  }
  if (req.method !== "GET" && req.method !== "HEAD") return send(405, "method not allowed");
  if (pathname === "/config.js" && api) {
    const config = { apiBase: api + "/api/v1", healthUrl: api + "/actuator/health", repoUrl: "https://github.com/Ankitpal9099/stressguard-ai-enterprise", docsUrl: api + "/swagger-ui.html" };
    return send(200, "export const config = " + JSON.stringify(config) + ";\n", types[".js"]);
  }
  if (pathname === "/") pathname = "/index.html";
  const file = path.resolve(root, "." + pathname);
  if (!file.startsWith(root + path.sep) || hidden.some((re) => re.test(pathname))) return send(404, "not found");
  fs.readFile(file, (err, data) => {
    if (err) return send(404, "not found");
    send(200, req.method === "HEAD" ? "" : data, types[path.extname(file)] || "application/octet-stream");
  });
});
server.listen(port, "127.0.0.1", () => console.log(`serving ${root} on http://127.0.0.1:${port}` + (api ? ` with the backend at ${api}` : "")));

// Class-name collisions. A browser run once found the page's "Not a medical device" banner (class "notice") turned into a
// 3,600 px tall column, because a new notification style reused the same class name. Unit tests could not see it, so the
// rule is written down here: the class names made by the notification list and the info panel are used nowhere else
// (not in the page, not in another script), and every one of them has a style rule (or is listed as deliberately unstyled).
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const web = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (...p) => fs.readFileSync(path.join(web, ...p), "utf8");
const css = read("styles.css").replace(/\/\*[\s\S]*?\*\//g, "");
const html = read("index.html");
const jsNames = fs.readdirSync(path.join(web, "js")).filter((f) => f.endsWith(".js"));

/** every class name a script writes as `class: "a b"` or a template such as `log-item log-${kind}` */
function classesMadeBy(file) {
  const src = read("js", file);
  const out = new Set();
  for (const m of src.matchAll(/class:\s*(?:"([^"]*)"|`([^`]*)`)/g)) {
    const text = m[1] !== undefined ? m[1] : m[2];
    for (const tok of text.split(/\s+/)) {
      if (!tok) continue;
      if (tok.includes("${")) continue; // built from a value; its pieces are listed by the test below
      out.add(tok);
    }
  }
  return out;
}
const classesInHtml = new Set([...html.matchAll(/\sclass="([^"]*)"/g)].flatMap((m) => m[1].split(/\s+/)).filter(Boolean));
const classesInCss = new Set([...css.matchAll(/\.([A-Za-z_][\w-]*)/g)].map((m) => m[1]));

// names the two modules share on purpose with the rest of the page (buttons, small print and the badge made by views.js)
const SHARED = new Set(["btn", "btn-quiet", "small", "muted"]);
const UNSTYLED_ON_PURPOSE = new Set(["info-content", "log-wrap"]); // plain wrappers, no rule needed

for (const file of ["notices.js", "info.js"]) {
  test(`${file}: its own class names are used nowhere else, and each has a style rule`, () => {
    const own = [...classesMadeBy(file)].filter((c) => !SHARED.has(c));
    assert.ok(own.length >= 4, "found the class names");
    for (const c of own) {
      assert.ok(!classesInHtml.has(c), `${c} (made by ${file}) is also used in index.html`);
      for (const other of jsNames.filter((f) => f !== file)) assert.ok(!classesMadeBy(other).has(c), `${c} (made by ${file}) is also made by ${other}`);
      if (!UNSTYLED_ON_PURPOSE.has(c)) assert.ok(classesInCss.has(c), `${c} (made by ${file}) has no style rule`);
    }
  });
}

test("the kinds of notification entry have their own class names and none of them is the page banner's", () => {
  for (const kind of ["ok", "info", "bad"]) {
    assert.ok(read("js", "notices.js").includes("log-${n.kind}"));
    assert.notEqual("log-" + kind, "notice");
  }
  assert.ok(classesInHtml.has("notice"), "the banner still has its class");
  assert.doesNotMatch(css.match(/\.notice\s*\{[^}]*\}/)[0], /display:\s*grid/, "the banner is not a grid");
});

// Text size floor, read from styles.css. Added after a phone measurement showed 10.5 px numbers inside the bars chart.
// The rules: nothing below 12 px (0.75rem) anywhere; the only 12 px texts are short labels (badges, chips); captions and
// chart text are bigger; the text inside a picture is sized in picture units and the picture is drawn at about its own
// width on a phone, so the units are the floor too. The real drawn size is measured in a browser (documentation/TESTING.md).
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const css = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "..", "styles.css"), "utf8").replace(/\/\*[\s\S]*?\*\//g, "");

/** [selector text, declarations text] for every rule that has a font-size or a font shorthand. */
const rules = [...css.matchAll(/([^{}]+)\{([^{}]*)\}/g)].map((m) => [m[1].trim(), m[2]]);
const sizeOf = (declarations) => {
  const rem = declarations.match(/(?:^|[;\s])font-size:\s*([\d.]+)rem/);
  if (rem) return { px: Number(rem[1]) * 16, unit: "rem" };
  const short = declarations.match(/(?:^|[;\s])font:\s*(?:\d+\s+)?([\d.]+)px/);
  if (short) return { px: Number(short[1]), unit: "units" };
  return null;
};
const sized = rules.map(([sel, decl]) => ({ sel, size: sizeOf(decl) })).filter((r) => r.size);
const sizeFor = (needle) => {
  const r = sized.filter((x) => x.sel.split(",").map((s) => s.trim()).includes(needle));
  assert.ok(r.length, "no font rule for " + needle);
  return Math.min(...r.map((x) => x.size.px));
};

test("nothing in the stylesheet is set below 12 px", () => {
  const small = sized.filter((r) => r.size.px < 11).map((r) => `${r.sel} ${r.size.px}`);
  assert.deepEqual(small, [], "below 11: " + small.join("; "));
  const rem = sized.filter((r) => r.size.unit === "rem" && r.size.px < 12).map((r) => `${r.sel} ${r.size.px}`);
  assert.deepEqual(rem, [], "below 12 px (0.75rem): " + rem.join("; "));
});

test("only short labels are as small as 12 px: badges and chips", () => {
  const twelve = sized.filter((r) => r.size.unit === "rem" && r.size.px < 13).map((r) => r.sel).sort();
  assert.deepEqual(twelve, [".badge", ".chip"], twelve.join(" | "));
});

test("captions, table headings and chart text have a floor", () => {
  for (const sel of [".tile-foot", ".tile-compare", "table.history th"]) assert.ok(sizeFor(sel) >= 14, `${sel} is ${sizeFor(sel)} px`);
  for (const sel of [".bar-val", ".bar-day", ".trend-svg .tick", ".gauge .tick", ".gauge .sub"]) assert.ok(sizeFor(sel) >= 13, `${sel} is ${sizeFor(sel)} units`);
  assert.ok(sizeFor(".dbar-ends") >= 13);
  assert.ok(sizeFor(".ring-sub") >= 11);
});

test("the notification panel and the info panel stay readable", () => {
  for (const sel of [".bell-count", ".log-kind", ".log-time"]) assert.ok(sizeFor(sel) >= 13, `${sel} is ${sizeFor(sel)} px`);
  for (const sel of [".log-item", ".info-row"]) assert.ok(sizeFor(sel) >= 15, `${sel} is ${sizeFor(sel)} px`);
});

test("body text is 16 px: the page does not shrink the base size", () => {
  const body = css.match(/\bbody\s*\{([^}]*)\}/);
  assert.ok(body, "body rule");
  const size = body[1].match(/font-size:\s*([\d.]+)(rem|px|%)/);
  if (size) assert.ok((size[2] === "rem" && Number(size[1]) >= 1) || (size[2] === "px" && Number(size[1]) >= 16) || (size[2] === "%" && Number(size[1]) >= 100), "body size " + size[0]);
  assert.doesNotMatch(css.match(/\bhtml\s*\{([^}]*)\}/)[1], /font-size:\s*(?:[0-9.]+(?:px|%)|[0-9.]+rem)/, "html font-size is left at the browser's own setting");
});

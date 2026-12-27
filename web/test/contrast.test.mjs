import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const css = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "..", "styles.css"), "utf8");
const vars = Object.fromEntries([...css.matchAll(/--([a-z-]+):\s*(#[0-9a-fA-F]{6})\s*;/g)].map((m) => [m[1], m[2]]));
const lum = (hex) => {
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
export const ratio = (a, b) => {
  const [hi, lo] = [lum(a), lum(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
};
const c = (name) => (name.startsWith("#") ? name : vars[name]);

// [text colour, background, what it is]. WCAG 2.2 AA: 4.5 for normal text.
const TEXT = [
  ["ink", "paper", "body text"], ["ink", "card", "text on cards"], ["ink-soft", "paper", "soft text"], ["ink-soft", "card", "soft text on cards"],
  ["muted", "paper", "small grey text"], ["muted", "card", "small grey text on cards"], ["brand", "paper", "links"], ["brand", "card", "links on cards"],
  ["brand-ink", "brand", "primary button"], ["brand-ink", "#0f4f4c", "primary button, hover"], ["danger-ink", "danger", "delete button"],
  ["danger-ink", "#8c2515", "delete button, hover"], ["ink", "brand-soft", "notice bar"], ["ink", "moderate-soft", "honest box"],
  ["low-ink", "low-soft", "level Low and success boxes"], ["moderate-ink", "moderate-soft", "level Moderate and test badge"],
  ["high-ink", "high-soft", "level High and error boxes"], ["demo-ink", "demo-soft", "demo badge"], ["real-ink", "real-soft", "real badge"],
  ["#4b3a78", "#efeaf6", "typed-in badge"], ["ink-soft", "#ece8de", "locked chip and neutral badge"], ["ink-soft", "#ebe6da", "footer text"],
  ["ink", "#ebe6da", "footer heading"], ["muted", "#fbfaf6", "grey text in boxes"], ["ink-soft", "#fbfaf6", "text in boxes"],
  ["brand-ink", "muted", "locked step number"], ["brand-ink", "low-ink", "finished step number"], ["ink", "#f0ede5", "button, hover"],
  ["#ffffff", "ink", "skip link"], ["ink-soft", "#ffffff", "inactive tab"],
  ["moderate-ink", "#fbefcf", "to do chip"], ["muted", "#ece8de", "scale labels on bars"],
];

// Parts of the picture and borders of controls: WCAG 1.4.11 asks for 3:1.
const SHAPES = [
  ["low", "card", "gauge: low band"], ["moderate", "card", "gauge: moderate band"], ["high", "card", "gauge: high band"],
  ["line-strong", "card", "border of fields and buttons"], ["brand", "card", "chart line, bars"], ["focus", "card", "focus ring"], ["focus", "paper", "focus ring on the page"],
  ["ink", "card", "gauge needle"],
];

test("the colours of the style sheet could be read", () => {
  for (const name of ["paper", "card", "ink", "brand", "low", "moderate", "high", "line-strong", "focus"]) assert.match(vars[name] || "", /^#[0-9a-f]{6}$/i, name);
});

for (const [fg, bg, what] of TEXT) {
  test(`text contrast >= 4.5: ${what} (${fg} on ${bg})`, () => {
    const r = ratio(c(fg), c(bg));
    assert.ok(r >= 4.5, `${what}: ${fg} ${c(fg)} on ${bg} ${c(bg)} is ${r.toFixed(2)}`);
  });
}

for (const [fg, bg, what] of SHAPES) {
  test(`shape contrast >= 3: ${what} (${fg} on ${bg})`, () => {
    const r = ratio(c(fg), c(bg));
    assert.ok(r >= 3, `${what}: ${fg} ${c(fg)} on ${bg} ${c(bg)} is ${r.toFixed(2)}`);
  });
}

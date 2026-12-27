// Contrast of every colour pair the page uses, in BOTH themes (WCAG 2.2: 4.5:1 for normal text, 3:1 for parts of a
// picture and for the borders of controls). The colours are read from the token blocks of styles.css, so a change to a
// colour that breaks a pair fails here. This also guards the design system: every colour is a token, both themes define the
// same tokens, and the light theme is written twice (device setting and manual choice) and must stay identical.
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const css = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "..", "styles.css"), "utf8");

/** The text between the braces that follow the first occurrence of `needle`. */
function blockAfter(source, needle) {
  const at = source.indexOf(needle);
  assert.ok(at >= 0, "block not found: " + needle);
  const open = source.indexOf("{", at);
  let depth = 0;
  for (let i = open; i < source.length; i += 1) {
    if (source[i] === "{") depth += 1;
    if (source[i] === "}") { depth -= 1; if (depth === 0) return { text: source.slice(open + 1, i), start: at, end: i + 1 }; }
  }
  throw new Error("unclosed block: " + needle);
}

const SELECTORS = {
  shared: ":root {",
  dark: ':root, :root[data-theme="dark"] {',
  lightDevice: ':root:not([data-theme="dark"]) {',
  lightChosen: ':root[data-theme="light"] {',
};
const blocks = Object.fromEntries(Object.entries(SELECTORS).map(([k, needle]) => [k, blockAfter(css, needle)]));
const tokens = (text) => Object.fromEntries([...text.matchAll(/--([a-z0-9-]+):\s*(#[0-9a-fA-F]{6})\s*;/g)].map((m) => [m[1], m[2].toLowerCase()]));
const THEMES = { dark: tokens(blocks.dark.text), light: tokens(blocks.lightChosen.text) };

const lum = (hex) => {
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
export const ratio = (a, b) => {
  const [hi, lo] = [lum(a), lum(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
};

// [text token, background token, where it is used]. 4.5 needed.
const TEXT = [
  ["text", "bg", "page text"], ["text", "surface", "text on cards, header, footer"], ["text", "surface-2", "text on nested panels, dialog, hovered buttons"], ["text", "field", "typed text in a field"],
  ["text-2", "bg", "soft text on the page"], ["text-2", "surface", "soft text on cards"], ["text-2", "surface-2", "soft text on nested panels, locked chip, neutral badge"],
  ["text-2", "accent-soft", "soft text in a selected option"],
  ["accent-text", "bg", "links on the page"], ["accent-text", "surface", "links and quiet buttons on cards"], ["accent-text", "surface-2", "quiet button, hovered"], ["accent-text", "accent-soft", "typed-in badge, links in the notice bar"],
  ["accent-hover", "bg", "link, hovered, on the page"], ["accent-hover", "surface", "link, hovered, on cards"],
  ["accent2-text", "surface", "AI colour as text on cards"], ["accent2-text", "surface-2", "AI colour as text on nested panels"], ["accent2-text", "accent2-soft", "made-up data badge"],
  ["ok-text", "surface", "success text on cards"], ["ok-text", "ok-soft", "level Low, finished chip, real badge, success box"],
  ["warn-text", "surface", "warning text on cards"], ["warn-text", "warn-soft", "level Moderate, to-do chip, test badge"],
  ["err-text", "surface", "error text on cards"], ["err-text", "surface-2", "error text on nested panels"], ["err-text", "err-soft", "level High, error box"],
  ["text", "accent-soft", "notice bar, information box"], ["text", "warn-soft", "honest box"], ["text", "accent2-soft", "text on the AI tint"],
  ["on-accent", "accent", "primary button, selected tab, step number"], ["on-accent", "accent-hover", "primary button, hovered"], ["on-accent", "ok-text", "finished step number"],
  ["on-danger", "danger", "delete button"], ["on-danger", "danger-hover", "delete button, hovered"],
  ["bg", "text", "skip link (page colour on the text colour)"],
];

// [shape token, background token, where it is used]. 3 needed.
const SHAPES = [
  ["border", "bg", "border of controls on the page"], ["border", "surface", "border of fields and buttons on cards"], ["border", "surface-2", "border of controls on nested panels"], ["border", "field", "border of a field"],
  ["accent", "surface", "chart line, progress bar, points"], ["accent", "surface-2", "progress and meter bars on their track"],
  ["accent2", "surface", "AI colour in a picture"],
  ["ok", "surface", "gauge: low band"], ["warn", "surface", "gauge: moderate band"], ["err", "surface", "gauge: high band"],
  ["ok", "surface-2", "difference bar: below usual"], ["err", "surface-2", "difference bar: above usual"], ["err", "field", "border of a field with an error"],
  ["text", "surface", "gauge needle"], ["text-2", "surface-2", "difference bar: middle mark"],
  ["accent", "accent-soft", "marker of the current screen in the menu"], ["text-2", "surface", "menu icons"],
  ["focus", "bg", "focus ring on the page"], ["focus", "surface", "focus ring on cards"], ["focus", "surface-2", "focus ring on nested panels and in the dialog"], ["focus", "accent-soft", "focus ring in the notice bar"],
];

test("the colour blocks could be read", () => {
  for (const [theme, t] of Object.entries(THEMES)) {
    for (const name of ["bg", "surface", "surface-2", "field", "text", "text-2", "border", "accent", "accent-text", "on-accent", "ok", "warn", "err", "danger", "focus"]) assert.match(t[name] || "", /^#[0-9a-f]{6}$/, `${theme} ${name}`);
  }
});

for (const theme of Object.keys(THEMES)) {
  const t = THEMES[theme];
  for (const [fg, bg, what] of TEXT) {
    test(`${theme}: text contrast >= 4.5: ${what} (${fg} on ${bg})`, () => {
      const r = ratio(t[fg], t[bg]);
      assert.ok(r >= 4.5, `${what}: ${fg} ${t[fg]} on ${bg} ${t[bg]} is ${r.toFixed(2)}`);
    });
  }
  for (const [fg, bg, what] of SHAPES) {
    test(`${theme}: shape contrast >= 3: ${what} (${fg} on ${bg})`, () => {
      const r = ratio(t[fg], t[bg]);
      assert.ok(r >= 3, `${what}: ${fg} ${t[fg]} on ${bg} ${t[bg]} is ${r.toFixed(2)}`);
    });
  }
}

test("the dark theme is the asked-for palette", () => {
  const t = THEMES.dark;
  assert.deepEqual(
    [t.bg, t.surface, t["surface-2"], t.accent, t.accent2, t.text, t["text-2"], t.divider, t.ok, t.warn, t.err],
    ["#0b0f17", "#121a27", "#182334", "#42d6c5", "#8b83f6", "#f4f7fb", "#a0aec0", "#263347", "#36c98f", "#f5b84c", "#f16c7a"],
  );
});

test("both themes define the same tokens", () => {
  const names = (text) => [...text.matchAll(/--([a-z0-9-]+):/g)].map((m) => m[1]).sort();
  assert.deepEqual(names(blocks.lightChosen.text), names(blocks.dark.text));
  assert.deepEqual(names(blocks.lightDevice.text), names(blocks.lightChosen.text));
});

test("the light theme is written twice (device setting, manual choice) and the two copies are identical", () => {
  const norm = (text) => text.replace(/\s+/g, " ").trim();
  assert.equal(norm(blocks.lightDevice.text), norm(blocks.lightChosen.text));
});

test("the colour scheme of the browser's own controls follows the theme", () => {
  assert.match(blocks.dark.text, /color-scheme:\s*dark/);
  assert.match(blocks.lightChosen.text, /color-scheme:\s*light/);
});

test("every colour is a token: no colour literal outside the three token blocks", () => {
  let rest = css;
  for (const b of [blocks.lightDevice, blocks.lightChosen, blocks.dark]) rest = rest.slice(0, rest.indexOf(b.text)) + rest.slice(rest.indexOf(b.text) + b.text.length);
  rest = rest.replace(/\/\*[\s\S]*?\*\//g, "");
  assert.doesNotMatch(rest, /#[0-9a-fA-F]{3,8}\b/, "a hex colour is used outside the tokens");
  assert.doesNotMatch(rest, /\brgba?\(|\bhsla?\(/, "rgb or hsl is used outside the tokens");
});

test("spacing, radius and heights come from the scale", () => {
  assert.match(blocks.shared.text, /--s-1:\s*0\.25rem/);
  assert.match(blocks.shared.text, /--btn-h:\s*2\.75rem/);
  const spacing = [...blocks.shared.text.matchAll(/--s-(\d+):\s*([\d.]+)rem/g)].map((m) => [Number(m[1]), Number(m[2])]);
  for (const [n, rem] of spacing) assert.equal(rem, n * 0.25, `--s-${n} is ${n} steps of 4 px`);
});

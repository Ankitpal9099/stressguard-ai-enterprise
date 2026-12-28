// "Real data only": what the page shows by default.
//
// Real data is what a person's own band measured (MEASURED) and what the person typed in (USER_ENTERED). Made-up demo data
// (SIMULATED) is invented by this page for trying it out. By default the page shows, counts, charts and analyses only real
// data. Made-up data is not deleted and not hidden from the person's rights (export and erasure still include it): it is only
// left out of every view until the person asks for it on the Devices and data screen. The choice lives in memory only: it is
// gone after a reload and after sign-out, so the safe default comes back by itself.
//
// Everything in this file is pure (values in, elements out), so it can be tested without a browser or a network.

import { h } from "./dom.js";
import { formatDateTime } from "./format.js";
import { basisBadge } from "./views.js";

export const REAL_BASES = Object.freeze(["MEASURED", "USER_ENTERED"]);

/** True for what a band measured or a person typed in; false for made-up data (and for anything unknown). */
export function isRealBasis(basis) {
  return REAL_BASES.includes(basis);
}

const n = (x) => (Number.isFinite(x) ? x : 0);

/** How many real summaries are stored (counts: { SIMULATED, MEASURED, USER_ENTERED }, any of them may be null while loading). */
export function realCount(counts) {
  const c = counts || {};
  return n(c.MEASURED) + n(c.USER_ENTERED);
}

/** How many summaries the page may count: every kind when made-up data is shown, only the real ones otherwise. */
export function totalShown(counts, showDemo) {
  return showDemo ? realCount(counts) + n((counts || {}).SIMULATED) : realCount(counts);
}

/** The kind of data the analysis and the charts use. Without made-up data on screen it can only be MEASURED. */
export function chosenBasis(basis, showDemo) {
  return showDemo ? basis : "MEASURED";
}

/** Saved results that may be shown (each has dataBasis). Made-up ones (and mixed ones) are left out unless showDemo. */
export function keepShown(results, showDemo) {
  const list = Array.isArray(results) ? results : [];
  return showDemo ? list : list.filter((r) => r && isRealBasis(r.dataBasis));
}

/** One page of a list that was fetched whole, in the shape the server's pages have. The page number is kept inside the list. */
export function pageOf(items, page, size) {
  const list = Array.isArray(items) ? items : [];
  const totalPages = Math.ceil(list.length / size);
  const p = Math.min(Math.max(0, Number.isInteger(page) ? page : 0), Math.max(0, totalPages - 1));
  return { items: list.slice(p * size, p * size + size), page: p, size, totalItems: list.length, totalPages };
}

function plural(count, one, many) {
  return `${count} ${count === 1 ? one : many}`;
}

/**
 * The line that says what is left out. It is null when nothing is: no clutter, and nothing to explain.
 * @param summaries how many made-up summaries are stored
 * @param results   how many saved results made from made-up data were left out of the list that was looked at
 * @param unchecked how many older saved results were not looked at at all (the server sends at most 100 at a time)
 * @param linkToDevices true on screens that are not the Devices and data screen: add the way to the switch
 */
export function hiddenNote({ summaries = 0, results = 0, unchecked = 0, linkToDevices = true } = {}) {
  const parts = [];
  if (n(summaries) > 0) parts.push(plural(n(summaries), "made-up summary", "made-up summaries"));
  if (n(results) > 0) parts.push(plural(n(results), "saved result made from demo data", "saved results made from demo data"));
  if (!parts.length && !n(unchecked)) return null;
  const hidden = parts.length ? `Made-up demo data is hidden: ${parts.join(" and ")}. It is not deleted.` : "";
  const older = n(unchecked) > 0 ? ` Only your newest 100 saved results were looked at; ${plural(n(unchecked), "older one was", "older ones were")} not checked.` : "";
  return h("p", { class: "hint", "data-real-note": "true" },
    h("strong", null, "Real data only. "), hidden + older,
    linkToDevices && parts.length ? [" ", h("a", { href: "#/devices" }, "Show it on Devices and data")] : null);
}

/** The box on the Devices and data screen while made-up data is hidden (the default). */
export function realDataView({ counts, newest, onShowDemo }) {
  const c = counts || {};
  const nw = newest || {};
  const facts = h("dl", { class: "facts" },
    REAL_BASES.map((src) => [
      h("dt", null, basisBadge(src)),
      h("dd", null, c[src] == null ? "..." : `${c[src]} summaries${c[src] > 0 && nw[src] ? ", newest " + formatDateTime(nw[src]) : ""}`),
    ]));
  const hidden = n(c.SIMULATED);
  return h("section", { class: "demo", "aria-labelledby": "real-h" },
    h("h3", { id: "real-h" }, "Real data only"),
    h("p", { class: "small muted" }, "This page shows only real data: readings from your own band and values you typed in. Nothing made up is drawn, counted or analysed while this is on. Your stored data so far:"),
    facts,
    hidden > 0
      ? h("p", { class: "hint" }, `${plural(hidden, "made-up demo summary is", "made-up demo summaries are")} stored in your account but hidden. They are not deleted; erasing your account removes them.`)
      : null,
    h("button", { type: "button", class: "btn", id: "show-demo", onClick: onShowDemo }, "Show made-up demo data too"),
    h("p", { class: "hint" }, "Demo data is invented on this page for trying it out. It says nothing about real people, it stays labelled SIMULATED and it is never mixed with your real data."));
}

/** The button that takes made-up data off the screen again (drawn at the top of the demo box). */
export function backToRealView({ onHide }) {
  return h("div", { class: "row-actions" },
    h("button", { type: "button", class: "btn", id: "hide-demo", onClick: onHide }, "Back to real data only"));
}

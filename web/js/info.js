// The info panel (right-hand column on wide screens, a fold-out under the screen on narrow ones). It explains the screen you
// are on and shows where your own data stands RIGHT NOW. Every number is read from what the page already loaded from the
// server; while something has not loaded yet it says "Loading..." and never a guess. Nothing here calls the network.

import { h } from "./dom.js";
import { basisBadge } from "./views.js";
import { formatDateTime } from "./format.js";

/** What each screen is for, in the words of what the code really does. */
export const ABOUT = Object.freeze({
  home: {
    title: "About Home",
    text: "The overview draws only what is stored for you, nothing is filled in. The ring and the bars show your saved results. The signal cards show your stored summaries. Only real data is drawn unless you switched made-up demo data on (Devices and data); the two kinds are never mixed.",
  },
  devices: {
    title: "About Devices and data",
    text: "Your numbers come from your own Bluetooth heart-rate band (Chrome on Android or a computer). Made-up demo data stays hidden unless you switch it on here. A band gives heart rate and, when the beats are clean, heart-rate variability. It cannot give breathing, skin temperature or skin conductance, and no watch is connected.",
  },
  history: {
    title: "About History",
    text: "Every analysis you saved, newest first. Opening one shows it again exactly as it was stored. Deleting removes saved results only: your stored summaries and your consents stay.",
  },
  checkin: {
    title: "About the sleep and mood check-in",
    text: "One short note for each day: the hours you slept, how well you slept and your mood, exactly as you type them in (labelled USER_ENTERED). Nothing measures them, they are not a diagnosis and the stress analysis does not use them. Saving needs its own consent. Saving a day again replaces that day. You can delete any day, and erasing your account deletes all of them.",
  },
  account: {
    title: "About Privacy and account",
    text: "Three separate consents (two for the stress analysis, one for the sleep and mood notes), all off at the start; you can turn each off again any time. You can download everything stored about you, or erase your account and all your data. The security log (it holds no name, e-mail or reading) and the hosting provider's own backups are not erased by this page.",
  },
});

export const SCALE_TEXT = "Low 0 to 33 · Moderate 33 to 66 · High 66 to 100";

const LOADING = "Loading...";

function count(n) {
  return Number.isFinite(n) ? String(n) : LOADING;
}

function row(label, value) {
  return h("div", { class: "info-row" }, h("dt", null, label), h("dd", null, value));
}

function onOff(flag) {
  return flag ? "On" : "Off";
}

/** The newest stored summary of any kind, or null. `newest` maps a kind to an ISO time or null. */
export function newestOverall(newest) {
  let best = null;
  for (const v of Object.values(newest || {})) {
    if (typeof v !== "string") continue;
    const t = Date.parse(v);
    if (Number.isFinite(t) && (best === null || t > best.t)) best = { t, iso: v };
  }
  return best ? best.iso : null;
}

/**
 * @param route     "home" | "devices" | "history" | "account"
 * @param consents  { storing, analysing } or null while not loaded
 * @param counts    { SIMULATED, MEASURED, USER_ENTERED } numbers or null while not loaded
 * @param newest    { SIMULATED, MEASURED, USER_ENTERED } ISO times or null
 * @param basis     the kind the analysis uses
 * @param history   the loaded page of saved results ({ totalItems }) or null
 * @param checkinDays how many of the last 28 days have a sleep and mood note, or null while not loaded
 * @param showDemo  false while made-up data is hidden (the default of the page): its count is shown as hidden
 */
export function infoView({ route, consents, counts, newest, basis, history, checkinDays, showDemo = true }) {
  const about = ABOUT[route] || ABOUT.home;
  const c = counts || {};
  const real = Number.isFinite(c.MEASURED) && Number.isFinite(c.USER_ENTERED) ? c.MEASURED + c.USER_ENTERED : null;
  const newestIso = newestOverall(newest);
  return h("div", { class: "info-content" },
    h("section", { class: "info-block" },
      h("h3", null, about.title),
      h("p", null, about.text)),
    h("section", { class: "info-block" },
      h("h3", null, "Your data right now"),
      h("dl", { class: "info-list" },
        row("Keep my summaries (consent)", consents ? onOff(consents.storing) : LOADING),
        row("Analyse and keep result (consent)", consents ? onOff(consents.analysing) : LOADING),
        row("Sleep and mood notes (consent)", consents ? onOff(consents.checkin) : LOADING),
        row("Made-up summaries", showDemo ? count(c.SIMULATED) : (Number.isFinite(c.SIMULATED) ? `${c.SIMULATED} (hidden)` : LOADING)),
        row("Real readings and typed values", real === null ? LOADING : String(real)),
        row("Newest stored summary", newestIso ? formatDateTime(newestIso) : (Number.isFinite(c.SIMULATED) ? (showDemo ? "None stored" : "No real summary stored") : LOADING)),
        row("Saved results", history && Number.isFinite(history.totalItems) ? String(history.totalItems) : LOADING),
        row("Days with a sleep or mood note (last 28)", Number.isFinite(checkinDays) ? String(checkinDays) : LOADING),
        row("The analysis uses", basisBadge(basis)))),
    h("section", { class: "info-block" },
      h("h3", null, "How to read the number"),
      h("p", null, "The index runs from 0 to 100. It compares your signals with your own usual resting state, not with other people."),
      h("p", { class: "small muted" }, SCALE_TEXT)),
    h("section", { class: "info-block" },
      h("h3", null, "What this is not"),
      h("p", { class: "small" }, "Not a medical device and not a diagnosis. The calculation is a fixed formula, not a trained model, and its accuracy on people has not been measured. Never use it for decisions about work, pay or discipline.")));
}

// StressGuard web screen: the logic that connects the page to the backend. All state that matters (consents, stored data,
// saved results) is read from the server; the page remembers only what it needs to draw itself.

import { config } from "../config.js";
import { createApi } from "./api.js";
import { append, clear, replace } from "./dom.js";
import { formatBytes, formatDay, formatIndex, levelInfo } from "./format.js";
import { dashView, greeting } from "./dash.js";
import { infoView } from "./info.js";
import { backToRealView, chosenBasis, hiddenNote, isRealBasis, keepShown, pageOf, realCount, realDataView, totalShown } from "./realdata.js";
import { addDays, checkinFormView, checkinGridView, checkinIntroView, checkinLockedView, dayAllowed, entryWords, GRID_DAYS, gridDays, isDay, localDay, readCheckin } from "./checkin.js";
import { bellCount, bellLabel, createNotices, noticesView } from "./notices.js";
import { describeError, reasonText } from "./messages.js";
import { initThemeButton } from "./theme.js";
import { createRouter, initNavToggle, ROUTES } from "./nav.js";
import { buildDemoRecords, chunk, randomSeed, SCENARIOS } from "./demo.js";
import { Collector } from "./band.js";
import { BandConnection, bluetoothAvailable, describeBandError } from "./ble.js";
import {
  alertBox, analyseNextLink, analyseView, pathView, bandStatsView, bandView, chip, consentTitle, consentView, CONSENT_ORDER, dataView, emptyResult, ERASE_WORD, eraseView, erasureSummary, errorBox,
  exportView, historyView, insufficientView, resultView, skeleton, storedView, waiting,
} from "./views.js";

const DEMO_DEVICE = "Browser demo (made up)";
const BAND_DEVICE = "My heart-rate band";
const CLOCK_HINT = "Also check that the date, time and time zone of this device are right: demo readings are stamped with them.";
const $ = (id) => document.getElementById(id);

const api = createApi({
  apiBase: config.apiBase,
  healthUrl: config.healthUrl,
  storage: window.sessionStorage,
  onSessionEnded: () => showSignedOut("Your session has ended. Please sign in again."),
  // The light at the top always shows what the last call found out, not only what the first check found.
  onReachability: (ok) => setServer(ok ? "ok" : "bad", ok ? "Server ready" : "Server not reachable right now"),
});

const state = {
  user: null,
  consents: null, // { items, currentPolicyVersion }
  counts: { SIMULATED: null, MEASURED: null, USER_ENTERED: null },
  newest: {},
  history: null,
  historyPage: 0,
  scenario: "above",
  basis: "MEASURED", // the kind of data the analysis and the charts use; "SIMULATED" only while made-up data is switched on
  showDemo: false, // made-up demo data is hidden until the person switches it on (memory only: a reload or a sign-out hides it again)
  hidden: { results: 0, unchecked: 0 }, // saved results left out of the lists while made-up data is hidden
  realResults: [], // the saved results (newest first) that may be shown while made-up data is hidden
  busy: { consent: null, data: false, analyse: false, delete: false },
  progress: null,
  dataMessage: null,
  historyMessage: null,
  hasResult: false,
  band: { phase: "idle", detail: null, message: null, ack: false },
  account: { exporting: false, exportMessage: null, eraseOpen: false },
  steps: { consent: "todo", data: "locked", analyse: "locked" }, // the same words the three chips show; the Home screen's path reads them
  dash: freshDash(), // what the overview on the Home screen draws: stored summaries of the chosen basis, saved results
  checkin: freshCheckin(), // the daily sleep and mood notes
};

/**
 * byDay: day -> note, for the days loaded so far (the last 28, plus older days that were looked up one by one);
 * looked: older days that were asked for (so that "no note" is known to be true, not just not loaded).
 */
function freshCheckin() {
  return { byDay: new Map(), looked: new Set(), loaded: false, error: null, day: null, checking: null, busy: false, message: null, consentMessage: null };
}

/** items: stored summaries (newest first) of `basis`; results: saved results (oldest first); null while loading. */
function freshDash() {
  return { items: null, basis: null, results: null, errSeries: null, errRecent: null };
}

let router = null; // the screen switcher (js/nav.js), made in start()
const notices = createNotices(); // real events of this visit, in memory only (js/notices.js)
let serverKind = null;

// ------------------------------------------------------------------------------------------------ the server light

function setServer(kind, text) {
  const dot = document.querySelector("#server-status .dot");
  const label = $("server-status-text");
  if (dot.className === "dot dot-" + kind && label.textContent === text) return; // a status region must not repeat itself
  dot.className = "dot dot-" + kind;
  label.textContent = text;
  const before = serverKind;
  serverKind = kind;
  if (kind === "bad" && before !== "bad") note("bad", "The server cannot be reached right now", "Check your connection. After a pause the server can need up to 30 seconds to wake up.");
  if (kind === "ok" && before === "bad") note("ok", "The server answers again", "");
  // the start-up splash shows the same real answer
  $("splash-server").textContent = text;
  $("splash-server-spin").hidden = kind !== "wait";
}

function showSplash() {
  $("splash").hidden = false;
}

function hideSplash() {
  $("splash").hidden = true;
}

async function checkServer() {
  setServer("wait", "Checking the server...");
  const slow = setTimeout(() => setServer("wait", "Waking the server up (after a pause this takes up to 30 s)..."), 4000);
  try {
    await api.health(70000);
    setServer("ok", "Server ready");
  } catch {
    setServer("bad", "Server not reachable right now");
  } finally {
    clearTimeout(slow);
  }
}

// ------------------------------------------------------------------------------------------------ signed out / in

function showSignedOut(message) {
  teardownBand();
  Object.assign(state, { user: null, consents: null, history: null, historyPage: 0, hasResult: false, progress: null, dataMessage: null, historyMessage: null });
  Object.assign(state, { showDemo: false, basis: "MEASURED", hidden: { results: 0, unchecked: 0 }, realResults: [] }); // the next person starts with real data only
  state.dash = freshDash();
  state.checkin = freshCheckin();
  for (const id of ["checkin-intro", "checkin-locked", "checkin-body", "checkin-grid-body"]) replace($(id)); // the notes of the last person must not stay in the page
  replace($("dash-body"));
  // what was stored for the last person (counts, saved results, the result card) must not stay in the page, hidden or not
  for (const id of ["path-body", "band-body", "data-body", "analyse-body", "history-body", "result-body", "consent-body"]) replace($(id));
  $("dash-greet").textContent = ""; // the name of the last person must not stay in the page
  replace($("info-body")); // the counts of the last person must not stay in the page
  closeBell();
  notices.clear(); // the events of the last visit must not stay for the next person
  replace($("bell-body"));
  state.counts = { SIMULATED: null, MEASURED: null, USER_ENTERED: null };
  state.newest = {};
  state.account = { exporting: false, exportMessage: null, eraseOpen: false };
  // the erase form holds a typed password: it must not stay in the page for the next person
  replace($("erase-body"));
  replace($("export-body"));
  $("signed-in").hidden = true;
  $("who").hidden = true;
  hideSplash();
  if (router) router.setSignedIn(false);
  $("signed-out").hidden = false;
  replace($("login-msg"), message ? alertBox("info", message, "") : "");
  replace($("register-msg"));
  // Nothing the last person typed may stay behind for the next person on a shared computer.
  for (const id of ["login-email", "login-password", "reg-name", "reg-email", "reg-password"]) $(id).value = "";
  $("reg-ack").checked = false;
}

function setBusy(button, on, text) {
  button.disabled = on;
  if (on) {
    button.dataset.label = button.textContent;
    clear(button);
    append(button, [Object.assign(document.createElement("span"), { className: "spinner" }), text]);
  } else if (button.dataset.label) {
    button.textContent = button.dataset.label;
  }
}

async function enterApp(user) {
  state.user = user;
  Object.assign(state, { showDemo: false, basis: "MEASURED", hidden: { results: 0, unchecked: 0 }, realResults: [] });
  $("signed-out").hidden = true;
  $("signed-in").hidden = false;
  hideSplash();
  router.setSignedIn(true);
  $("who").hidden = false;
  $("who-name").textContent = user.displayName || user.email;
  replace($("result-body"), emptyResult());
  replace($("path-body"), waiting("Loading your page..."), skeleton());
  state.dash = freshDash();
  renderDash();
  notices.clear(); // a visit starts with an empty list
  state.checkin = freshCheckin();
  state.checkin.day = localDay();
  renderCheckin();
  renderInfo();
  replace($("consent-body"), waiting("Loading your page..."), skeleton());
  replace($("data-body"), "");
  replace($("band-body"), "");
  replace($("analyse-body"), "");
  replace($("history-body"), waiting("Loading..."), skeleton());
  renderAccount();
  $("main").focus();
  await Promise.all([loadConsents(), loadCounts(), loadHistory(0), loadCheckins()]);
}

// ------------------------------------------------------------------------------------------------ loading

async function loadConsents() {
  try {
    state.consents = await api.consents();
  } catch (e) {
    replace($("consent-body"), errorBox(e));
    return;
  }
  renderSteps();
  renderCheckin();
}

async function loadCounts() {
  const sources = ["SIMULATED", "MEASURED", "USER_ENTERED"];
  try {
    const pages = await Promise.all(sources.map((source) => api.summaries({ source, size: 1 })));
    sources.forEach((s, i) => {
      state.counts[s] = pages[i].totalItems;
      state.newest[s] = pages[i].items[0] ? pages[i].items[0].recordedAt : null;
    });
    if (!state.showDemo) state.basis = "MEASURED";
    else if (!state.counts[state.basis] && realCount(state.counts) > 0) state.basis = "MEASURED";
  } catch (e) {
    replace($("data-body"), errorBox(e));
    return;
  }
  renderSteps();
  await loadSeries();
}

async function loadHistory(page) {
  const demo = state.showDemo;
  try {
    if (demo) {
      const got = await api.predictions({ page, size: 5 });
      if (demo !== state.showDemo) return; // the choice changed while this was loading: the newer load draws
      state.history = got;
      state.historyPage = page;
      state.hidden = { results: 0, unchecked: 0 };
    } else {
      // The server cannot filter by data kind, so the newest 100 are filtered here and paged here. The rest is counted, not looked at.
      const all = await api.predictions({ page: 0, size: 100 });
      if (demo !== state.showDemo) return;
      const real = keepShown(all.items, false);
      state.realResults = real;
      state.hidden = { results: all.items.length - real.length, unchecked: Math.max(0, all.totalItems - all.items.length) };
      state.history = pageOf(real, page, 5);
      state.historyPage = state.history.page;
    }
  } catch (e) {
    replace($("history-body"), errorBox(e));
    return;
  }
  renderHistory();
  if (page === 0) await loadRecent();
}

/** The newest stored summaries of the chosen basis, for the signal cards of the overview. */
async function loadSeries() {
  const basis = chosenBasis(state.basis, state.showDemo);
  try {
    const page = await api.summaries({ source: basis, size: 100 });
    if (basis !== chosenBasis(state.basis, state.showDemo)) return; // a newer choice is loading and will draw
    state.dash.items = page.items;
    state.dash.basis = basis;
    state.dash.errSeries = null;
  } catch (e) {
    state.dash.errSeries = errorBox(e);
  }
  renderDash();
}

/** The newest saved results, for the ring and the bars of the overview (the API sends them newest first). */
async function loadRecent() {
  const demo = state.showDemo;
  try {
    if (demo) {
      const page = await api.predictions({ page: 0, size: 10 });
      if (demo !== state.showDemo) return;
      state.dash.results = page.items.slice().reverse();
    } else {
      state.dash.results = state.realResults.slice(0, 10).reverse(); // already loaded (and filtered) by loadHistory
    }
    state.dash.errRecent = null;
  } catch (e) {
    state.dash.errRecent = errorBox(e);
  }
  renderDash();
}

function renderDash() {
  if (!state.user) return; // a late answer after sign-out must not draw the last person's data into the page again
  const d = state.dash;
  $("dash-greet").textContent = state.user ? greeting(state.user.displayName || "") : "";
  const failed = d.errSeries || d.errRecent;
  if (failed) {
    replace($("dash-body"), failed);
    return;
  }
  if (d.items === null || d.results === null) {
    replace($("dash-body"), waiting("Loading your overview..."), skeleton());
    return;
  }
  const total = totalShown(state.counts, state.showDemo);
  replace($("dash-body"), dashView({
    results: d.results, items: d.items, basis: d.basis || chosenBasis(state.basis, state.showDemo), total, note: hiddenInfo(), choice: state.showDemo,
  }));
}

// ------------------------------------------------------------------------------------------------ rendering the steps

function consentState() {
  const items = state.consents ? state.consents.items : [];
  const on = (p) => items.some((i) => i.purpose === p && i.granted);
  return { storing: on("BIOMETRIC_PROCESSING"), analysing: on("STRESS_ANALYSIS"), checkin: on("WELLNESS_CHECKIN") };
}

function setStep(id, chipId, status) {
  state.steps[id.replace("step-", "")] = status;
  const step = $(id);
  step.classList.toggle("is-done", status === "done");
  step.classList.toggle("is-locked", status === "locked");
  const el = $(chipId);
  el.className = "chip chip-" + (status === "done" ? "done" : status === "locked" ? "locked" : "todo");
  el.textContent = status === "done" ? "Done" : status === "locked" ? "Locked" : "To do";
}

/** The line that says what is left out while made-up data is hidden (null when nothing is, and while made-up data is shown). */
function hiddenInfo() {
  if (state.showDemo) return null;
  return hiddenNote({ summaries: state.counts.SIMULATED || 0, results: state.hidden.results, unchecked: state.hidden.unchecked });
}

function renderSteps() {
  if (!state.user) return; // a late answer after sign-out must not draw the last person's data into the page again
  const c = consentState();
  const total = totalShown(state.counts, state.showDemo);

  if (state.consents) {
    replace($("consent-body"), consentView({
      items: state.consents.items, policy: state.consents.currentPolicyVersion, busyPurpose: state.busy.consent, onToggle: changeConsent,
    }));
  }
  setStep("step-consent", "consent-chip", c.storing && c.analysing ? "done" : "todo");
  if (!bandRunning()) renderBand();

  replace($("data-body"), state.showDemo
    ? dataView({
      counts: state.counts, newest: state.newest, canCreate: c.storing, scenario: state.scenario, busy: state.busy.data, progress: state.progress,
      message: state.dataMessage, onScenario: (k) => { state.scenario = k; }, onCreate: createDemo,
      backNode: backToRealView({ onHide: () => setShowDemo(false) }),
    })
    : realDataView({ counts: state.counts, newest: state.newest, onShowDemo: () => setShowDemo(true) }));
  setStep("step-data", "data-chip", !c.storing ? "locked" : total > 0 ? "done" : "todo");

  replace($("analyse-body"), analyseView({
    counts: state.counts, canRun: c.storing && c.analysing && total > 0, basis: chosenBasis(state.basis, state.showDemo), busy: state.busy.analyse,
    onBasis: (b) => { if (!state.showDemo && b !== "MEASURED") return; state.basis = b; loadSeries(); }, onRun: runAnalysis, showDemo: state.showDemo,
  }));
  setStep("step-analyse", "analyse-chip", !(c.storing && c.analysing && total > 0) ? "locked" : state.hasResult || (state.history && state.history.totalItems > 0) ? "done" : "todo");
  renderPath(total);
  renderDash();
  renderInfo();
}

/** The Home screen's path: the three steps with their real status and a link to the screen where each is done. */
function renderPath(total) {
  const st = state.steps;
  const loaded = state.consents !== null && state.counts.SIMULATED !== null;
  replace($("path-body"), pathView([
    { no: 1, title: "Consent", status: st.consent, href: "#/account", linkText: "Privacy and account",
      text: !loaded ? "Checking..." : st.consent === "done" ? "Both consents are on." : "Turn on both consents to use the other steps." },
    { no: 2, title: "Data", status: st.data, href: "#/devices", linkText: "Devices and data",
      text: !loaded ? "Checking what is stored..." : st.data === "locked" ? "Waits for the first consent."
        : state.showDemo ? (total > 0 ? `${total} summaries stored.` : "Nothing stored yet. Connect your band or make demo data.")
          : (total > 0 ? `${total} real summaries stored.` : "No real data stored yet. Connect your band on Devices and data.") },
    { no: 3, title: "Analyse", status: st.analyse, href: null, linkText: "",
      text: !loaded ? "Checking..." : st.analyse === "locked" ? "Needs both consents and some stored data." : st.analyse === "done" ? "You have a result below and in History." : "Ready: press Analyse my data below." },
  ]));
}

function renderHistory() {
  if (!state.user) return; // a late answer after sign-out must not draw the last person's data into the page again
  replace($("history-body"), state.historyMessage || "", historyView({
    page: state.history, deleting: state.busy.delete, onOpen: openStored, onPage: (p) => loadHistory(p), onDelete: askDelete, note: hiddenInfo(),
  }));
  renderInfo();
}

// ------------------------------------------------------------------------------------------------ info panel and notifications

/** The info panel: what the screen is for, and where your own data stands, read from what was loaded. */
function renderInfo(route) {
  if (!state.user) return; // a late answer after sign-out must not draw the last person's data into the page again
  replace($("info-body"), infoView({
    route: route || (router && router.current()) || "home",
    consents: state.consents ? consentState() : null,
    counts: state.counts, newest: shownNewest(), basis: chosenBasis(state.basis, state.showDemo), history: state.history, showDemo: state.showDemo,
    checkinDays: state.checkin.loaded ? gridDays(localDay()).filter((d) => state.checkin.byDay.has(d)).length : null,
  }));
}

/** The newest stored summary of each kind that may be shown: made-up data is left out while it is hidden. */
function shownNewest() {
  if (state.showDemo) return state.newest;
  const { SIMULATED, ...real } = state.newest;
  return real;
}

/** One real event for the notification list. Nothing is listed while nobody is signed in. */
function note(kind, title, text) {
  if (state.user) notices.add(kind, title, text);
}

function renderBell() {
  const n = notices.unread();
  $("bell-label").textContent = bellLabel(n);
  const badge = $("bell-count");
  badge.textContent = bellCount(n);
  badge.hidden = n === 0;
  if (!$("bell-panel").hidden) {
    replace($("bell-body"), noticesView(notices.list(), { onClear: () => { notices.clear(); $("bell-h").focus(); } }));
  }
}

function openBell() {
  $("bell-panel").hidden = false;
  $("bell").setAttribute("aria-expanded", "true");
  notices.markRead();
  renderBell();
  $("bell-h").focus();
}

function closeBell({ focusBell = false } = {}) {
  if ($("bell-panel").hidden) return;
  $("bell-panel").hidden = true;
  $("bell").setAttribute("aria-expanded", "false");
  if (focusBell) $("bell").focus();
}

// ------------------------------------------------------------------------------------------------ the band (real readings)

let connection = null;
let collector = null;
let tickTimer = null;
let storedSoFar = 0;

function bandRunning() {
  return ["choosing", "connecting", "live", "reconnecting"].includes(state.band.phase);
}

function renderBand() {
  replace($("band-body"), bandView({
    supported: bluetoothAvailable(), canConnect: consentState().storing, phase: state.band.phase, detail: state.band.detail,
    message: state.band.message, ack: state.band.ack, onConnect: connectBand, onStop: stopBand,
    onAck: (checked) => { state.band.ack = checked; renderBand(); const box = $("band-ack"); if (box) box.focus(); },
  }));
  renderBandStats();
}

function renderBandStats() {
  const box = $("band-stats");
  if (!box || !collector) return;
  replace(box, bandStatsView({ stats: collector.stats, wake: connection ? connection.wake : "unsupported", phase: state.band.phase }));
}

function onBandState(phase, detail) {
  state.band.phase = phase;
  state.band.detail = detail;
  if (phase === "lost") {
    state.band.message = alertBox("bad", "The band connection was lost", "The band could not be reached again after several tries. What was finished is being sent.", { role: "alert" });
    note("bad", "The band connection was lost", "The band could not be reached again after several tries.");
    finishBand();
  }
  renderBand();
}

function onCollectorChange(stats) {
  renderBandStats();
  if (stats.stored > storedSoFar) {
    const first = !state.counts.MEASURED;
    state.counts.MEASURED = (state.counts.MEASURED || 0) + (stats.stored - storedSoFar);
    state.newest.MEASURED = stats.lastStoredAt;
    storedSoFar = stats.stored;
    if (first) renderSteps(); // the analysis step can now offer the real readings
  }
  if (stats.halted && bandRunning()) stopBand();
}

async function ensureBandDevice() {
  const list = await api.devices({ size: 100 });
  const found = list.items.find((d) => d.deviceType === "BLE_HEART_RATE_BAND" && d.status === "ACTIVE" && d.name === BAND_DEVICE);
  return found || (await api.createDevice(BAND_DEVICE, "BLE_HEART_RATE_BAND"));
}

async function connectBand() {
  state.band.message = null;
  storedSoFar = 0;
  collector = null;
  connection = new BandConnection({
    bluetooth: navigator.bluetooth, wakeLock: navigator.wakeLock || null, doc: document,
    onSample: (sample) => { if (collector) collector.addSample(sample); },
    onState: onBandState,
  });
  // requestDevice has to run inside the tap, so the band is chosen first and the device record is made afterwards.
  try {
    await connection.connect();
  } catch (e) {
    const d = describeBandError(e);
    state.band.message = alertBox("info", d.title, d.text, { role: "alert" });
    note("info", d.title, "");
    connection = null;
    renderBand();
    return;
  }
  try {
    const device = await ensureBandDevice();
    collector = new Collector({ send: (records) => api.sendSummaries(records), deviceId: device.id, onChange: onCollectorChange });
    tickTimer = setInterval(() => collector.tick(), 5000);
    renderBandStats();
    note("ok", "Band connected", "One summary is made and sent for each finished minute.");
  } catch (e) {
    state.band.message = errorBox(e);
    note("bad", "The band could not be set up", describeError(e).title);
    await connection.disconnect();
    connection = null;
    state.band.phase = "idle";
    renderBand();
  }
}

/** Ends a session: no more readings, finished minutes get one last try, the numbers are read again from the server. */
async function finishBand() {
  if (tickTimer) clearInterval(tickTimer);
  tickTimer = null;
  const c = collector;
  if (c) {
    await c.stop();
    note(c.stats.stored > 0 ? "ok" : "info", "Band session ended", `${c.stats.stored} finished minute${c.stats.stored === 1 ? "" : "s"} stored.`);
    if (c.stats.pending > 0) {
      note("bad", `${c.stats.pending} finished minute${c.stats.pending === 1 ? "" : "s"} could not be sent`, "They were not stored.");
      state.band.message = alertBox("bad", `${c.stats.pending} finished minute${c.stats.pending === 1 ? "" : "s"} could not be sent`, "The server could not be reached or refused them. They were not stored.", { role: "alert" });
    }
    c.queue.length = 0;
    c.stats.pending = 0;
  }
  await loadCounts();
  renderBand();
  renderSteps();
}

async function stopBand() {
  if (connection) await connection.disconnect();
  await finishBand();
}

/** Signing out: nothing is sent any more and nothing stays behind. */
function teardownBand() {
  if (tickTimer) clearInterval(tickTimer);
  tickTimer = null;
  if (connection) {
    connection.onState = () => {};
    connection.disconnect();
  }
  connection = null;
  collector = null;
  storedSoFar = 0;
  state.band = { phase: "idle", detail: null, message: null, ack: false };
}

// ------------------------------------------------------------------------------------------------ actions

/** `input` is the switch on the Privacy and account screen, or null when the consent is changed from another button. Resolves to true when it was saved. */
async function changeConsent(purpose, granted, input) {
  state.busy.consent = purpose;
  if (input) input.disabled = true;
  try {
    await api.setConsent(purpose, granted, state.consents.currentPolicyVersion);
  } catch (e) {
    if (input) input.checked = !granted;
    state.busy.consent = null;
    note("bad", "A consent could not be saved", describeError(e).title);
    if (e && e.code === "POLICY_VERSION_MISMATCH") await loadConsents();
    replace($("consent-body"), errorBox(e), $("consent-body").firstChild);
    state.checkin.consentMessage = errorBox(e);
    renderCheckin();
    return false;
  }
  state.busy.consent = null;
  state.checkin.consentMessage = null;
  note("ok", granted ? "Consent turned on" : "Consent turned off", consentTitle(purpose));
  await loadConsents();
  const again = input ? $("consent-" + purpose.toLowerCase()) : null;
  if (again) again.focus();
  return true;
}

async function ensureDemoDevice() {
  const list = await api.devices({ size: 100 });
  const found = list.items.find((d) => d.deviceType === "SIMULATOR" && d.status === "ACTIVE" && d.name === DEMO_DEVICE);
  return found || (await api.createDevice(DEMO_DEVICE, "SIMULATOR"));
}

async function createDemo() {
  if (!state.showDemo || state.busy.data) return; // made-up data can only be made while it is switched on
  state.busy.data = true;
  state.progress = { percent: 2 };
  state.dataMessage = null;
  renderSteps();
  try {
    const device = await ensureDemoDevice();
    const { records } = buildDemoRecords({
      now: new Date(), seed: randomSeed(), tension: SCENARIOS[state.scenario].tension, deviceId: device.id,
    });
    const batches = chunk(records);
    let accepted = 0;
    let duplicates = 0;
    for (let i = 0; i < batches.length; i += 1) {
      state.progress = { percent: Math.round(((i + 0.5) / batches.length) * 100) };
      renderSteps();
      const res = await api.sendSummaries(batches[i]);
      accepted += res.accepted;
      duplicates += res.duplicates;
    }
    const made = alertBox("ok", `Added ${accepted} made-up summaries.`,
      duplicates ? `${duplicates} were already stored from earlier today and were left as they were.` : "They are labelled SIMULATED and stored on a demo device.", { role: "status" });
    const c = consentState();
    state.dataMessage = [made, c.storing && c.analysing ? analyseNextLink() : null]; // the analysis is on the Home screen
    if (state.showDemo) state.basis = "SIMULATED"; // made-up data may have been switched off while it was being made
    note("ok", `Added ${accepted} made-up summaries`, "They are labelled SIMULATED and kept on a demo device.");
  } catch (e) {
    state.dataMessage = errorBox(e, { clockHint: CLOCK_HINT });
    note("bad", "Demo data could not be added", describeError(e).title);
  }
  state.busy.data = false;
  state.progress = null;
  await loadCounts();
  renderSteps();
  const next = document.querySelector("#data-body .next-link a");
  if (next) next.focus();
}

function showResult(node) {
  replace($("result-body"), node);
  const heading = $("result-h");
  heading.tabIndex = -1;
  heading.focus();
}

async function runAnalysis() {
  state.busy.analyse = true;
  renderSteps();
  $("result-card").setAttribute("aria-busy", "true");
  replace($("result-body"), waiting("Analysing your data...", "The first request after a pause can take up to 30 seconds while the servers wake up."), skeleton());
  try {
    const resp = await api.analyse(chosenBasis(state.basis, state.showDemo));
    state.busy.analyse = false;
    if (resp.status === "OK" && resp.prediction && !state.showDemo && !isRealBasis(resp.prediction.dataBasis)) {
      // made-up data was switched off while this ran: the result is saved, but it is not drawn while made-up data is hidden
      state.hasResult = false;
      showResult(emptyResult());
      note("info", "A result from demo data was saved", "It stays hidden while only real data is shown.");
      await loadHistory(0);
    } else if (resp.status === "OK" && resp.prediction) {
      state.hasResult = true;
      showResult(resultView(resp));
      note("ok", "Analysis saved", `Index ${formatIndex(resp.prediction.stressIndex)}, level ${levelInfo(resp.prediction.level).label}.`);
      await loadHistory(0);
    } else {
      showResult(insufficientView(resp, state.showDemo));
      const first = Array.isArray(resp.reasons) && resp.reasons[0] ? reasonText(resp.reasons[0].code, state.showDemo) : "";
      note("info", "Not enough data for an analysis", first);
    }
  } catch (e) {
    state.busy.analyse = false;
    showResult(errorBox(e));
    note("bad", "The analysis failed", describeError(e).title);
  }
  $("result-card").setAttribute("aria-busy", "false");
  renderSteps();
}

/** Switches made-up demo data on or off. Off is the default; it only changes what the page shows, nothing is deleted or stored. */
function setShowDemo(on) {
  if (state.showDemo === on) return;
  state.showDemo = on;
  state.dataMessage = null;
  if (on) {
    state.basis = realCount(state.counts) === 0 && (state.counts.SIMULATED || 0) > 0 ? "SIMULATED" : "MEASURED";
    note("info", "Made-up demo data is shown", "It is labelled SIMULATED and is never mixed with your real data.");
  } else {
    state.basis = "MEASURED";
    state.hasResult = false; // a result that was made from demo data must not stay on the Home screen
    replace($("result-body"), emptyResult());
    note("info", "Real data only", "Made-up demo data is hidden again. It is not deleted.");
  }
  state.dash.items = null; // the Home overview shows "loading" until the new data is there
  state.dash.results = null;
  renderSteps();
  loadSeries();
  loadHistory(0);
  const next = $(on ? "hide-demo" : "show-demo");
  if (next) next.focus();
}

function openStored(p) {
  router.go("home"); // the result card is on the Home screen
  showResult(storedView(p));
}

/** The one question dialog of the page. Resolves to true when the person pressed the red button, false for anything else (also Escape). */
function askConfirm({ title, text, keep, ok }) {
  return new Promise((resolve) => {
    const dlg = $("confirm");
    $("confirm-h").textContent = title;
    $("confirm-text").textContent = text;
    $("confirm-cancel").textContent = keep;
    $("confirm-ok").textContent = ok;
    const onClose = () => {
      dlg.removeEventListener("close", onClose);
      resolve(dlg.returnValue === "ok");
    };
    dlg.returnValue = "";
    dlg.addEventListener("close", onClose);
    dlg.showModal();
    $("confirm-cancel").focus();
  });
}

async function askDelete() {
  const total = state.history ? state.history.totalItems : 0;
  const notShown = state.showDemo ? 0 : state.hidden.results + state.hidden.unchecked; // the delete takes every saved result, also the ones that are not listed
  const count = notShown > 0
    ? `all your saved results: ${total} shown here and ${notShown} more that are not shown (made from demo data, or older than the newest 100)`
    : `${total} saved result${total === 1 ? "" : "s"}`;
  const yes = await askConfirm({
    title: "Delete all your saved results?",
    text: `This permanently deletes ${count}. It cannot be undone. Your stored summaries and your consents are not touched.`,
    keep: "Keep them", ok: "Delete them",
  });
  if (yes) await doDelete();
  else $("delete-all") && $("delete-all").focus();
}

async function doDelete() {
  state.busy.delete = true;
  renderHistory();
  try {
    const res = await api.deletePredictions();
    state.historyMessage = alertBox("ok", `Deleted ${res.deleted} saved result${res.deleted === 1 ? "" : "s"}.`, "", { role: "status" });
    state.hasResult = false;
    replace($("result-body"), emptyResult());
    note("ok", `Deleted ${res.deleted} saved result${res.deleted === 1 ? "" : "s"}`, "Your stored summaries and consents were not touched.");
  } catch (e) {
    state.historyMessage = errorBox(e);
    note("bad", "Saved results could not be deleted", describeError(e).title);
  }
  state.busy.delete = false;
  await loadHistory(0);
  state.historyMessage = null;
  renderSteps();
}

// ------------------------------------------------------------------------------------------------ sleep and mood check-in

/** The notes of the last 28 days. Reading needs no consent, so this works while saving is switched off. */
async function loadCheckins() {
  const today = localDay();
  try {
    const page = await api.checkins({ from: addDays(today, -(GRID_DAYS - 1)), to: today, size: 100 });
    for (const e of page.items) state.checkin.byDay.set(e.day, e);
    state.checkin.loaded = true;
    state.checkin.error = null;
  } catch (e) {
    state.checkin.error = e;
  }
  renderCheckin();
  renderInfo();
}

/** The note of a day, or null. For a day older than the grid it is only known after that day was looked up. */
function noteOf(day) {
  return state.checkin.byDay.get(day) || null;
}

function renderCheckin() {
  if (!state.user) return; // a late answer after sign-out must not draw the last person's data into the page again
  const c = state.checkin;
  const today = localDay();
  replace($("checkin-intro"), checkinIntroView());
  if (c.error) {
    replace($("checkin-locked"));
    replace($("checkin-body"), errorBox(c.error));
    replace($("checkin-grid-body"), errorBox(c.error));
    return;
  }
  if (!state.consents || !c.loaded) {
    replace($("checkin-locked"));
    replace($("checkin-body"), waiting("Loading your notes..."), skeleton());
    replace($("checkin-grid-body"), waiting("Loading your notes..."), skeleton());
    return;
  }
  const can = consentState().checkin;
  const day = c.day && isDay(c.day) ? c.day : today;
  replace($("checkin-locked"), can ? "" : checkinLockedView({ busy: state.busy.consent === "WELLNESS_CHECKIN", message: c.consentMessage, onTurnOn: turnOnCheckin }));
  replace($("checkin-body"), c.checking
    ? waiting("Looking for a note on this day...")
    : checkinFormView({ day, today, entry: noteOf(day), canSave: can, busy: c.busy, message: c.message, onDayChange: pickDay, onSave: saveCheckin, onDelete: askDeleteDay }));
  replace($("checkin-grid-body"), checkinGridView({ today, byDay: c.byDay, selected: day, onPick: pickDay }));
}

async function turnOnCheckin() {
  const ok = await changeConsent("WELLNESS_CHECKIN", true, null);
  if (ok && $("checkin-hours")) $("checkin-hours").focus();
}

/** A day was chosen, in the date field or in the grid. An older day is looked up first. */
async function pickDay(day) {
  const c = state.checkin;
  const today = localDay();
  c.message = null;
  if (!dayAllowed(day, today)) {
    c.message = alertBox("bad", "That day cannot be used", "Choose a day from the last 366 days, up to today.", { role: "alert" });
    renderCheckin();
    return;
  }
  c.day = day;
  const oldest = addDays(today, -(GRID_DAYS - 1));
  if (day < oldest && !c.looked.has(day)) {
    c.checking = day;
    renderCheckin();
    try {
      const page = await api.checkins({ from: day, to: day, size: 1 });
      if (page.items[0]) c.byDay.set(day, page.items[0]);
      c.looked.add(day);
    } catch (e) {
      if (c.day === day) c.message = errorBox(e);
    }
    c.checking = null;
    if (c.day !== day) return; // another day was chosen in the meantime; its own call draws the screen
  }
  renderCheckin();
  const field = $("checkin-day");
  if (field) field.focus();
}

async function saveCheckin(event) {
  event.preventDefault();
  const c = state.checkin;
  if (c.busy || c.checking) return;
  const msg = $("checkin-msg");
  if (!consentState().checkin || !$("checkin-save")) {
    // The form is greyed out and has no save button while the consent is off. A submit that was forced by hand (or by a script)
    // changes nothing and says so; it must not start a save that has no button to show it.
    replace(msg, alertBox("bad", "Saving is switched off", "This screen needs its own consent. Turn it on above, then try again."));
    return;
  }
  const day = c.day || localDay();
  const read = readCheckin({ hours: $("checkin-hours").value, quality: $("checkin-quality").value, mood: $("checkin-mood").value });
  for (const id of ["checkin-hours", "checkin-quality", "checkin-mood"]) $(id).removeAttribute("aria-invalid");
  if (!read.ok) {
    $("checkin-" + read.field).setAttribute("aria-invalid", "true");
    replace(msg, alertBox("bad", "Nothing was saved", read.message));
    $("checkin-" + read.field).focus();
    return;
  }
  replace(msg);
  c.busy = true;
  setBusy($("checkin-save"), true, "Saving...");
  try {
    const { checkin, created } = await api.saveCheckin(day, read.request);
    c.byDay.set(day, checkin);
    c.message = alertBox("ok", created ? "Day saved" : "Day replaced", `${formatDay(day)}: ${entryWords(checkin)}`, { role: "status" });
    note("ok", created ? "Sleep and mood note saved" : "Sleep and mood note replaced", `${formatDay(day)}: ${entryWords(checkin)}`);
  } catch (e) {
    c.message = errorBox(e);
    note("bad", "A sleep and mood note could not be saved", describeError(e).title);
    if (e && e.code === "CONSENT_REQUIRED") await loadConsents(); // the consent was turned off elsewhere: the screen must say so
  }
  c.busy = false;
  renderCheckin();
  renderInfo();
  if ($("checkin-save")) $("checkin-save").focus();
}

async function askDeleteDay() {
  const c = state.checkin;
  const day = c.day;
  if (!day || !noteOf(day) || c.busy) return;
  const yes = await askConfirm({
    title: "Delete this day?",
    text: `This permanently deletes your note for ${formatDay(day)}. It cannot be undone. Your other days and your consents are not touched.`,
    keep: "Keep it", ok: "Delete this day",
  });
  if (!yes) {
    if ($("checkin-delete")) $("checkin-delete").focus();
    return;
  }
  c.busy = true;
  renderCheckin();
  try {
    await api.deleteCheckin(day);
    c.byDay.delete(day);
    c.message = alertBox("ok", "Day deleted", formatDay(day) + ".", { role: "status" });
    note("ok", "Sleep and mood note deleted", formatDay(day));
  } catch (e) {
    c.message = errorBox(e);
    note("bad", "A sleep and mood note could not be deleted", describeError(e).title);
    if (e && e.status === 404) c.byDay.delete(day); // it is gone already: the screen must not keep showing it
  }
  c.busy = false;
  renderCheckin();
  renderInfo();
  if ($("checkin-day")) $("checkin-day").focus();
}

// ------------------------------------------------------------------------------------------------ your account and data

function renderAccount() {
  renderExport();
  renderErase();
}

function renderExport() {
  replace($("export-body"), exportView({ busy: state.account.exporting, message: state.account.exportMessage, onExport: downloadMyData }));
}

function renderErase() {
  replace($("erase-body"), eraseView({
    open: state.account.eraseOpen, bandOn: bandRunning(),
    onOpen: () => { state.account.eraseOpen = true; renderErase(); $("erase-password").focus(); },
    onCancel: () => { state.account.eraseOpen = false; renderErase(); $("erase-open").focus(); },
    onSubmit: onEraseSubmit,
  }));
}

/** Hands the downloaded file to the browser's own "save" without any page change. */
function saveBlob(blob, filename) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.rel = "noopener";
  link.hidden = true;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 30000);
}

async function downloadMyData() {
  if (state.account.exporting) return;
  state.account.exporting = true;
  state.account.exportMessage = null;
  renderExport();
  try {
    const { blob, filename } = await api.exportData();
    saveBlob(blob, filename);
    state.account.exportMessage = alertBox("ok", "Your file is ready",
      `${filename} (${formatBytes(blob.size)}) was handed to your browser. Look in your downloads. Keep it somewhere safe: it is not encrypted.`, { role: "status" });
    note("ok", "Your data file was handed to your browser", `${filename} (${formatBytes(blob.size)}). It is not encrypted.`);
  } catch (e) {
    state.account.exportMessage = errorBox(e);
    note("bad", "Your data file could not be downloaded", describeError(e).title);
  }
  state.account.exporting = false;
  renderExport();
  const again = $("export-btn");
  if (again) again.focus();
}

async function onEraseSubmit(e) {
  e.preventDefault();
  const password = $("erase-password");
  const word = $("erase-word");
  const msg = $("erase-msg");
  const button = $("erase-submit");
  replace(msg);
  setInvalid(password, !password.value);
  setInvalid(word, word.value !== ERASE_WORD);
  if (!password.value) {
    replace(msg, alertBox("bad", "Please enter your password.", ""));
    password.focus();
    return;
  }
  if (word.value !== ERASE_WORD) {
    replace(msg, alertBox("bad", `Please type the word ${ERASE_WORD} in capital letters.`, ""));
    word.focus();
    return;
  }
  setBusy(button, true, "Erasing...");
  // nothing more is sent from the band while the account is being erased
  const bandWasOn = bandRunning();
  teardownBand();
  if (bandWasOn) renderBand();
  try {
    const result = await api.eraseAccount({ password: password.value, confirmation: word.value });
    api.forgetSession();
    showErased(result);
    return;
  } catch (err) {
    replace(msg, errorBox(err), bandWasOn ? alertBox("info", "Your band was disconnected.", "Connect it again on the Devices and data screen if you want to keep using it.") : null);
  }
  setBusy(button, false);
  password.value = "";
  password.focus();
}

/** After an erasure: back to the start page, with an honest account of what was removed and what was not. */
function showErased(result) {
  showSignedOut();
  toggleAuth("login"); // the message below lives in the sign-in form: it must be the one on show, not the sign-up form
  const removed = result && result.removed ? result.removed : {};
  const kept = result && Array.isArray(result.stillKept) ? result.stillKept : [];
  replace($("login-msg"), alertBox("ok", "Your account was erased.", erasureSummary(removed), {
    role: "status", fields: kept.filter((t) => typeof t === "string").map((message) => ({ field: "", message })),
  }));
  $("main").focus();
}

// ------------------------------------------------------------------------------------------------ the sign-in forms

function toggleAuth(which) {
  const login = which === "login";
  $("login-form").hidden = !login;
  $("register-form").hidden = login;
  $("show-login").setAttribute("aria-pressed", String(login));
  $("show-register").setAttribute("aria-pressed", String(!login));
}

function setInvalid(input, bad) {
  if (bad) input.setAttribute("aria-invalid", "true");
  else input.removeAttribute("aria-invalid");
}

async function onLogin(e) {
  e.preventDefault();
  const email = $("login-email");
  const password = $("login-password");
  const msg = $("login-msg");
  replace(msg);
  setInvalid(email, !email.value.trim());
  setInvalid(password, !password.value);
  if (!email.value.trim() || !password.value) {
    replace(msg, alertBox("bad", "Please fill in both fields.", ""));
    (!email.value.trim() ? email : password).focus();
    return;
  }
  const btn = $("login-btn");
  setBusy(btn, true, "Signing in...");
  try {
    const user = await api.login({ email: email.value.trim(), password: password.value });
    password.value = "";
    await enterApp(user);
  } catch (err) {
    replace(msg, errorBox(err, { signingIn: true }));
  }
  setBusy(btn, false);
}

async function onRegister(e) {
  e.preventDefault();
  const name = $("reg-name");
  const email = $("reg-email");
  const password = $("reg-password");
  const ack = $("reg-ack");
  const msg = $("register-msg");
  replace(msg);
  const problems = [];
  if (!name.value.trim()) problems.push([name, "Please enter a name (a made-up one is fine)."]);
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email.value.trim())) problems.push([email, "Please enter an e-mail address (a made-up one is fine)."]);
  if (password.value.length < 12) problems.push([password, "The password needs at least 12 characters."]);
  if (!ack.checked) problems.push([ack, "Please confirm that you understand this is a test copy."]);
  [name, email, password, ack].forEach((i) => setInvalid(i, problems.some(([el]) => el === i)));
  if (problems.length) {
    replace(msg, alertBox("bad", "Please check the form.", "", { fields: problems.map(([, text]) => ({ field: "", message: text })) }));
    problems[0][0].focus();
    return;
  }
  const btn = $("register-btn");
  setBusy(btn, true, "Creating your account...");
  try {
    const user = await api.register({ displayName: name.value.trim(), email: email.value.trim(), password: password.value });
    password.value = "";
    await enterApp(user);
  } catch (err) {
    replace(msg, errorBox(err));
  }
  setBusy(btn, false);
}

// ------------------------------------------------------------------------------------------------ start

async function start() {
  initThemeButton({ button: $("theme-btn"), label: $("theme-label"), live: $("theme-live") });
  const panels = {};
  const links = {};
  for (const route of ROUTES) {
    panels[route.id] = $("panel-" + route.id);
    links[route.id] = $("nav-" + route.id);
  }
  router = createRouter({ doc: document, win: window, shell: $("shell"), nav: $("nav"), panels, links, suffix: "StressGuard (test copy)", baseTitle: document.title, onChange: (id) => renderInfo(id) });
  initNavToggle({ shell: $("shell"), button: $("nav-toggle"), text: $("nav-toggle-text"), wide: window.matchMedia("(min-width: 1100px)").matches });
  // the bell: a list of real events of this visit; Escape or a click elsewhere closes it
  notices.subscribe(() => {
    if (!$("bell-panel").hidden) notices.markRead();
    renderBell();
  });
  $("bell").addEventListener("click", () => ($("bell-panel").hidden ? openBell() : closeBell({ focusBell: true })));
  $("bell-close").addEventListener("click", () => closeBell({ focusBell: true }));
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && !$("bell-panel").hidden) closeBell({ focusBell: true });
  });
  document.addEventListener("click", (e) => {
    if (!$("bell-panel").hidden && !$("bell-panel").contains(e.target) && !$("bell").contains(e.target)) closeBell();
  });
  // the info panel: always open on a wide screen, a fold-out under the screen on a narrow one
  const wideInfo = window.matchMedia("(min-width: 84rem)");
  const syncInfo = () => { if (wideInfo.matches) $("info-details").open = true; };
  wideInfo.addEventListener("change", syncInfo);
  $("info-details").addEventListener("toggle", syncInfo);
  syncInfo();
  $("repo-link").href = config.repoUrl;
  $("docs-link").href = config.docsUrl;
  $("show-login").addEventListener("click", () => toggleAuth("login"));
  $("show-register").addEventListener("click", () => toggleAuth("register"));
  $("login-form").addEventListener("submit", onLogin);
  $("register-form").addEventListener("submit", onRegister);
  $("sign-out").addEventListener("click", async () => {
    await api.logout();
    showSignedOut();
    $("main").focus();
  });
  checkServer();
  if (api.hasSession()) {
    showSplash(); // a stored session is being restored: show the real steps instead of flashing the sign-in form
    try {
      const user = await api.resume();
      if (user) {
        await enterApp(user);
        return;
      }
    } catch (err) {
      showSignedOut();
      if (err && (err.network || err.timeout)) {
        // A short outage must not sign anyone out: the stored session stays, and the person is told why the page looks signed out.
        replace($("login-msg"), alertBox("info", "Your session could not be restored", "The server cannot be reached right now. Your session is still kept in this tab: reload the page in a moment, or sign in again below."));
      } else if (!api.hasSession()) {
        replace($("login-msg"), alertBox("info", "Your session has ended", "Please sign in again."));
      } else {
        replace($("login-msg"), errorBox(err));
      }
      return;
    }
  }
  showSignedOut();
}

start();

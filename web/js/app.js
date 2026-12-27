// StressGuard web screen: the logic that connects the page to the backend. All state that matters (consents, stored data,
// saved results) is read from the server; the page remembers only what it needs to draw itself.

import { config } from "../config.js";
import { createApi } from "./api.js";
import { append, clear, replace } from "./dom.js";
import { formatBytes, formatIndex, levelInfo } from "./format.js";
import { dashView, greeting } from "./dash.js";
import { infoView } from "./info.js";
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
  basis: "SIMULATED",
  busy: { consent: null, data: false, analyse: false, delete: false },
  progress: null,
  dataMessage: null,
  historyMessage: null,
  hasResult: false,
  band: { phase: "idle", detail: null, message: null, ack: false },
  account: { exporting: false, exportMessage: null, eraseOpen: false },
  steps: { consent: "todo", data: "locked", analyse: "locked" }, // the same words the three chips show; the Home screen's path reads them
  dash: freshDash(), // what the overview on the Home screen draws: stored summaries of the chosen basis, saved results
};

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
  state.dash = freshDash();
  replace($("dash-body"));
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
  renderInfo();
  replace($("consent-body"), waiting("Loading your page..."), skeleton());
  replace($("data-body"), "");
  replace($("band-body"), "");
  replace($("analyse-body"), "");
  replace($("history-body"), waiting("Loading..."), skeleton());
  renderAccount();
  $("main").focus();
  await Promise.all([loadConsents(), loadCounts(), loadHistory(0)]);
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
}

async function loadCounts() {
  const sources = ["SIMULATED", "MEASURED", "USER_ENTERED"];
  try {
    const pages = await Promise.all(sources.map((source) => api.summaries({ source, size: 1 })));
    sources.forEach((s, i) => {
      state.counts[s] = pages[i].totalItems;
      state.newest[s] = pages[i].items[0] ? pages[i].items[0].recordedAt : null;
    });
    if (!state.counts[state.basis] && ((state.counts.MEASURED || 0) + (state.counts.USER_ENTERED || 0)) > 0) state.basis = "MEASURED";
  } catch (e) {
    replace($("data-body"), errorBox(e));
    return;
  }
  renderSteps();
  await loadSeries();
}

async function loadHistory(page) {
  try {
    state.history = await api.predictions({ page, size: 5 });
    state.historyPage = page;
  } catch (e) {
    replace($("history-body"), errorBox(e));
    return;
  }
  renderHistory();
  if (page === 0) await loadRecent();
}

/** The newest stored summaries of the chosen basis, for the signal cards of the overview. */
async function loadSeries() {
  const basis = state.basis;
  try {
    const page = await api.summaries({ source: basis, size: 100 });
    if (basis !== state.basis) return; // a newer choice is loading and will draw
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
  try {
    const page = await api.predictions({ page: 0, size: 10 });
    state.dash.results = page.items.slice().reverse();
    state.dash.errRecent = null;
  } catch (e) {
    state.dash.errRecent = errorBox(e);
  }
  renderDash();
}

function renderDash() {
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
  const total = (state.counts.SIMULATED || 0) + (state.counts.MEASURED || 0) + (state.counts.USER_ENTERED || 0);
  replace($("dash-body"), dashView({ results: d.results, items: d.items, basis: d.basis || state.basis, total }));
}

// ------------------------------------------------------------------------------------------------ rendering the steps

function consentState() {
  const items = state.consents ? state.consents.items : [];
  const on = (p) => items.some((i) => i.purpose === p && i.granted);
  return { storing: on("BIOMETRIC_PROCESSING"), analysing: on("STRESS_ANALYSIS") };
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

function renderSteps() {
  const c = consentState();
  const total = (state.counts.SIMULATED || 0) + (state.counts.MEASURED || 0) + (state.counts.USER_ENTERED || 0);

  if (state.consents) {
    replace($("consent-body"), consentView({
      items: state.consents.items, policy: state.consents.currentPolicyVersion, busyPurpose: state.busy.consent, onToggle: changeConsent,
    }));
  }
  setStep("step-consent", "consent-chip", c.storing && c.analysing ? "done" : "todo");
  if (!bandRunning()) renderBand();

  replace($("data-body"), dataView({
    counts: state.counts, newest: state.newest, canCreate: c.storing, scenario: state.scenario, busy: state.busy.data, progress: state.progress,
    message: state.dataMessage, onScenario: (k) => { state.scenario = k; }, onCreate: createDemo,
  }));
  setStep("step-data", "data-chip", !c.storing ? "locked" : total > 0 ? "done" : "todo");

  replace($("analyse-body"), analyseView({
    counts: state.counts, canRun: c.storing && c.analysing && total > 0, basis: state.basis, busy: state.busy.analyse,
    onBasis: (b) => { state.basis = b; loadSeries(); }, onRun: runAnalysis,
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
      text: !loaded ? "Checking what is stored..." : st.data === "locked" ? "Waits for the first consent." : total > 0 ? `${total} summaries stored.` : "Nothing stored yet. Connect your band or make demo data." },
    { no: 3, title: "Analyse", status: st.analyse, href: null, linkText: "",
      text: !loaded ? "Checking..." : st.analyse === "locked" ? "Needs both consents and some stored data." : st.analyse === "done" ? "You have a result below and in History." : "Ready: press Analyse my data below." },
  ]));
}

function renderHistory() {
  replace($("history-body"), state.historyMessage || "", historyView({
    page: state.history, deleting: state.busy.delete, onOpen: openStored, onPage: (p) => loadHistory(p), onDelete: askDelete,
  }));
  renderInfo();
}

// ------------------------------------------------------------------------------------------------ info panel and notifications

/** The info panel: what the screen is for, and where your own data stands, read from what was loaded. */
function renderInfo(route) {
  replace($("info-body"), infoView({
    route: route || (router && router.current()) || "home",
    consents: state.consents ? consentState() : null,
    counts: state.counts, newest: state.newest, basis: state.basis, history: state.history,
  }));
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

async function changeConsent(purpose, granted, input) {
  state.busy.consent = purpose;
  input.disabled = true;
  try {
    await api.setConsent(purpose, granted, state.consents.currentPolicyVersion);
  } catch (e) {
    input.checked = !granted;
    state.busy.consent = null;
    note("bad", "A consent could not be saved", describeError(e).title);
    if (e && e.code === "POLICY_VERSION_MISMATCH") await loadConsents();
    replace($("consent-body"), errorBox(e), $("consent-body").firstChild);
    return;
  }
  state.busy.consent = null;
  note("ok", granted ? "Consent turned on" : "Consent turned off", consentTitle(purpose));
  await loadConsents();
  const again = $("consent-" + purpose.toLowerCase());
  if (again) again.focus();
}

async function ensureDemoDevice() {
  const list = await api.devices({ size: 100 });
  const found = list.items.find((d) => d.deviceType === "SIMULATOR" && d.status === "ACTIVE" && d.name === DEMO_DEVICE);
  return found || (await api.createDevice(DEMO_DEVICE, "SIMULATOR"));
}

async function createDemo() {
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
    state.basis = "SIMULATED";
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
    const resp = await api.analyse(state.basis);
    state.busy.analyse = false;
    if (resp.status === "OK" && resp.prediction) {
      state.hasResult = true;
      showResult(resultView(resp));
      note("ok", "Analysis saved", `Index ${formatIndex(resp.prediction.stressIndex)}, level ${levelInfo(resp.prediction.level).label}.`);
      await loadHistory(0);
    } else {
      showResult(insufficientView(resp));
      const first = Array.isArray(resp.reasons) && resp.reasons[0] ? reasonText(resp.reasons[0].code) : "";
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

function openStored(p) {
  router.go("home"); // the result card is on the Home screen
  showResult(storedView(p));
}

function askDelete() {
  const dlg = $("confirm");
  const total = state.history ? state.history.totalItems : 0;
  $("confirm-text").textContent = `This permanently deletes ${total} saved result${total === 1 ? "" : "s"}. It cannot be undone. Your demo summaries and your consents are not touched.`;
  const onClose = async () => {
    dlg.removeEventListener("close", onClose);
    if (dlg.returnValue === "ok") await doDelete();
    else $("delete-all") && $("delete-all").focus();
  };
  dlg.returnValue = "";
  dlg.addEventListener("close", onClose);
  dlg.showModal();
  $("confirm-cancel").focus();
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

// Builds the parts of the page that depend on data. Every function returns page elements made with h() (text is never
// turned into HTML). Nothing here calls the network: app.js does that and hands the data in.

import { h } from "./dom.js";
import {
  basisInfo, divergingBar, formatDateTime, formatDay, formatDayShort, formatIndex, formatPercent, formatValue, gaugeGeometry, levelInfo,
  metricLabel, trendGeometry, trendWords, GAUGE,
} from "./format.js";
import { describeError, reasonText } from "./messages.js";
import { SCENARIOS } from "./demo.js";

// ------------------------------------------------------------------------------------------------ small pieces

export function alertBox(kind, title, text, { fields = [], requestId = null, role } = {}) {
  return h("div", { class: `alert alert-${kind}`, role },
    h("strong", null, title),
    text ? h("span", null, text) : null,
    fields.length ? h("ul", null, fields.map((f) => h("li", null, f.field ? `${f.field}: ${f.message}` : f.message))) : null,
    requestId ? h("span", { class: "rid" }, "Request id: " + requestId) : null);
}

export function errorBox(err, context) {
  const d = describeError(err, context);
  return alertBox("bad", d.title, d.text, { fields: d.fields, requestId: d.requestId });
}

export function basisBadge(basis) {
  const b = basisInfo(basis);
  return h("span", { class: `badge badge-${b.tone}`, title: b.label }, b.short);
}

export function waiting(text, slowText) {
  const slow = h("span", { class: "small muted", hidden: true }, slowText || "");
  const box = h("div", { class: "waiting", role: "status" }, h("span", { class: "spinner", "aria-hidden": "true" }), h("span", null, text), slow);
  if (slowText) setTimeout(() => { slow.hidden = false; }, 6000);
  return box;
}

/** Grey placeholder lines shown next to the "waiting" words while a section loads. They carry no information, so they are hidden from screen readers. */
export function skeleton() {
  return h("div", { class: "skeleton", "aria-hidden": "true" }, h("span", { class: "skeleton-line" }), h("span", { class: "skeleton-line" }), h("span", { class: "skeleton-line" }));
}

export function chip(kind, text) {
  return h("span", { class: `chip chip-${kind}` }, text);
}

/** The hint under a button that needs the first consent. The consent lives on another screen, so it says where. */
function consentHint() {
  return h("p", { class: "hint" }, "Turn on the first consent on the ", h("a", { href: "#/account" }, "Privacy and account"), " page to enable this.");
}

/** After demo data was made: the way to the analysis, which is on the Home screen. */
export function analyseNextLink() {
  return h("p", { class: "next-link" }, h("a", { class: "btn btn-primary", href: "#/home" }, "Go to Home to analyse"));
}

const PATH_CHIP = { done: ["done", "Done"], locked: ["locked", "Locked"], todo: ["todo", "To do"] };

/**
 * The three steps of the path with their real status and a link to the screen where each one is done.
 * steps: [{ no, title, status: "done" | "todo" | "locked", text, href (or null for "you are here"), linkText }]
 */
export function pathView(steps) {
  return h("ol", { class: "path" }, steps.map((step) => {
    const [kind, word] = PATH_CHIP[step.status] || PATH_CHIP.todo;
    return h("li", { class: `path-item is-${step.status}` },
      h("span", { class: "step-no", "aria-hidden": "true" }, String(step.no)),
      h("div", { class: "path-text" },
        h("p", { class: "path-title" }, h("strong", null, step.title), " ", chip(kind, word)),
        h("p", { class: "hint" }, step.text),
        step.href ? h("a", { class: "btn btn-quiet path-link", href: step.href }, step.linkText) : null));
  }));
}

// ------------------------------------------------------------------------------------------------ step 1: consent

const CONSENT_TEXT = {
  BIOMETRIC_PROCESSING: {
    title: "Keep my body-signal summaries",
    text: "StressGuard may store one-minute summaries of my heart rate, heart-rate variability, breathing, skin temperature, skin conductance and steps. Only I can read them: not an administrator, not a manager, not the operators.",
  },
  STRESS_ANALYSIS: {
    title: "Analyse my summaries and keep the result",
    text: "My own signal numbers (no name, no e-mail, no ids) may be sent to the analysis service, and the result is saved for me. I can delete my saved results at any time.",
  },
  WELLNESS_CHECKIN: {
    title: "Keep my daily sleep and mood notes",
    text: "StressGuard may keep a short note for each day with the hours I slept, how well I slept and my mood, exactly as I type them in. Only I can read them. They are not measurements and the stress analysis does not use them. I can delete any day at any time.",
  },
};

export const CONSENT_ORDER = ["BIOMETRIC_PROCESSING", "STRESS_ANALYSIS", "WELLNESS_CHECKIN"];

/** The short name of a consent, as the page shows it. */
export function consentTitle(purpose) {
  return CONSENT_TEXT[purpose] ? CONSENT_TEXT[purpose].title : String(purpose);
}

export function consentView({ items, policy, busyPurpose, onToggle }) {
  const byPurpose = new Map(items.map((i) => [i.purpose, i]));
  const rows = CONSENT_ORDER.map((purpose) => {
    const item = byPurpose.get(purpose) || { granted: false, renewalNeeded: false };
    const text = CONSENT_TEXT[purpose];
    const id = "consent-" + purpose.toLowerCase();
    return h("div", { class: "switch" },
      h("input", {
        id, type: "checkbox", checked: item.granted ? true : undefined, disabled: busyPurpose === purpose ? true : undefined,
        "aria-describedby": id + "-text",
        onChange: (e) => onToggle(purpose, e.target.checked, e.target),
      }),
      h("label", { for: id },
        h("span", { class: "switch-title" }, text.title),
        h("span", { class: "switch-text", id: id + "-text" }, text.text),
        item.renewalNeeded ? h("span", { class: "switch-text" }, h("strong", null, "The consent text changed since you answered. Please decide again.")) : null));
  });
  return h("div", null,
    h("p", { class: "small muted" }, "All three are off until you turn them on. The first two are for the stress analysis, the third is only for the sleep and mood notes. You can turn each off again at any moment."),
    rows,
    h("details", { class: "more" },
      h("summary", null, `What exactly am I agreeing to? (notice version ${policy || "?"})`),
      h("p", null, "This short text is the whole privacy notice of this test copy. A full, legally reviewed privacy notice does not exist yet, and nobody has checked this service against data-protection law."),
      h("ul", null,
        h("li", null, "Turning a consent off stops new use at once. It does not delete what is already stored."),
        h("li", null, "You can download everything stored about you, or erase your account and all your data for good, in the box \"Your account and data\" further down. Your saved results can also be deleted on their own (see \"Your saved results\"), and a sleep and mood note can be deleted one day at a time on the Check-in screen."),
        h("li", null, "A security log of what was done in your account (times, IP address, browser text) cannot be erased. It holds no e-mail, no name, no reading and no result. Copies that the hosting provider may keep in its own backups are outside this page."),
        h("li", null, "Each change is written to a log that cannot be edited."))));
}

// ------------------------------------------------------------------------------------------------ step 2: your own band (real readings)

export const PHASE_TEXT = {
  choosing: "Choose your band in the list that the browser shows.",
  connecting: "Connecting to the band...",
  live: "Connected. Each finished minute is stored as one summary.",
  lost: "The band could not be reached again. Press \"Connect band\" to start again.",
  stopped: "Stopped. The minutes that were finished have been sent. The minute that was running was thrown away, not stored half done.",
};

export function phaseText(phase, detail) {
  if (phase === "reconnecting") return `The band connection dropped. Trying again (attempt ${(detail && detail.attempt || 0) + 1} of 12)...`;
  return PHASE_TEXT[phase] || "";
}

const WAKE_TEXT = {
  on: "The screen is kept on while this runs.",
  off: "The screen is not being kept on. Keep it on yourself, otherwise the phone may cut the connection.",
  refused: "The browser did not allow keeping the screen on. Keep it on yourself, otherwise the phone may cut the connection.",
  unsupported: "This browser cannot keep the screen on for you. Keep it on yourself, otherwise the phone may cut the connection.",
};

/** The block with the buttons. It is drawn when the phase changes; the numbers underneath are drawn by bandStatsView. */
export function bandView({ supported, canConnect, phase, detail, message, ack, onConnect, onStop, onAck }) {
  const busy = phase === "choosing" || phase === "connecting";
  const running = phase === "live" || phase === "reconnecting";
  return h("section", { class: "band", "aria-labelledby": "band-h" },
    h("h3", { id: "band-h" }, "Your own band (real readings)"),
    h("p", { class: "small muted" },
      "Wear a Bluetooth heart-rate band. This page reads your heart rate and the gaps between your beats, makes one summary per minute (average heart rate, and heart-rate variability when the beat gaps are clean) and stores it labelled MEASURED. Breathing, skin temperature, skin conductance and steps are not read, so they stay empty and are never made up."),
    supported
      ? h("div", null,
        running || busy ? null : h("div", { class: "switch" },
          h("input", { id: "band-ack", type: "checkbox", checked: ack ? true : undefined, "aria-describedby": "band-ack-hint", onChange: (e) => onAck(e.target.checked) }),
          h("label", { for: "band-ack" },
            h("span", { class: "switch-title" }, "I know what I am storing, and that I can erase it"),
            h("span", { class: "switch-text", id: "band-ack-hint" }, "I understand this is a test copy without a reviewed privacy notice. I can download or erase everything I store (see \"Your account and data\"); a security log of my actions stays. I connect only my own band. Tip: sign up with a made-up e-mail address, so the readings are not tied to who you are."))),
        running
          ? h("button", { type: "button", class: "btn btn-block", id: "band-stop", onClick: onStop }, "Stop and send what is finished")
          : h("button", { type: "button", class: "btn btn-primary btn-block", id: "band-connect", disabled: !canConnect || !ack || busy ? true : undefined, onClick: onConnect },
            busy ? h("span", { class: "spinner", "aria-hidden": "true" }) : null, busy ? "Connecting..." : "Connect band"),
        !canConnect && !busy && !running ? consentHint() : (!ack && !busy && !running ? h("p", { class: "hint" }, "Tick the box above to enable this.") : null))
      : alertBox("info", "This browser cannot use Bluetooth bands", "Use Chrome on an Android phone, or Chrome or Edge on a computer. Safari (iPhone) and Firefox do not allow it."),
    phaseText(phase, detail) ? h("p", { class: "small", role: "status", id: "band-phase" }, phaseText(phase, detail)) : null,
    message,
    h("div", { id: "band-stats" }),
    h("details", { class: "more" },
      h("summary", null, "Good to know before you rely on it"),
      h("ul", null,
        h("li", null, "Keep this page open, in front, and the screen on while it runs. The page cannot collect in the background."),
        h("li", null, "Sit or lie still. A band cannot tell the analysis that you are moving, so a walk would look like stress."),
        h("li", null, "The analysis needs at least 100 minutes with heart-rate values on at least 3 different days before it gives a number. Until then it says so and shows no number."),
        h("li", null, "A minute with readings in fewer than 30 of its 60 seconds is skipped, not filled up. Variability is only added when the beat gaps of that minute are clean."),
        h("li", null, "The band's own name and address are only used to connect. They are not stored and not sent to the server."),
        h("li", null, "This is a wellness indicator from a fixed formula. It is not a medical measurement and it is not validated on people."))));
}

/** The live numbers under the band buttons. `stats` is Collector.stats, `wake` is BandConnection.wake. */
export function bandStatsView({ stats, wake, phase }) {
  const rows = [
    ["Heart rate now", phase === "live" ? (stats.lastBpm ? `${stats.lastBpm} bpm` : "no reading with skin contact") : "-"],
    ["Minutes stored (this time)", String(stats.stored)],
    ["Finished, waiting to be sent", String(stats.pending)],
    ["Skipped (too few readings)", String(stats.skipped)],
  ];
  if (stats.duplicates) rows.push(["Already stored before", String(stats.duplicates)]);
  if (stats.rejected) rows.push(["Refused by the server", String(stats.rejected)]);
  if (stats.dropped) rows.push(["Lost (server away for hours)", String(stats.dropped)]);
  const wakeText = phase === "live" || phase === "reconnecting" ? WAKE_TEXT[wake] : null;
  return h("div", null,
    h("dl", { class: "facts" }, rows.map(([k, v]) => [h("dt", null, k), h("dd", null, v)])),
    wakeText ? h("p", { class: "hint" }, wakeText) : null,
    stats.halted
      ? alertBox("bad", "Collecting stopped", stats.error ? undefined : "The server refused the data several times in a row.", { role: "alert" })
      : null,
    stats.error && !stats.halted ? h("div", null, errorBox(stats.error), h("p", { class: "hint" }, "Finished minutes wait here and are sent again on the next try.")) : null,
    stats.halted && stats.error ? errorBox(stats.error) : null);
}

// ------------------------------------------------------------------------------------------------ step 2: demo data

export function dataView({ counts, newest, canCreate, scenario, busy, progress, message, onScenario, onCreate, backNode = null }) {
  const facts = h("dl", { class: "facts" },
    ["SIMULATED", "MEASURED", "USER_ENTERED"].map((src) => [
      h("dt", null, basisBadge(src)),
      h("dd", null, counts[src] == null ? "..." : `${counts[src]} summaries${counts[src] > 0 && newest[src] ? ", newest " + formatDateTime(newest[src]) : ""}`),
    ]));
  return h("section", { class: "demo", "aria-labelledby": "demo-h" },
    backNode,
    h("h3", { id: "demo-h" }, "Or: made-up demo data"),
    h("p", { class: "small muted" }, "This makes up a person: 7 earlier days of resting readings and the last 15 minutes. Everything is invented here, labelled SIMULATED and stored on a demo device. It says nothing about real people."),
    h("fieldset", { class: "radios" },
      h("legend", null, "How do the newest 15 minutes look?"),
      Object.entries(SCENARIOS).map(([key, s]) => h("label", { class: "radio" },
        h("input", { type: "radio", name: "scenario", value: key, checked: key === scenario ? true : undefined, disabled: busy ? true : undefined, onChange: () => onScenario(key) }),
        h("span", null, h("span", { class: "radio-title" }, s.label), h("span", { class: "radio-help" }, s.help))))),
    h("button", { type: "button", class: "btn btn-primary btn-block", id: "make-demo", disabled: !canCreate || busy ? true : undefined, onClick: onCreate },
      busy ? h("span", { class: "spinner", "aria-hidden": "true" }) : null, busy ? "Creating demo data..." : "Create demo data"),
    !canCreate && !busy ? consentHint() : null,
    progress ? h("div", { class: "progress", role: "progressbar", "aria-valuemin": "0", "aria-valuemax": "100", "aria-valuenow": String(progress.percent), "aria-label": "Sending demo data" }, progressBar(progress.percent)) : null,
    message,
    h("p", { class: "hint" }, "Pressing it twice within 15 minutes mixes the two newest windows. Your data so far:"),
    facts);
}

function progressBar(percent) {
  const bar = h("span", null);
  bar.style.width = percent + "%";
  return bar;
}

// ------------------------------------------------------------------------------------------------ step 3: analyse

export function analyseView({ counts, canRun, basis, busy, onBasis, onRun, showDemo = true }) {
  const all = [
    { key: "SIMULATED", title: "Demo data", help: "Made-up readings made on this page (SIMULATED)." },
    { key: "MEASURED", title: "Real readings", help: "Readings from your own band (MEASURED) and values you typed in (USER_ENTERED). Add them on the Devices and data page." },
  ];
  const choices = showDemo ? all : all.filter((c) => c.key !== "SIMULATED"); // made-up data is not offered while it is hidden
  return h("div", null,
    h("p", { class: "small muted" }, showDemo
      ? "Looks at the last 15 minutes and compares them with your own usual resting state over the last 28 days. The two kinds of data are never mixed."
      : "Looks at the last 15 minutes and compares them with your own usual resting state over the last 28 days. Only real data is used."),
    h("fieldset", { class: "radios" },
      h("legend", null, "Which data?"),
      choices.map((c) => {
        const n = c.key === "SIMULATED" ? counts.SIMULATED : (counts.MEASURED || 0) + (counts.USER_ENTERED || 0);
        const none = !n;
        return h("label", { class: "radio" },
          h("input", { type: "radio", name: "basis", value: c.key, checked: c.key === basis ? true : undefined, disabled: busy || none ? true : undefined, onChange: () => onBasis(c.key) }),
          h("span", null, h("span", { class: "radio-title" }, `${c.title} (${n == null ? "..." : n} stored)`), h("span", { class: "radio-help" }, c.help)));
      })),
    h("button", { type: "button", class: "btn btn-primary btn-block", id: "run-analysis", disabled: !canRun || busy ? true : undefined, onClick: onRun },
      busy ? h("span", { class: "spinner", "aria-hidden": "true" }) : null, busy ? "Analysing..." : "Analyse my data"),
    !canRun && !busy ? h("p", { class: "hint" }, "Needs both consents (on the ", h("a", { href: "#/account" }, "Privacy and account"), " page) and some stored data (on the ", h("a", { href: "#/devices" }, "Devices and data"), " page).") : null);
}

// ------------------------------------------------------------------------------------------------ the result

export function gaugeSvg(index, level) {
  const g = gaugeGeometry(index);
  const info = levelInfo(level);
  const { cx, cy, r } = GAUGE;
  return h("svg", { class: "gauge", viewBox: "0 0 260 158", role: "img", "aria-label": `Wellness index ${formatIndex(index)} out of 100. Level: ${info.label}.` },
    g.bands.map((b) => h("path", { class: `band band-${b.tone}`, d: b.d })),
    h("line", { class: "needle", x1: g.needle.x1, y1: g.needle.y1, x2: g.needle.x2, y2: g.needle.y2 }),
    h("circle", { class: "dot-end", cx: g.dot.x, cy: g.dot.y, r: 7 }),
    h("text", { class: "tick", x: cx - r, y: cy + 20, "text-anchor": "middle" }, "0"),
    h("text", { class: "tick", x: cx + r, y: cy + 20, "text-anchor": "middle" }, "100"),
    h("text", { class: "big", x: cx, y: cy - 18, "text-anchor": "middle" }, formatIndex(index)),
    h("text", { class: "sub", x: cx, y: cy + 4, "text-anchor": "middle" }, "out of 100"));
}

function headline({ index, level, confidence, basis, when, whenLabel }) {
  const info = levelInfo(level);
  return h("div", { class: "result-top" },
    h("div", null, gaugeSvg(index, level), h("p", { class: "small muted" }, "Low 0 to 33 · Moderate 33 to 66 · High 66 to 100")),
    h("div", { class: "headline" },
      h("span", { class: `level level-${info.tone}` }, `Level: ${info.label}`),
      h("p", null, `Your signals are ${info.text}.`),
      h("p", null, basisBadge(basis), " ", h("span", { class: "when" }, `${whenLabel} ${formatDateTime(when)}`)),
      h("div", { class: "meter" },
        h("span", null, h("strong", null, "Data sufficiency: " + formatPercent(confidence))),
        h("div", { class: "meter-bar", "aria-hidden": "true" }, progressBar(Math.round(confidence * 100))),
        h("span", { class: "small muted" }, "How much data there was and how well the signals agree. It is NOT the chance that the number is right."))));
}

export function signalsList(explanation) {
  const metrics = [...(explanation.metrics || [])].sort((a, b) => Math.abs(b.indexEffect) - Math.abs(a.indexEffect));
  if (!metrics.length) return h("p", { class: "muted" }, "No signal details were returned.");
  const items = metrics.map((m) => {
    const bar = divergingBar(m.stressDirectionZ);
    const fill = h("span", { class: `dbar-fill ${bar.towards === "arousal" ? "up" : "down"}` });
    fill.style.left = bar.left + "%";
    fill.style.width = bar.width + "%";
    const effect = m.indexEffect > 0.05 ? `Raises the index by ${m.indexEffect.toFixed(1)}`
      : m.indexEffect < -0.05 ? `Lowers the index by ${Math.abs(m.indexEffect).toFixed(1)}` : "No effect on the index";
    const toward = bar.towards === "arousal" ? "further from calm than usual" : bar.towards === "calm" ? "calmer than usual" : "at its usual value";
    return h("li", null,
      h("div", { class: "signal-head" }, h("span", { class: "signal-name" }, metricLabel(m.metric)), h("span", { class: "signal-effect" }, effect)),
      h("p", { class: "signal-line" }, `Now ${formatValue(m.metric, m.currentValue, m.unit)}. Your usual: ${formatValue(m.metric, m.baselineCenter)} (usual spread ${formatValue(m.metric, m.baselineSpread)}). This signal is ${toward}.`),
      h("div", { class: "dbar", "aria-hidden": "true" }, fill, h("span", { class: "dbar-mid" })),
      h("div", { class: "dbar-ends", "aria-hidden": "true" }, h("span", null, "calmer than usual"), h("span", null, "usual"), h("span", null, "further from calm")));
  });
  const ignored = (explanation.ignoredMetrics || []).map((r) => h("li", null, String(r.message || r.code || "")));
  return h("div", null,
    h("ul", { class: "signals" }, items),
    ignored.length ? h("div", null, h("p", { class: "small muted" }, "Signals that were not used:"), h("ul", { class: "small" }, ignored)) : null,
    explanation.method ? h("p", { class: "small muted" }, String(explanation.method)) : null);
}

function trendBlock(trend) {
  if (!trend || trend.status !== "OK" || !trend.points || trend.points.length < 2) {
    return h("p", { class: "muted" }, "Not enough days yet to show a trend.");
  }
  const g = trendGeometry(trend.points, trend.forecast);
  const first = g.items[0];
  const last = g.items[g.items.length - 1];
  const svg = h("svg", { class: "trend-svg", viewBox: `0 0 ${g.w} ${g.h + 18}`, role: "img", "aria-label": `Daily index for ${trend.points.length} days, ${trendWords(trend.direction, trend.slopePerDay)}.` },
    g.yLevels.map((l) => h("line", { class: "grid", x1: g.margin, x2: g.w - g.gutter, y1: l.y, y2: l.y })),
    g.yLevels.map((l) => h("text", { class: "tick", x: g.w - g.gutter + 4, y: l.y + 3.5, "text-anchor": "start" }, String(l.value))),
    h("path", { class: "line", d: g.line }),
    g.dash ? h("path", { class: "dash", d: g.dash }) : null,
    g.items.filter((p) => p.kind === "past").map((p) => h("circle", { class: "pt", cx: p.x, cy: p.y, r: 3.5 })),
    g.forecast && g.forecast.yLow != null ? h("line", { class: "range", x1: g.forecast.x, x2: g.forecast.x, y1: g.forecast.yHigh, y2: g.forecast.yLow }) : null,
    g.forecast ? h("circle", { class: "fc", cx: g.forecast.x, cy: g.forecast.y, r: 5 }) : null,
    h("text", { class: "tick", x: first.x, y: g.h + 11, "text-anchor": "start" }, formatDayShort(first.day)),
    h("text", { class: "tick", x: last.x, y: g.h + 11, "text-anchor": "end" }, formatDayShort(last.day)));
  const f = trend.forecast;
  return h("div", null, svg,
    h("p", { class: "small muted" }, f
      ? "Filled dots: the daily index, from 0 to 100. Open circle and bar: a plain guess for the next day and its range. The dashed lines mark 33 and 66, where the level changes."
      : "Filled dots: the daily index, from 0 to 100. The dashed lines mark 33 and 66, where the level changes."),
    h("p", null, `Over the last ${trend.points.length} days the daily index is ${trendWords(trend.direction, trend.slopePerDay)}.`),
    f ? h("p", { class: "small muted" }, `Guess for ${formatDay(f.day)}, a plain extrapolation of your own past: about ${formatIndex(f.stressIndex)} (range ${formatIndex(f.low)} to ${formatIndex(f.high)}). It can be wrong, especially after a change of routine.`) : null);
}

function anomaliesBlock(anomalies) {
  if (!anomalies || !anomalies.length) return h("p", { class: "muted" }, "Nothing stood out from your own usual pattern.");
  return h("ul", { class: "small" }, anomalies.map((a) => h("li", null, String(a.message))));
}

function recommendationsBlock(list) {
  if (!list || !list.length) return h("p", { class: "muted" }, "No suggestions this time.");
  return h("ul", { class: "cards" }, list.map((r) => h("li", { class: "mini" }, h("h4", null, String(r.title)), h("p", null, String(r.body)))));
}

function detailsBlock(resp) {
  const q = resp.dataQuality || {};
  const i = resp.input || {};
  const m = resp.model || {};
  const rows = [
    ["Summaries sent to the analysis", i.recordsSent],
    ["Older summaries left out because of the size limit", i.historyTruncated ? "yes, the oldest were left out" : "none"],
    ["Resting readings used to learn your usual state", q.baselineRecordsUsed],
    ["Readings in the last 15 minutes (used)", q.recordsInWindow != null ? `${q.recordsInWindow} (${q.recordsUsedInWindow})` : null],
    ["Gaps in that window", q.gapsInWindow],
    ["Low-quality readings ignored", q.ignoredLowQuality],
    ["Method", m.name ? `${m.name} ${m.version}, a fixed formula (not a trained model)` : null],
    ["Clinically validated", m.clinicallyValidated === false ? "no" : null],
    ["Accuracy on people", "not measured"],
  ].filter(([, v]) => v !== null && v !== undefined);
  return h("details", { class: "more" }, h("summary", null, "About this analysis"),
    h("dl", { class: "kv" }, rows.map(([k, v]) => [h("dt", null, k), h("dd", null, String(v))])));
}

/** The full answer of an analysis that produced a number. */
export function resultView(resp) {
  const p = resp.prediction;
  return h("div", null,
    headline({ index: p.stressIndex, level: p.level, confidence: p.confidence, basis: p.dataBasis, when: resp.asOf, whenLabel: "Analysed as of" }),
    h("section", { class: "section" }, h("h3", null, "Why this number"),
      h("p", { class: "sub" }, "Each signal is compared with your own usual resting value. The bar shows how far it is; the text says how much it moved the index."),
      signalsList(p.explanation || {})),
    h("section", { class: "section" }, h("h3", null, "Unusual readings"), anomaliesBlock(resp.anomalies)),
    h("section", { class: "section" }, h("h3", null, "Your last days"), trendBlock(resp.trend)),
    h("section", { class: "section" }, h("h3", null, "Ideas for a calmer moment"),
      h("p", { class: "sub" }, "General, rule-based ideas. They are not advice for you in particular and not a treatment."), recommendationsBlock(resp.recommendations)),
    detailsBlock(resp),
    h("p", { class: "disclaimer" }, String(resp.disclaimer || "This is a wellness indicator, not a medical measurement.")));
}

/** A saved result: only what was saved (the trend, unusual readings and ideas are shown right after an analysis, not stored). */
export function storedView(p) {
  return h("div", null,
    alertBox("info", "A saved result", `Saved ${formatDateTime(p.createdAt)}. The trend, unusual readings and ideas are only shown right after an analysis; they are not saved.`),
    headline({ index: p.stressIndex, level: p.level, confidence: p.confidence, basis: p.dataBasis, when: p.windowEnd, whenLabel: "Newest reading at" }),
    h("section", { class: "section" }, h("h3", null, "Why this number"), signalsList(p.explanation || {})),
    h("p", { class: "disclaimer" }, "This is a wellness indicator relative to your own usual resting state. It is not a medical device, not a diagnosis and has not been validated on people."));
}

/** 200 INSUFFICIENT_DATA: no number was made and nothing was stored. */
export function insufficientView(resp, demo = true) {
  const reasons = Array.isArray(resp.reasons) ? resp.reasons : [];
  return h("div", null,
    alertBox("info", "Not enough data yet. No number was made and nothing was saved.", "This is a normal answer, not an error."),
    h("ul", null, reasons.map((r) => h("li", null, reasonText(r.code, demo),
      r.message ? h("details", { class: "more" }, h("summary", null, "Technical detail"), h("p", { class: "small" }, String(r.message))) : null))),
    h("p", { class: "disclaimer" }, String(resp.disclaimer || "This is a wellness indicator, not a medical measurement.")));
}

export function emptyResult() {
  return h("div", { class: "empty" },
    h("p", null, h("strong", null, "No result yet.")),
    h("p", { class: "small" }, "Work through the three steps on the left. After you press \"Analyse my data\" you will see here: a dial from 0 to 100, what each signal did to it, a trend over your last days, and general ideas for a calmer moment."));
}

// ------------------------------------------------------------------------------------------------ saved results

export function historyView({ page, onOpen, onDelete, onPage, deleting, note = null }) {
  if (!page || page.totalItems === 0) {
    return h("div", null,
      h("p", { class: "muted" }, "Nothing saved yet. Every analysis that produces a number is saved here for you only. You can delete them all at any time."),
      note);
  }
  const rows = page.items.map((p) => {
    const lv = levelInfo(p.level);
    return h("tr", { role: "row" },
      h("td", { role: "cell", class: "when" }, formatDateTime(p.createdAt)),
      h("td", { role: "cell", class: "num", "data-label": "Index" }, formatIndex(p.stressIndex)),
      h("td", { role: "cell" }, lv.label),
      h("td", { role: "cell" }, basisBadge(p.dataBasis)),
      h("td", { role: "cell", class: "num", "data-label": "Summaries" }, String(p.inputRecordCount)),
      h("td", { role: "cell", class: "go" }, h("button", { type: "button", class: "btn btn-quiet", onClick: () => onOpen(p), "aria-label": `View the result from ${formatDateTime(p.createdAt)}` }, "View")));
  });
  return h("div", null,
    note,
    h("div", { class: "table-wrap" }, h("table", { class: "history", role: "table" },
      h("caption", { class: "visually-hidden" }, "Your saved results, newest first"),
      h("thead", { role: "rowgroup" }, h("tr", { role: "row" }, ["Saved", "Index", "Level", "Data", "Summaries", ""].map((t) => h("th", { scope: "col", role: "columnheader" }, t)))),
      h("tbody", { role: "rowgroup" }, rows))),
    h("div", { class: "row-actions" },
      h("div", { class: "pager" },
        h("button", { type: "button", class: "btn", disabled: page.page <= 0 ? true : undefined, onClick: () => onPage(page.page - 1) }, "Newer"),
        h("span", { class: "small muted" }, `Page ${page.page + 1} of ${Math.max(1, page.totalPages)} · ${page.totalItems} saved`),
        h("button", { type: "button", class: "btn", disabled: page.page + 1 >= page.totalPages ? true : undefined, onClick: () => onPage(page.page + 1) }, "Older")),
      h("button", { type: "button", class: "btn btn-danger", id: "delete-all", disabled: deleting ? true : undefined, onClick: onDelete }, "Delete all my saved results")));
}

// ------------------------------------------------------------------------------------------------ your account and data

/** The word that has to be typed before an account is erased. The server checks it too. */
export const ERASE_WORD = "DELETE";

/** The box "Download my data". It is drawn on its own, so a half-typed erase form is never wiped by a download. */
export function exportView({ busy, message, onExport }) {
  return h("section", { class: "account-part", "aria-labelledby": "export-h" },
    h("h3", { id: "export-h" }, "Download my data"),
    h("p", { class: "small muted" },
      "One JSON file with everything stored about you: your account, consents, devices, readings, daily summaries, saved results and the log entries about your own actions. It never holds your password or anybody else's data. The file is not encrypted: keep it somewhere safe."),
    h("button", { type: "button", class: "btn", id: "export-btn", disabled: busy ? true : undefined, onClick: onExport },
      busy ? h("span", { class: "spinner", "aria-hidden": "true" }) : null, busy ? "Preparing your file..." : "Download my data"),
    message || null);
}

/** The box "Delete my account": first a short text and one button, then (after the button) the form. */
export function eraseView({ open, bandOn, onOpen, onCancel, onSubmit }) {
  return h("section", { class: "account-part account-danger", "aria-labelledby": "erase-h" },
    h("h3", { id: "erase-h" }, "Delete my account"),
    h("p", { class: "small muted" },
      "This erases your account and everything stored about you: readings, daily summaries, saved results, devices, consents and sign-in sessions. It cannot be undone, and the same e-mail address can be used again afterwards."),
    h("p", { class: "small muted" },
      "What stays: a security log of what was done in your account (times, IP address, browser text). It holds no e-mail, no name, no reading and no result. Copies in the hosting provider's own backups are outside this page. Download your data first if you want to keep a copy."),
    open
      ? h("form", { class: "form", id: "erase-form", novalidate: true, onSubmit },
        bandOn ? h("p", { class: "small" }, h("strong", null, "Your band will be disconnected first."), " Minutes that are not finished yet are thrown away.") : null,
        h("div", { class: "field" },
          h("label", { for: "erase-password" }, "Your password"),
          h("input", { id: "erase-password", name: "password", type: "password", autocomplete: "current-password", required: true, maxlength: 128 })),
        h("div", { class: "field" },
          h("label", { for: "erase-word" }, `Type the word ${ERASE_WORD} in capital letters`),
          h("input", { id: "erase-word", name: "confirmation", type: "text", autocomplete: "off", autocapitalize: "characters", spellcheck: "false", required: true, maxlength: 20, "aria-describedby": "erase-word-hint" }),
          h("p", { class: "hint", id: "erase-word-hint" }, "This is the last step. There is no way back.")),
        h("div", { class: "form-msg", id: "erase-msg", role: "alert" }),
        h("div", { class: "row-actions" },
          h("button", { type: "button", class: "btn", id: "erase-cancel", onClick: onCancel }, "Keep my account"),
          h("button", { type: "submit", class: "btn btn-danger", id: "erase-submit" }, "Erase my account for good")))
      : h("button", { type: "button", class: "btn btn-danger", id: "erase-open", onClick: onOpen }, "Delete my account..."));
}

const REMOVED_LABELS = [
  ["biometricRecords", "readings"], ["dailySummaries", "daily summaries"], ["analysisResults", "saved results"],
  ["checkins", "sleep and mood notes"], ["devices", "devices"], ["consentRecords", "consent entries"], ["sessions", "sign-in sessions"],
];

/** "Removed: 12 readings, 1 saved result, ..." from the counts the server sends back (only counts that are above zero). */
export function erasureSummary(removed) {
  const r = removed && typeof removed === "object" ? removed : {};
  const parts = REMOVED_LABELS
    .map(([key, label]) => [Number(r[key]), label])
    .filter(([n]) => Number.isFinite(n) && n > 0)
    .map(([n, label]) => `${n} ${n === 1 ? label.replace(/ies$/, "y").replace(/s$/, "") : label}`);
  return parts.length ? "Removed: " + parts.join(", ") + "." : "There was no data besides the account itself.";
}

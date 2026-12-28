// The daily check-in (sleep and mood). A person types in, once per day, how long they slept, how well, and how their mood was.
// These are NOT measurements: nothing here is read from a device, nothing is computed into a "score", and the stress analysis
// does not use them. Every value shown is exactly what the person typed. The words for the 1-to-5 scales are the only
// interpretation, and they are the person's own words turned into numbers.
//
// Everything in this file is pure (values in, elements out), so it can be tested without a browser or a network.

import { h } from "./dom.js";
import { formatDay, formatDayShort } from "./format.js";
import { basisBadge } from "./views.js";

export const MOOD_WORDS = Object.freeze(["Very low", "Low", "Okay", "Good", "Very good"]);
export const SLEEP_WORDS = Object.freeze(["Very poor", "Poor", "Fair", "Good", "Very good"]);

/** How many days the grid shows. The server accepts a note up to 366 days back; the grid only draws the recent ones. */
export const GRID_DAYS = 28;
/** The same limits the server enforces (the server still decides): a day may be up to one day ahead of UTC, and 366 days back. */
export const PAST_DAYS = 366;

export const HOURS_HELP = "Use a number from 0 to 24, for example 7.5.";

// ------------------------------------------------------------------------------------------------ days

const DAY = /^(\d{4})-(\d{2})-(\d{2})$/;

/** The person's own calendar day as YYYY-MM-DD (the clock of this device, not UTC). */
export function localDay(date = new Date()) {
  const p = (n) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${p(date.getMonth() + 1)}-${p(date.getDate())}`;
}

/** True for a real calendar date written as YYYY-MM-DD ("2026-02-30" is not one). */
export function isDay(text) {
  const m = DAY.exec(typeof text === "string" ? text : "");
  if (!m) return false;
  const d = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]), 12));
  return d.getUTCFullYear() === Number(m[1]) && d.getUTCMonth() === Number(m[2]) - 1 && d.getUTCDate() === Number(m[3]);
}

export function addDays(day, n) {
  const m = DAY.exec(day);
  const d = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]), 12));
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

/** The days the grid draws, oldest first, the last one being `today`. */
export function gridDays(today, n = GRID_DAYS) {
  const out = [];
  for (let i = n - 1; i >= 0; i--) out.push(addDays(today, -i));
  return out;
}

/** Whether the date field may take this day: a real date, not after today, not older than the server accepts. */
export function dayAllowed(day, today) {
  return isDay(day) && isDay(today) && day <= today && day >= addDays(today, -PAST_DAYS);
}

// ------------------------------------------------------------------------------------------------ reading the form

/**
 * The three typed-in values as the server wants them. Nothing is guessed: an empty field is left out, a field that cannot be
 * read is an error, and at least one value is needed.
 * @returns {{ ok: true, request: object } | { ok: false, field: string, message: string }}
 */
export function readCheckin({ hours, quality, mood }) {
  const request = {};
  const text = String(hours ?? "").trim().replace(",", ".");
  if (text !== "") {
    if (!/^\d{1,2}(\.\d{1,2})?$/.test(text) || Number(text) > 24) {
      return { ok: false, field: "hours", message: `Hours slept: ${HOURS_HELP}` };
    }
    request.sleepHours = Number(text);
  }
  for (const [key, field, value, label] of [["sleepQuality", "quality", quality, "Sleep quality"], ["mood", "mood", mood, "Mood"]]) {
    const raw = String(value ?? "").trim();
    if (raw === "") continue;
    if (!/^[1-5]$/.test(raw)) return { ok: false, field, message: `${label}: choose one of the five answers.` };
    request[key] = Number(raw);
  }
  if (Object.keys(request).length === 0) {
    return { ok: false, field: "hours", message: "Fill in at least one of the three: hours slept, how well you slept, or your mood." };
  }
  return { ok: true, request };
}

// ------------------------------------------------------------------------------------------------ words

export function moodWord(n) {
  return Number.isInteger(n) && n >= 1 && n <= 5 ? MOOD_WORDS[n - 1] : null;
}

export function sleepWord(n) {
  return Number.isInteger(n) && n >= 1 && n <= 5 ? SLEEP_WORDS[n - 1] : null;
}

/** "7.5 hours" / "1 hour" / "0 hours". */
export function hoursText(x) {
  const n = Number(x);
  if (!Number.isFinite(n)) return "";
  const t = String(Math.round(n * 100) / 100);
  return `${t} ${n === 1 ? "hour" : "hours"}`;
}

/** What one day says, in words (used for the grid cell's name and under the form): never a guess about days without a note. */
export function entryWords(entry) {
  if (!entry) return "Nothing noted.";
  const parts = [];
  if (entry.sleepHours !== undefined && entry.sleepHours !== null) parts.push(`slept ${hoursText(entry.sleepHours)}`);
  if (sleepWord(entry.sleepQuality)) parts.push(`sleep ${sleepWord(entry.sleepQuality).toLowerCase()}`);
  if (moodWord(entry.mood)) parts.push(`mood ${moodWord(entry.mood).toLowerCase()}`);
  return parts.length ? parts.join(", ") + "." : "Nothing noted.";
}

// ------------------------------------------------------------------------------------------------ the summary of the last days

/**
 * Plain arithmetic over what the person typed in the last `n` days. It says how many days it is based on. It is not a score.
 * @param byDay Map of day -> entry
 */
export function weekSummary(byDay, today, n = 7) {
  const days = gridDays(today, n);
  let noted = 0;
  const hours = [];
  const moods = [];
  for (const day of days) {
    const e = byDay.get(day);
    if (!e) continue;
    noted++;
    if (e.sleepHours !== undefined && e.sleepHours !== null && Number.isFinite(Number(e.sleepHours))) hours.push(Number(e.sleepHours));
    if (Number.isInteger(e.mood)) moods.push(e.mood);
  }
  const avg = (xs) => (xs.length ? Math.round((xs.reduce((a, b) => a + b, 0) / xs.length) * 10) / 10 : null);
  return { days: n, noted, nights: hours.length, avgHours: avg(hours), moodDays: moods.length, avgMood: avg(moods) };
}

export function summaryText(s) {
  if (s.noted === 0) return `Nothing noted in the last ${s.days} days.`;
  const parts = [`You noted ${s.noted} of the last ${s.days} days.`];
  if (s.avgHours !== null) parts.push(`Average sleep: ${s.avgHours} hours (over ${s.nights} night${s.nights === 1 ? "" : "s"}).`);
  if (s.avgMood !== null) parts.push(`Average mood: ${s.avgMood} out of 5 (over ${s.moodDays} day${s.moodDays === 1 ? "" : "s"}).`);
  return parts.join(" ");
}

// ------------------------------------------------------------------------------------------------ views

/** What this screen is, said first and plainly. */
export function checkinIntroView() {
  return h("div", { class: "ci-intro" },
    h("ul", { class: "ci-facts" },
      h("li", null, h("strong", null, "You type these in."), " Nothing measures them: not a band, not this phone."),
      h("li", null, h("strong", null, "They are not used in the stress calculation"), " and they are not a diagnosis."),
      h("li", null, h("strong", null, "Only you can see them."), " They stay until you delete a day or erase your account.")));
}

/** Shown while the third consent is off: the form is not there, and this says why and how to turn it on. */
export function checkinLockedView({ busy, message, onTurnOn }) {
  return h("div", { class: "ci-locked", id: "checkin-locked-box" },
    h("p", null, h("strong", null, "Saving is switched off."), " This screen needs its own consent, which is off until you turn it on. You can turn it off again at any time; notes that were saved stay until you delete them. You can still look at and delete saved days."),
    message || null,
    h("button", { type: "button", class: "btn btn-primary", id: "checkin-consent-on", disabled: busy ? true : undefined, onClick: onTurnOn },
      busy ? "Saving..." : "Turn on sleep and mood notes"));
}

function option(value, text, selected) {
  return h("option", { value, selected: selected ? true : undefined }, text);
}

/**
 * The form for one day.
 * @param entry   the saved note of this day, or null
 * @param canSave false while the consent is off: the three answers are then greyed out and there is no save button, but
 *                the day can still be chosen and a saved day deleted (reading and deleting need no consent)
 */
export function checkinFormView({ day, today, entry, canSave, busy, message, onDayChange, onSave, onDelete }) {
  const off = canSave ? undefined : true;
  const quality = entry && Number.isInteger(entry.sleepQuality) ? entry.sleepQuality : null;
  const mood = entry && Number.isInteger(entry.mood) ? entry.mood : null;
  const hours = entry && entry.sleepHours !== undefined && entry.sleepHours !== null ? String(Number(entry.sleepHours)) : "";
  return h("form", { class: "form ci-form", id: "checkin-form", novalidate: true, onSubmit: onSave },
    h("div", { class: "field" },
      h("label", { for: "checkin-day" }, "Day"),
      h("input", { id: "checkin-day", name: "day", type: "date", value: day, max: today, min: addDays(today, -PAST_DAYS), required: true, onChange: (e) => onDayChange(e.target.value) })),
    h("div", { class: "field" },
      h("label", { for: "checkin-hours" }, "Hours slept (the night that ended on this day)"),
      h("input", { id: "checkin-hours", name: "hours", type: "text", inputmode: "decimal", autocomplete: "off", maxlength: 5, value: hours, disabled: off, "aria-describedby": "checkin-hours-hint" }),
      h("p", { class: "hint", id: "checkin-hours-hint" }, `${HOURS_HELP} Leave it empty if you do not know.`)),
    h("div", { class: "field" },
      h("label", { for: "checkin-quality" }, "How well you slept"),
      h("select", { id: "checkin-quality", name: "quality", disabled: off },
        option("", "Not noted", quality === null),
        SLEEP_WORDS.map((w, i) => option(String(i + 1), `${i + 1} - ${w}`, quality === i + 1)))),
    h("div", { class: "field" },
      h("label", { for: "checkin-mood" }, "Your mood"),
      h("select", { id: "checkin-mood", name: "mood", disabled: off },
        option("", "Not noted", mood === null),
        MOOD_WORDS.map((w, i) => option(String(i + 1), `${i + 1} - ${w}`, mood === i + 1)))),
    h("div", { class: "form-msg", id: "checkin-msg", role: "alert" }, message || null),
    h("div", { class: "ci-saved" },
      entry
        ? h("p", { class: "small muted" }, basisBadge("USER_ENTERED"), " Saved for ", formatDay(day), ": ", entryWords(entry))
        : h("p", { class: "small muted" }, `Nothing saved for ${formatDay(day)} yet.`)),
    canSave && entry ? h("p", { class: "hint" }, "Saving again replaces the whole day. An answer left on \"Not noted\" is removed from that day.") : null,
    h("div", { class: "row-actions" },
      entry ? h("button", { type: "button", class: "btn btn-danger", id: "checkin-delete", disabled: busy ? true : undefined, onClick: onDelete }, "Delete this day") : h("span", null),
      canSave
        ? h("button", { type: "submit", class: "btn btn-primary", id: "checkin-save", disabled: busy ? true : undefined }, busy ? "Saving..." : entry ? "Replace this day" : "Save this day")
        : null));
}

/** One cell: the day of the month, the mood number (or a dash) and a bar as long as the mood. Its name says it all in words. */
function cell({ day, today, entry, selected, onPick }) {
  const mood = entry && Number.isInteger(entry.mood) ? entry.mood : null;
  const label = `${formatDayShort(day)}: ${entry ? entryWords(entry) : "nothing noted."}`;
  return h("button", {
    type: "button", class: "ci-cell" + (entry ? " has-note" : "") + (day === today ? " is-today" : ""), "aria-pressed": selected ? "true" : "false",
    "aria-current": day === today ? "date" : undefined, "data-day": day,
    onClick: () => onPick(day),
  },
    h("span", { class: "ci-day", "aria-hidden": "true" }, String(Number(day.slice(8)))),
    h("span", { class: "ci-mood", "aria-hidden": "true" }, mood === null ? (entry ? "·" : "-") : String(mood)),
    h("span", { class: "ci-bar" + (mood === null ? "" : ` lvl-${mood}`), "aria-hidden": "true" }),
    h("span", { class: "visually-hidden" }, label));
}

/**
 * The last days as a grid of buttons. Pressing a day opens it in the form. Colour is not used to say anything: the mood is the
 * number in the cell and the length of the bar, and the whole day is in the cell's name.
 */
export const WEEKDAYS = Object.freeze(["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]);

/** 0 for Monday ... 6 for Sunday, so the grid's columns are weekdays. */
export function weekdayIndex(day) {
  const d = new Date(day + "T12:00:00Z");
  return (d.getUTCDay() + 6) % 7;
}

export function checkinGridView({ today, byDay, selected, onPick }) {
  const days = gridDays(today);
  const s = weekSummary(byDay, today);
  const pad = weekdayIndex(days[0]); // empty places before the first day, so that each column is one weekday
  return h("div", { class: "ci-grid-wrap" },
    h("p", { class: "ci-range small muted", id: "checkin-range" }, `${formatDayShort(days[0])} to ${formatDayShort(days[days.length - 1])}`),
    h("p", { class: "ci-summary", id: "checkin-summary" }, summaryText(s)),
    h("div", { class: "ci-grid", role: "group", "aria-label": `Your notes for the last ${GRID_DAYS} days. Press a day to open it.` },
      WEEKDAYS.map((w) => h("span", { class: "ci-wd", "aria-hidden": "true" }, w)),
      Array.from({ length: pad }, () => h("span", { class: "ci-pad", "aria-hidden": "true" })),
      days.map((day) => cell({ day, today, entry: byDay.get(day) || null, selected: day === selected, onPick }))),
    h("p", { class: "hint ci-legend" }, "In each cell: the day of the month, then your mood as a number from 1 to 5 (" +
      MOOD_WORDS.map((w, i) => `${i + 1} ${w.toLowerCase()}`).join(", ") + "). A dash means nothing was noted that day, and a dot means a note without a mood."),
    h("p", { class: "hint" }, "These are numbers you typed in. They are not measurements, and the average is plain arithmetic over those numbers, not a score."));
}

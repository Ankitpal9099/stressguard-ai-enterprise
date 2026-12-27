// Notification centre. It lists REAL events of the visit that is going on right now: a consent was saved, data was added,
// the band connected or was lost, an analysis was saved, the server stopped answering, a file was downloaded.
//
// What it is NOT, and says so on the page: it is not a message service. Nothing is stored on the device, nothing is sent
// anywhere and no push message reaches a locked phone. The list lives in memory and is emptied when the person signs out
// or closes the tab. Every entry is made by code that just saw the event happen; nothing is made up to fill the list.

import { h } from "./dom.js";
import { formatDateTime } from "./format.js";

export const MAX_NOTICES = 30;
export const KINDS = Object.freeze(["ok", "info", "bad"]);
const MAX_TITLE = 120;
const MAX_TEXT = 300;

const KIND_WORDS = { ok: "Done", info: "Note", bad: "Problem" };

export function kindWord(kind) {
  return KIND_WORDS[kind] || KIND_WORDS.info;
}

const cut = (s, n) => {
  const t = String(s === undefined || s === null ? "" : s).replace(/\s+/g, " ").trim();
  return t.length > n ? t.slice(0, n - 1) + "…" : t;
};

/** A small in-memory log. `now` is a parameter so tests can fix the clock. */
export function createNotices({ max = MAX_NOTICES, now = () => new Date() } = {}) {
  let items = []; // newest first
  let nextId = 1;
  let unread = 0;
  const listeners = new Set();
  const emit = () => { for (const fn of listeners) fn(); };
  return {
    add(kind, title, text = "") {
      const t = cut(title, MAX_TITLE);
      if (!t) return; // an entry without words says nothing
      items.unshift({ id: nextId++, kind: KINDS.includes(kind) ? kind : "info", title: t, text: cut(text, MAX_TEXT), at: now() });
      if (items.length > max) items.length = max;
      unread = Math.min(unread + 1, items.length);
      emit();
    },
    list: () => items.slice(),
    unread: () => unread,
    markRead() {
      if (unread === 0) return;
      unread = 0;
      emit();
    },
    clear() {
      if (items.length === 0 && unread === 0) return;
      items = [];
      unread = 0;
      emit();
    },
    subscribe(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
  };
}

/** The words a screen reader gets for the bell button: the count is part of its name. */
export function bellLabel(unread) {
  return unread > 0 ? `Notifications, ${unread} new` : "Notifications";
}

/** What the number on the bell says; nothing at all when there is nothing new. */
export function bellCount(unread) {
  if (!(unread > 0)) return "";
  return unread > 9 ? "9+" : String(unread);
}

/** The body of the notification panel. `items` newest first. */
export function noticesView(items, { onClear } = {}) {
  const list = Array.isArray(items) ? items : [];
  return h("div", { class: "log-wrap" },
    h("p", { class: "small muted" }, "Only what happened during this visit is listed. Nothing is stored on this device or sent anywhere, and no push messages reach your phone. Sign out or close the tab and the list is gone."),
    list.length === 0
      ? h("p", { class: "log-empty" }, "Nothing yet. When something happens, such as a consent saved, data added or an analysis saved, it shows up here.")
      : h("ol", { class: "log-list" }, list.map((n) =>
        h("li", { class: `log-item log-${n.kind}` },
          h("span", { class: "log-kind" }, kindWord(n.kind)),
          h("strong", { class: "log-title" }, n.title),
          n.text ? h("span", { class: "log-text" }, n.text) : null,
          h("time", { class: "log-time", datetime: n.at instanceof Date ? n.at.toISOString() : String(n.at) }, formatDateTime(n.at instanceof Date ? n.at.toISOString() : n.at))))),
    list.length > 0 && typeof onClear === "function"
      ? h("button", { type: "button", class: "btn btn-quiet", id: "bell-clear", onclick: onClear }, "Clear the list")
      : null);
}

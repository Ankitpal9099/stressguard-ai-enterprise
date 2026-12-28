// App shell navigation (phase U2): which screens exist, how the address fragment ("#/devices") maps to them, and a small
// router that shows ONE screen at a time. Only screens that really work today are listed here; a screen is added to this
// list when it exists, never before (no dead destinations, see documentation/audit/UX_ROADMAP.md, UX-D2).
//
// Nothing here stores anything: the screen you are on lives in the address bar, the menu width in memory. The router is
// written against small `doc` / `win` objects so it can be tested without a browser (test/nav.test.mjs).

export const ROUTES = Object.freeze([
  Object.freeze({ id: "home", label: "Home", title: "Home" }),
  Object.freeze({ id: "devices", label: "Devices", title: "Devices and data" }),
  Object.freeze({ id: "history", label: "History", title: "History" }),
  Object.freeze({ id: "checkin", label: "Check-in", title: "Sleep and mood check-in" }),
  Object.freeze({ id: "account", label: "Account", title: "Privacy and account" }),
]);

export const DEFAULT_ROUTE = "home";

const IDS = new Set(ROUTES.map((r) => r.id));

export function isRoute(id) {
  return typeof id === "string" && IDS.has(id);
}

export function hashFor(id) {
  return "#/" + id;
}

export function titleOf(id) {
  const route = ROUTES.find((r) => r.id === id);
  return route ? route.title : "";
}

/**
 * What an address fragment means.
 *  - { type: "route", id }  "#/devices" (a trailing slash is allowed)
 *  - { type: "unknown" }    looks like a route but is not one ("#/nothing", "#/devices?x=1"): the router goes home
 *  - { type: "other" }      anything else, for example the skip link's "#main" or no fragment: the router leaves the screen alone
 */
export function classifyHash(hash) {
  if (typeof hash !== "string" || !hash.startsWith("#/")) return { type: "other" };
  const id = hash.slice(2).replace(/\/$/, "");
  return isRoute(id) ? { type: "route", id } : { type: "unknown" };
}

// ------------------------------------------------------------------------------------------------ the menu width

export function defaultNavMode(wide) {
  return wide ? "full" : "rail";
}

export function nextNavMode(mode) {
  return mode === "full" ? "rail" : "full";
}

export function navWords(mode) {
  return mode === "full" ? { label: "Collapse menu", text: "Collapse" } : { label: "Expand menu", text: "Expand" };
}

/** Connects the collapse button. The width is kept in memory only (nothing is stored on the device for it). */
export function initNavToggle({ shell, button, text, wide }) {
  let mode = defaultNavMode(wide);
  const apply = () => {
    shell.setAttribute("data-nav", mode);
    const words = navWords(mode);
    button.setAttribute("aria-label", words.label);
    text.textContent = words.text;
  };
  apply();
  button.addEventListener("click", () => {
    mode = nextNavMode(mode);
    apply();
  });
  return () => mode;
}

// ------------------------------------------------------------------------------------------------ the router

/**
 * @param doc    { title }
 * @param win    { location: { hash, pathname, search }, history: { pushState, replaceState }, addEventListener, scrollTo }
 * @param shell  the element that gets the class "has-nav" while someone is signed in
 * @param nav    the navigation element (hidden while nobody is signed in)
 * @param panels { home, devices, ... } one element per route
 * @param links  { home, devices, ... } one link per route (gets aria-current="page" while shown)
 * @param suffix the name that follows the screen name in the tab title
 * @param baseTitle the tab title to restore when nobody is signed in
 * @param onChange  optional: called with the screen id each time a screen is shown (the info panel follows the screen)
 */
export function createRouter({ doc, win, shell, nav, panels, links, suffix, baseTitle, onChange }) {
  let signedIn = false;
  let current = null;

  function show(id, { focus }) {
    current = id;
    for (const route of ROUTES) {
      panels[route.id].hidden = route.id !== id;
      if (route.id === id) links[route.id].setAttribute("aria-current", "page");
      else links[route.id].removeAttribute("aria-current");
    }
    doc.title = `${titleOf(id)} - ${suffix}`;
    if (typeof onChange === "function") onChange(id);
    if (focus) {
      // the heading of the new screen takes the keyboard focus, so a screen reader announces where you are
      panels[id].querySelector("h1").focus();
      win.scrollTo(0, 0);
    }
  }

  function fromLocation({ focus }) {
    const where = classifyHash(win.location.hash);
    if (where.type === "route") {
      show(where.id, { focus });
    } else if (where.type === "unknown" || current === null) {
      win.history.replaceState(null, "", hashFor(DEFAULT_ROUTE));
      show(DEFAULT_ROUTE, { focus: false });
    }
    // "other" while a screen is showing (the skip link, an in-page anchor): nothing changes
  }

  win.addEventListener("hashchange", () => {
    if (signedIn) fromLocation({ focus: true });
  });

  return {
    /** Signed in: show the screen named in the address (or Home). Signed out: hide the menu and every screen. */
    setSignedIn(flag) {
      signedIn = flag;
      current = null;
      nav.hidden = !flag;
      shell.classList.toggle("has-nav", flag);
      if (flag) {
        fromLocation({ focus: false });
      } else {
        for (const route of ROUTES) {
          panels[route.id].hidden = true;
          links[route.id].removeAttribute("aria-current");
        }
        doc.title = baseTitle;
        if (classifyHash(win.location.hash).type !== "other") win.history.replaceState(null, "", win.location.pathname); // this app uses no query string
      }
    },
    /** Go to a screen from code (a button, not a link). The back button returns to where the person was. */
    go(id) {
      if (!signedIn || !isRoute(id) || id === current) return;
      win.history.pushState(null, "", hashFor(id));
      show(id, { focus: false });
    },
    current: () => current,
  };
}

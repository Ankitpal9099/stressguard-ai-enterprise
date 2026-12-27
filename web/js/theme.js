// The theme of the page: follow the device (auto), or always dark, or always light.
//
// This is the ONLY place where the page writes to localStorage, and it writes one thing: the word "dark" or "light"
// under the key "sg-theme" (nothing is written for "auto"). It is a display preference, not personal data: no token, no
// name, no reading. test/security.test.mjs allows localStorage in js/theme.js and js/theme-init.js only and checks the key.
//
// js/theme-init.js (a tiny script in the page head) reads the same key before the first picture is drawn, so the chosen
// theme shows from the first frame and the page does not flash in the wrong colours.

export const THEME_KEY = "sg-theme";
export const THEMES = ["auto", "dark", "light"];
export const THEME_NAMES = { auto: "Auto", dark: "Dark", light: "Light" };
// Colours of the browser bar (and of the installed app's title bar). They are the page colour of each theme.
export const BAR_COLOURS = { dark: "#0b0f17", light: "#f3f5f9" };

export function readTheme(storage) {
  try {
    const value = storage.getItem(THEME_KEY);
    return value === "dark" || value === "light" ? value : "auto";
  } catch {
    return "auto"; // storage blocked: follow the device
  }
}

export function saveTheme(storage, theme) {
  try {
    if (theme === "dark" || theme === "light") storage.setItem(THEME_KEY, theme);
    else storage.removeItem(THEME_KEY);
    return true;
  } catch {
    return false; // the choice then lasts only until the page is closed
  }
}

export function nextTheme(theme) {
  return THEMES[(THEMES.indexOf(theme) + 1) % THEMES.length];
}

/** Puts the theme on the page: the data-theme attribute and the two theme-colour tags. */
export function applyTheme(doc, theme) {
  const root = doc.documentElement;
  if (theme === "dark" || theme === "light") root.setAttribute("data-theme", theme);
  else root.removeAttribute("data-theme");
  const tags = [...doc.querySelectorAll('meta[name="theme-color"]')];
  // first tag: no media rule (dark unless the device says light); second tag: used when the device says light
  tags.forEach((tag, i) => {
    const colour = theme === "dark" ? BAR_COLOURS.dark : theme === "light" ? BAR_COLOURS.light : i === 0 ? BAR_COLOURS.dark : BAR_COLOURS.light;
    tag.setAttribute("content", colour);
  });
}

/** Words for the button and for people who use a screen reader. */
export function themeWords(theme) {
  const name = THEME_NAMES[theme];
  const following = theme === "auto" ? "following your device" : "chosen by you";
  return {
    label: name,
    name: `Theme: ${name}. Press to change.`,
    announce: `Theme: ${name}, ${following}.`,
  };
}

/** Connects the header button. Returns a function that reads the current theme (for tests). */
export function initThemeButton({ doc = document, storage = window.localStorage, button, label, live }) {
  let theme = readTheme(storage);
  const show = (announce) => {
    const words = themeWords(theme);
    label.textContent = words.label;
    button.setAttribute("aria-label", words.name);
    button.dataset.theme = theme;
    if (announce) live.textContent = words.announce;
  };
  applyTheme(doc, theme);
  show(false);
  button.addEventListener("click", () => {
    theme = nextTheme(theme);
    applyTheme(doc, theme);
    saveTheme(storage, theme);
    show(true);
  });
  return () => theme;
}

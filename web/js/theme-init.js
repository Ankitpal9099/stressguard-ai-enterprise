// Runs in the page head, before the first picture is drawn: puts the chosen theme on the page so it does not flash in the
// wrong colours. It reads one key, "sg-theme", which js/theme.js writes (the word "dark" or "light"; nothing for "auto").
// A classic script on purpose (a module would run too late), and the same file the security header allows: script-src 'self'.
(function () {
  try {
    var theme = window.localStorage.getItem("sg-theme");
    if (theme === "dark" || theme === "light") document.documentElement.setAttribute("data-theme", theme);
  } catch (e) {
    /* storage is blocked: follow the device */
  }
})();

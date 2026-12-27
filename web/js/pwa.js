// Makes the page installable as an app on a phone: it registers the service worker (sw.js) and shows an "Install app"
// button when the browser says the page can be installed. Both are extras: if either does not work, the page is
// still a normal web page. Nothing here touches the backend, a token or any health value.
const button = document.getElementById("install-btn");
let offer = null; // the browser's install offer; it can be used once

if ("serviceWorker" in navigator) {
  window.addEventListener("load", () => {
    navigator.serviceWorker.register("sw.js", { scope: "./" }).catch(() => {
      // No service worker: the page still works; only the start without a network is lost.
    });
  });
}

window.addEventListener("beforeinstallprompt", (event) => {
  event.preventDefault(); // keep the offer for our own button instead of the browser's automatic bar
  offer = event;
  button.hidden = false;
});

button.addEventListener("click", async () => {
  if (!offer) return;
  const current = offer;
  offer = null;
  button.hidden = true;
  current.prompt();
  await current.userChoice; // if the person says no, the browser offers again later and the button comes back
});

window.addEventListener("appinstalled", () => {
  offer = null;
  button.hidden = true;
});
